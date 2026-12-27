#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64

#include "cli_priv.h"
#include "sha256.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/* Scoped authorization from a caller that already took a typed confirm on
 * its own terminal (scripts/menu.sh): --confirm-token SHA256 authorizes ONE
 * write to partition "misc" whose exact bytes hash to SHA256. Nothing else. */
const char *spd_confirm_token;
static int confirm_token_used;

int spd_cur_argi = -1; /* argv index of the command being run */

/* Read one line from FD (raw read(2), no stdio buffering). Returns bytes read
 * (0 = EOF), -1 on error. */
static int read_line_fd(int fd, char *buf, int cap)
{
	int n = 0;
	while (n < cap - 1) {
		char c;
		ssize_t r = read(fd, &c, 1);
		if (r < 0 && errno == EINTR) {
			if (spd_interrupted)
				return -1;
			continue;
		}
		if (r <= 0)
			return n ? n : (int)r;
		buf[n++] = c;
		if (c == '\n')
			break;
	}
	buf[n] = 0;
	return n;
}

static void put_fd(int fd, const char *s)
{
	size_t l = strlen(s);
	while (l) {
		ssize_t w = write(fd, s, l);
		if (w <= 0)
			return;
		s += w;
		l -= (size_t)w;
	}
}

/* Typed confirm when there is no --yes and no matching token. termux-usb -e
 * buffers the child's stdout/stderr until exit, so the prompt also goes
 * straight to the terminal: /dev/tty if it opens, else fd 0 when fd 0 is a
 * tty. The answer is read from stdin when it is a tty, else from /dev/tty.
 * Trailing CR/LF/space/tab are ignored ("yes\r\n" is yes).
 *
 * Returns 1 when confirmed, 0 when declined or unanswerable. Writes exit on 0
 * because a refused write must not go ahead; the read side (spd_confirm_read,
 * below) treats 0 as "skip this read", which is what spd_dump's check_confirm
 * returning false means to dump_partition(). */
int spd_confirm_ask(int yes, const char *verb, const char *name)
{
	char buf[64], prompt[256], hex[3 * 64 + 1];
	int in_fd = -1, out_fd = -1, tty = -1, n, k;
	if (spd_plan_mode) {
		spd_plan_gate(1, verb, name, NULL, 0); /* refuses (exit) when not planned */
		return 1;
	}
	if (yes) {
		fprintf(stderr, "confirmed via --yes: %s '%s'\n", verb, name);
		return 1;
	}
	tty = open("/dev/tty", O_RDWR | O_NOCTTY | O_CLOEXEC);
	if (isatty(STDIN_FILENO))
		in_fd = STDIN_FILENO;
	else if (tty >= 0)
		in_fd = tty;
	if (in_fd < 0) {
		fprintf(stderr, "spdhost: refusing %s '%s' without --yes/--confirm-token"
			" (no terminal: stdin is not a tty and /dev/tty did not open)\n", verb, name);
		return 0;
	}
	out_fd = tty >= 0 ? tty : STDIN_FILENO;
	snprintf(prompt, sizeof(prompt), "spdhost: type yes to %s '%s': ", verb, name);
	put_fd(out_fd, prompt);
	fprintf(stderr, "%s(waiting for input on the terminal)\n", prompt);
	n = read_line_fd(in_fd, buf, sizeof(buf));
	{
		int rerr = errno;
		if (tty >= 0)
			close(tty);
		errno = rerr;
	}
	hex[0] = 0;
	for (k = 0; k < n && k < 64; k++)
		snprintf(hex + 3 * k, 4, "%02x ", (unsigned char)buf[k]);
	if (n > 0) {
		int l = n;
		while (l > 0 && (buf[l - 1] == '\n' || buf[l - 1] == '\r' || buf[l - 1] == ' ' || buf[l - 1] == '\t'))
			l--;
		buf[l] = 0;
		if (strcmp(buf, "yes") == 0) {
			fprintf(stderr, "spdhost: confirmed: %s '%s'\n", verb, name);
			return 1;
		}
	}
	if (n > 0 && hex[0])
		hex[strlen(hex) - 1] = 0;
	fprintf(stderr, "spdhost: not confirmed (read: %s)\n", n > 0 ? hex : n == 0 ? "EOF" : strerror(errno));
	return 0;
}

/* A write is refused outright when the confirm says no. */
void spd_confirm(int yes, const char *verb, const char *name)
{
	if (!spd_confirm_ask(yes, verb, name))
		exit(1);
}

/* spd_dump check_confirm() on the read side (dump_partition's "read userdata").
 * --yes passes it, as skip_confirm does there. A "no" is not an error: the
 * caller skips that read. */
int spd_confirm_read(int yes, const char *what)
{
	if (spd_plan_mode)
		return spd_confirm_ask(0, "read", what);
	if (yes) {
		fprintf(stderr, "confirmed via --yes: read '%s'\n", what);
		return 1;
	}
	return spd_confirm_ask(0, "read", what);
}

/* verity / frp-reset / danger-erase. --yes does not pass this gate.
 * --dangerous does (tests and a caller that already took the word). */
int spd_dangerous_ok;

/* A typed "dangerous" covers the dangerous steps its prompt NAMED, not the rest
 * of the process. The prompt lists every dangerous step still ahead in argv and
 * only those are let through afterwards, so a chain (the unlock session erases
 * splloader_bak and then splloader) is answered once, while a step the prompt
 * never listed asks again. */
#define DANGER_MAX 8
static char danger_key[DANGER_MAX][96];
static int danger_nkey;
int spd_g_argc;
char **spd_g_argv;

static int danger_authorized(const char *key)
{
	int k;
	for (k = 0; k < danger_nkey; k++)
		if (!strcmp(danger_key[k], key))
			return 1;
	return 0;
}

static void danger_remember(const char *key)
{
	if (danger_nkey < DANGER_MAX && !danger_authorized(key))
		snprintf(danger_key[danger_nkey++], sizeof(danger_key[0]), "%s", key);
}

/* The dangerous step spelled at argv[j]: its authorization key and the words
 * the prompt shows. 0 when argv[j] is not one. Same arity as the command loop:
 * danger-erase NAME, frp-reset DIR, verity 0|1. */
static int danger_step_at(int j, char *key, size_t ksz, char *label, size_t lsz)
{
	const char *c = spd_g_argv[j];
	const char *al = spd_cmd_alias(c);
	const char *a = j + 1 < spd_g_argc ? spd_g_argv[j + 1] : NULL;

	if (al)
		c = al;
	if (!a)
		return 0;
	if (!strcmp(c, "danger-erase")) {
		snprintf(key, ksz, "danger-erase %s", a);
		snprintf(label, lsz, "erase %s", a);
		return 1;
	}
	if (!strcmp(c, "frp-reset")) {
		snprintf(key, ksz, "frp-reset");
		snprintf(label, lsz, "reset FRP");
		return 1;
	}
	if (!strcmp(c, "verity") && (!strcmp(a, "0") || !strcmp(a, "1"))) {
		snprintf(key, ksz, "verity %s", a);
		snprintf(label, lsz, "%s verity", a[0] == '0' ? "disable" : "enable");
		return 1;
	}
	/* repartition is not listed here on purpose: whether it moves rows is only
	 * known after the live table is read, so it asks at its own step with the
	 * count rather than riding on an earlier typed word. */
	return 0;
}

void spd_confirm_dangerous(const char *what, const char *key)
{
	char buf[64], prompt[1024], hex[3 * 64 + 1];
	char pkey[DANGER_MAX][96], plabel[DANGER_MAX][96];
	int in_fd = -1, out_fd = -1, tty = -1, n, k, j, npend = 0;

	if (spd_plan_mode) {
		spd_plan_gate(2, what, what, NULL, 0);
		return;
	}
	if (spd_dangerous_ok) {
		fprintf(stderr, "DANGEROUS confirmed via --dangerous: %s\n", what);
		return;
	}
	if (danger_authorized(key)) {
		fprintf(stderr, "spdhost: DANGEROUS confirmed earlier in this run: %s\n", what);
		return;
	}
	fprintf(stderr, "spdhost: DANGEROUS: %s. --yes does not authorize this.\n", what);
	/* Every other dangerous step still ahead in argv goes on the same prompt.
	 * Step command-by-command via spd_cmd_arity() so argument tokens are never
	 * mistaken for dangerous verbs. */
	if (spd_cur_argi >= 0 && spd_cur_argi < spd_g_argc) {
		j = spd_cur_argi + spd_cmd_arity(spd_g_argc, spd_g_argv, spd_cur_argi);
		while (j < spd_g_argc && npend < DANGER_MAX) {
			char sk[96], sl[96];
			int dup = 0;
			int step = spd_cmd_arity(spd_g_argc, spd_g_argv, j);
			if (danger_step_at(j, sk, sizeof(sk), sl, sizeof(sl)) && strcmp(sk, key) != 0) {
				for (k = 0; k < npend; k++)
					if (!strcmp(pkey[k], sk))
						dup = 1;
				if (!dup) {
					memcpy(pkey[npend], sk, sizeof(sk));
					memcpy(plabel[npend], sl, sizeof(sl));
					npend++;
				}
			}
			j += step > 0 ? step : 1;
		}
	}
	tty = open("/dev/tty", O_RDWR | O_NOCTTY | O_CLOEXEC);
	if (isatty(STDIN_FILENO))
		in_fd = STDIN_FILENO;
	else if (tty >= 0)
		in_fd = tty;
	if (in_fd < 0) {
		fprintf(stderr, "spdhost: refusing %s without a terminal; nothing sent\n", what);
		exit(1);
	}
	out_fd = tty >= 0 ? tty : STDIN_FILENO;
	n = snprintf(prompt, sizeof(prompt), "spdhost: type dangerous to %s", what);
	for (k = 0; k < npend && n > 0 && (size_t)n < sizeof(prompt); k++)
		n += snprintf(prompt + n, sizeof(prompt) - (size_t)n, "; then %s", plabel[k]);
	if (n > 0 && (size_t)n < sizeof(prompt))
		snprintf(prompt + n, sizeof(prompt) - (size_t)n, ": ");
	put_fd(out_fd, prompt);
	fprintf(stderr, "%s(waiting for input on the terminal)\n", prompt);
	n = read_line_fd(in_fd, buf, sizeof(buf));
	{
		int rerr = errno;
		if (tty >= 0)
			close(tty);
		errno = rerr;
	}
	hex[0] = 0;
	for (k = 0; k < n && k < 64; k++)
		snprintf(hex + 3 * k, 4, "%02x ", (unsigned char)buf[k]);
	if (n > 0) {
		int l = n;
		while (l > 0 && (buf[l - 1] == '\n' || buf[l - 1] == '\r' || buf[l - 1] == ' ' || buf[l - 1] == '\t'))
			l--;
		buf[l] = 0;
		if (strcmp(buf, "dangerous") == 0) {
			/* The typed word covers this step and the ones the prompt
			 * listed; anything else asks again. */
			danger_remember(key);
			for (k = 0; k < npend; k++)
				danger_remember(pkey[k]);
			fprintf(stderr, "spdhost: DANGEROUS confirmed: %s\n", what);
			return;
		}
	}
	if (n > 0 && hex[0])
		hex[strlen(hex) - 1] = 0;
	fprintf(stderr, "spdhost: not confirmed (read: %s); nothing sent\n",
		n > 0 ? hex : n == 0 ? "EOF" : strerror(errno));
	exit(1);
}

/* Gate for a write of LEN bytes BUF to partition NAME. With --confirm-token:
 * only misc, only once, only these exact bytes; a mismatch refuses before
 * anything is sent. Without a token: --yes or the typed confirm. */
void spd_authorize_write(int yes, const char *verb, const char *name, const uint8_t *buf, size_t len)
{
	char got[65];
	if (spd_plan_mode) {
		spd_plan_gate(1, verb, name, buf, len);
		return;
	}
	if (!spd_confirm_token) {
		spd_confirm(yes, verb, name);
		return;
	}
	if (strcmp(name, "misc") != 0) {
		fprintf(stderr, "spdhost: --confirm-token only authorizes a misc write, not '%s'\n", name);
		spd_confirm(yes, verb, name);
		return;
	}
	if (confirm_token_used) {
		fprintf(stderr, "spdhost: refusing a second misc write: --confirm-token authorizes one write per session\n");
		exit(1);
	}
	sha256_hex(buf, len, got);
	if (strcmp(got, spd_confirm_token) != 0) {
		fprintf(stderr, "spdhost: confirm-token mismatch (expected %s, got %s); nothing written\n",
			spd_confirm_token, got);
		exit(1);
	}
	confirm_token_used = 1;
	fprintf(stderr, "spdhost: confirm-token matches sha256 %s (%zu bytes to misc); authorized\n", got, len);
}
