#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#include "proto_priv.h"
#include "events.h"

#include <errno.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define HDLC_MARK 0x7e
#define HDLC_ESC 0x7d
/* libusb's linux backend splits a bulk transfer by MAX_BULK_BUFFER_LENGTH
 * (16384) depending on the usbfs caps: one URB when the kernel reports
 * BULK_SCATTER_GATHER or NO_PACKET_SIZE_LIM, otherwise 16 KiB URBs, with or
 * without BULK_CONTINUATION. Capping each bulk IN at 16 KiB makes it a single
 * URB in every one of those branches. A frame larger than this is read in
 * pieces and reassembled in spd_recv. Why 32 KiB reads timed out on the
 * Android 10 Go host is still unproven; SPDHOST_USB_CAPS=1 plus
 * SPDHOST_BROM_TRACE=1 on that phone is the way to confirm it. */
#define RECV_CAP 0x4000
#define RAW_CAP (4 + 0x10000 + 2)

#define CHK_FIXZERO 1
#define CHK_ORIG 2

void spd_die(const char *msg)
{
	fprintf(stderr, "%s\n", msg);
	exit(1);
}

static void pause_ms(int ms)
{
	struct timespec ts;
	ts.tv_sec = ms / 1000;
	ts.tv_nsec = (long)(ms % 1000) * 1000000L;
	nanosleep(&ts, NULL);
}

/* Parse env ints; clamp to [lo, hi]. Junk/missing → def. */
static int env_int(const char *name, int def, int lo, int hi)
{
	const char *s;
	char *end = NULL;
	long v;

	s = getenv(name);
	if (!s || !*s)
		return def;
	errno = 0;
	v = strtol(s, &end, 10);
	if (errno || end == s || (end && *end))
		return def;
	if (v < lo)
		return lo;
	if (v > hi)
		return hi;
	return (int)v;
}

static long long mono_ms(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (long long)ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

/* CRC-16/XMODEM, init 0. The BootROM uses this on the unescaped body. */
static unsigned crc16(const uint8_t *s, unsigned len)
{
	unsigned crc = 0;
	while (len--) {
		int i;
		crc ^= (unsigned)(*s++) << 8;
		for (i = 0; i < 8; i++)
			crc = (crc << 1) ^ ((0u - (crc >> 15)) & 0x11021u);
		crc &= 0xffffu;
	}
	return crc;
}

/* 16-bit additive checksum. final selects the byte-swap quirk:
 * CHK_FIXZERO swaps only when the body length was even,
 * CHK_ORIG always swaps. The phone checks the swapped form. */
static unsigned sum16(const uint8_t *s, int len, int final)
{
	unsigned crc = 0;
	int odd = len;
	while (len > 1) {
		crc += (unsigned)s[1] << 8 | s[0];
		s += 2;
		len -= 2;
	}
	if (len)
		crc += *s;
	if (final) {
		crc = (crc >> 16) + (crc & 0xffffu);
		crc += crc >> 16;
		crc = ~crc & 0xffffu;
		if ((odd & 1) < final)
			crc = (crc >> 8) | ((crc & 0xffu) << 8);
	}
	return crc;
}

static int escape(uint8_t *dst, const uint8_t *src, int len)
{
	int i, n = 0;
	for (i = 0; i < len; i++) {
		uint8_t a = src[i];
		if (a == HDLC_MARK || a == HDLC_ESC) {
			if (dst)
				dst[n] = HDLC_ESC;
			n++;
			a ^= 0x20;
		}
		if (dst)
			dst[n] = a;
		n++;
	}
	return n;
}

struct spd *spd_new(int verbose, int step)
{
	struct spd *io = calloc(1, sizeof(*io));
	if (!io)
		spd_die("out of memory");
	io->verbose = verbose;
	io->step = step > 0 ? step : 4096;
	if (io->step > 0xffff)
		io->step = 0xfff8;
	io->flags = SPD_F_TRANSCODE;
	/* spd_dump's `int selected_ab = -1`: "the device has not been asked yet".
	 * calloc's 0 would read as "asked, and the answer is not A/B". */
	io->slot_bcb = -1;
	/* spd_dump's `int gpt_failed = 1;` (spd_dump.c:144) -- same reasoning: the
	 * table has not been asked for yet. */
	io->ptab_state = 1;
	io->raw = malloc(RAW_CAP);
	io->enc = malloc(2 + RAW_CAP * 2);
	io->recv = malloc(RECV_CAP);
	io->temp = malloc(0x10000);
	if (!io->raw || !io->enc || !io->recv || !io->temp)
		spd_die("out of memory");
	return io;
}

void spd_free(struct spd *io)
{
	if (!io)
		return;
	free(io->raw);
	free(io->enc);
	free(io->recv);
	free(io->temp);
	free(io->ptab);
	free(io);
}

static const char *cmd_name(unsigned type)
{
	switch (type) {
	case BSL_CMD_CONNECT: return "CONNECT";
	case BSL_CMD_START_DATA: return "START";
	case BSL_CMD_MIDST_DATA: return "MIDST";
	case BSL_CMD_END_DATA: return "END";
	case BSL_CMD_EXEC_DATA: return "EXEC";
	case BSL_CMD_CHECK_BAUD: return "CHECK_BAUD";
	default: return "CMD";
	}
}

/* FNV-1a over the encoded (HDLC-framed, escaped) bytes. The dry-run test
 * computes the same hash over what spd_dump's send_msg() hands to
 * libusb_bulk_transfer(), so a matching line means byte-identical frames. */
static uint32_t fnv1a(const uint8_t *p, int n)
{
	uint32_t h = 2166136261u;
	while (n-- > 0) {
		h ^= *p++;
		h *= 16777619u;
	}
	return h;
}

/* Dry-run trace: one line per packet that would go on the wire (cmd, addr,
 * len, frame hash), so a test can diff spdhost's sequence against spd_dump's
 * without USB hardware. Enabled by io->dry (--dry-run in main.c). */
static void dry_log(struct spd *io)
{
	unsigned type = (unsigned)io->last_type;
	uint32_t h = fnv1a(io->enc, io->enc_len);
	if (type == BSL_CMD_CHECK_BAUD) {
		printf("DRY CHECK_BAUD nbytes=%d fnv=%08x\n", io->enc_len, h);
	} else if (type == BSL_CMD_START_DATA && io->raw_len >= 4 + 8 + 2) {
		printf("DRY START addr=0x%08x len=%u fnv=%08x\n",
			rd32be(io->raw + 4), rd32be(io->raw + 8), h);
	} else if (type == BSL_CMD_MIDST_DATA) {
		printf("DRY MIDST len=%u fnv=%08x\n", rd16be(io->raw + 2), h);
	} else {
		printf("DRY %s fnv=%08x\n", cmd_name(type), h);
	}
	fflush(stdout);
}

void spd_encode(struct spd *io, unsigned type, const void *data, size_t len)
{
	uint8_t *p, *body;
	unsigned chk;
	size_t body_len;

	if (len > 0xffff)
		spd_die("message too long");

	io->last_type = (int)type;
	if (type == BSL_CMD_CHECK_BAUD) {
		memset(io->enc, HDLC_MARK, len);
		io->enc_len = (int)len;
		io->raw_len = 0;
		return;
	}

	body = io->raw;
	wr16be(body, type);
	wr16be(body + 2, (unsigned)len);
	if (len && data)
		memcpy(body + 4, data, len);
	body_len = 4 + len;
	if (io->flags & SPD_F_CRC16)
		chk = crc16(body, (unsigned)body_len);
	else
		chk = sum16(body, (int)body_len, CHK_FIXZERO);
	wr16be(body + body_len, chk);
	body_len += 2;
	io->raw_len = (int)body_len;

	p = io->enc;
	*p++ = HDLC_MARK;
	if (io->flags & SPD_F_TRANSCODE)
		body_len = (size_t)escape(p, body, (int)body_len);
	else
		memcpy(p, body, body_len);
	p[body_len] = HDLC_MARK;
	io->enc_len = (int)body_len + 2;
}

int spd_send(struct spd *io)
{
	int rc;

	if (io->enc_len <= 0)
		spd_die("empty message");
	if (io->dry) {
		dry_log(io);
		return io->enc_len; /* dry-run: nothing goes on the wire */
	}
	if (io->verbose)
		fprintf(stderr, "send %d bytes\n", io->enc_len);
	rc = spd_usb_bulk_send(&io->usb, io->enc, io->enc_len);
	if (rc < 0)
		return rc; /* -1 gone/disconnect; -2 TIMEOUT / other */
	return io->enc_len;
}

/* Dry-run test hook: SPDHOST_DRY_PTABLE=FILE ("name KiB" per line) makes the
 * fake loader answer READ_PARTITION with that table and READ_MIDST with that
 * many zero bytes (READ_FLASH), so --dry-run walks ops dump's real reads
 * instead of stopping at the table. Unset: plain ACKs, as before. */
static int dry_table_reply(struct spd *io)
{
	const char *f = getenv("SPDHOST_DRY_PTABLE");
	if (!f || !*f)
		return 0;
	if (io->last_type == BSL_CMD_READ_PARTITION) {
		FILE *fp = fopen(f, "r");
		char name[40];
		unsigned long kb;
		unsigned n = 0, j;
		if (!fp)
			return 0;
		while (n < 64 && fscanf(fp, "%35s %lu", name, &kb) == 2) {
			uint8_t *r = io->raw + 4 + n * 0x4c;
			memset(r, 0, 0x4c);
			for (j = 0; name[j]; j++)
				r[2 * j] = (uint8_t)name[j];
			r[0x48] = (uint8_t)kb; r[0x49] = (uint8_t)(kb >> 8);
			r[0x4a] = (uint8_t)(kb >> 16); r[0x4b] = (uint8_t)(kb >> 24);
			n++;
		}
		fclose(fp);
		wr16be(io->raw, BSL_REP_READ_PARTITION);
		wr16be(io->raw + 2, n * 0x4c);
		io->raw_len = 4 + (int)(n * 0x4c) + 2;
		return 1;
	}
	if (io->last_type == BSL_CMD_READ_MIDST && io->raw_len >= 4 + 4) {
		uint32_t want = rd32le(io->raw + 4);
		if (want > 0xffff - 6)
			return 0;
		memset(io->raw + 4, 0, want);
		wr16be(io->raw, BSL_REP_READ_FLASH);
		wr16be(io->raw + 2, want);
		io->raw_len = 4 + (int)want + 2;
		return 1;
	}
	return 0;
}

int spd_recv(struct spd *io, int timeout_ms)
{
	int esc, n, head, need, pos, len;

	if (io->dry && io->dry_drop_ack) {
		io->dry_drop_ack = 0;
		io->raw_len = 0;
		printf("DRY (no ack)\n");
		fflush(stdout);
		return 0; /* simulated timeout */
	}
	if (io->dry && dry_table_reply(io))
		return io->raw_len;
	if (io->dry) {
		/* Synthesize the reply the real BootROM/FDL would send, so the
		 * dry-run walks the same control flow: CHECK_BAUD -> VER, else ACK. */
		unsigned t = (io->last_type == BSL_CMD_CHECK_BAUD)
			? BSL_REP_VER : BSL_REP_ACK;
		(void)timeout_ms;
		wr16be(io->raw, t);
		if (t == BSL_REP_VER) {
			wr16be(io->raw + 2, 5);
			memcpy(io->raw + 4, "SPRDX", 5);
			io->raw_len = 4 + 5 + 2;
		} else {
			wr16be(io->raw + 2, 0);
			io->raw_len = 4 + 2;
		}
		return io->raw_len;
	}

restart:
	esc = 0;
	n = 0;
	head = 0;
	need = 6;
	pos = io->recv_pos;
	len = io->recv_len;

	for (;;) {
		int a;
		if (pos >= len) {
			int got = spd_usb_bulk_recv(&io->usb, io->recv, RECV_CAP, timeout_ms);
			if (got == 0) {
				io->recv_pos = 0;
				io->recv_len = 0;
				io->raw_len = 0;
				return 0;
			}
			if (got < 0)
				return -1;
			if (io->verbose)
				fprintf(stderr, "recv %d bytes\n", got);
			pos = 0;
			len = got;
			continue;
		}
		a = io->recv[pos++];
		if (io->flags & SPD_F_TRANSCODE) {
			/* Outside a frame, every byte is noise. This test has to
			 * come BEFORE the escape branch: HDLC escaping is
			 * per-frame, so a 0x7d out here escapes nothing and must
			 * not set esc, because the next byte is the next frame's
			 * opening 0x7e -- which would then fail the escaped-byte
			 * test below and make spd_die() kill the whole session on one
			 * glitch in the line noise. (Clearing esc after the
			 * escape branch still missed the stray 0x7d that is
			 * *immediately* followed by the mark.) */
			if (!head) {
				esc = 0;
				if (a != HDLC_MARK)
					continue;
				head = 1;
				continue;
			}
			if (esc && a != (HDLC_MARK ^ 0x20) && a != (HDLC_ESC ^ 0x20))
				spd_die("bad escaped byte");
			if (a == HDLC_MARK) {
				if (!n)
					continue;
				if (n < need)
					spd_die("short frame");
				break;
			}
			if (a == HDLC_ESC) {
				esc = 0x20;
				continue;
			}
			if (n >= RAW_CAP)
				spd_die("frame too long");
			io->raw[n++] = (uint8_t)(a ^ esc);
			esc = 0;
		} else {
			if (!head) {
				if (a == HDLC_MARK)
					head = 1;
				continue;
			}
			if (n == need) {
				if (a != HDLC_MARK)
					spd_die("frame missing end mark");
				break;
			}
			if (n >= RAW_CAP)
				spd_die("frame too long");
			io->raw[n++] = (uint8_t)a;
		}
		if (n == 4) {
			need = (int)rd16be(io->raw + 2) + 6;
			if (need < 6 || need > RAW_CAP)
				spd_die("bad declared length");
		}
	}

	io->recv_pos = pos;
	io->recv_len = len;
	io->raw_len = n;
	if (n != need)
		spd_die("truncated frame");
	{
		unsigned chk, got;
		if (io->flags & SPD_F_CRC16)
			chk = crc16(io->raw, (unsigned)(need - 2));
		else
			chk = sum16(io->raw, need - 2, CHK_ORIG);
		got = rd16be(io->raw + need - 2);
		if (got != chk) {
			fprintf(stderr, "bad checksum: got %04x expected %04x\n", got, chk);
			exit(1);
		}
	}
	if (spd_type(io) == BSL_REP_LOG) {
		unsigned plen = 0;
		const uint8_t *p = spd_payload(io, &plen);
		fprintf(stderr, "device log: %.*s\n", (int)plen, (const char *)p);
		if (spd_interrupted)
			return -1;
		goto restart;
	}
	return n;
}

unsigned spd_type(struct spd *io)
{
	if (io->raw_len < 4)
		return 0xffffffffu;
	return rd16be(io->raw);
}

const uint8_t *spd_payload(struct spd *io, unsigned *len)
{
	unsigned n = 0;
	if (io->raw_len >= 4)
		n = rd16be(io->raw + 2);
	if (len)
		*len = n;
	return io->raw + 4;
}

/* Send the pending frame and read one reply: 0 on ACK. QUIET drops the
 * "unexpected response" line -- check_partition() probes with sizes the device
 * is expected to refuse, and the reference is silent about those refusals. */
int spd_wait_ack(struct spd *io, int quiet)
{
	unsigned t;
	int n;
	if (spd_send(io) < 0)
		return -1;
	n = spd_recv(io, io->usb.timeout_ms);
	if (n == 0) {
		if (!quiet)
			fprintf(stderr, "timeout waiting for ack\n");
		return -1;
	}
	if (n < 0)
		return -1;
	t = spd_type(io);
	if (t != BSL_REP_ACK) {
		if (!quiet)
			fprintf(stderr, "unexpected response 0x%04x\n", t);
		return -1;
	}
	return 0;
}

int spd_check_ok(struct spd *io)
{
	return spd_wait_ack(io, 0);
}

/* Settle (and optional short IN drain) after BootROM line-state. */
void spd_brom_after_line_state(struct spd *io)
{
	int settle;
	int drain;
	int i;

	if (!io)
		return;
	/* BootROM-hello only, right after line-state — see spd_usb_clear_halts(). */
	spd_usb_clear_halts(&io->usb);
	settle = env_int("SPDHOST_BROM_SETTLE_MS", 100, 0, 2000);
	if (settle > 0) {
		if (io->verbose || env_int("SPDHOST_BROM_TRACE", 0, 0, 1))
			fprintf(stderr, "brom: settle %d ms\n", settle);
		pause_ms(settle);
	}
	drain = env_int("SPDHOST_BROM_DRAIN", 0, 0, 1);
	if (!drain)
		return;
	for (i = 0; i < 3; i++) {
		uint8_t junk[64];
		int got = spd_usb_bulk_recv(&io->usb, junk, (int)sizeof(junk), 80);
		if (got == 0)
			continue; /* TIMEOUT — ignore */
		if (got < 0) {
			fprintf(stderr, "brom: drain abort (recv error)\n");
			return;
		}
		if (io->verbose || env_int("SPDHOST_BROM_TRACE", 0, 0, 1))
			fprintf(stderr, "brom: drain got %d bytes\n", got);
	}
}

static int reopen_if_gone(struct spd *io)
{
	if (!io->usb.gone)
		return -1;
	fprintf(stderr, "USB reset; reopening\n");
	SPD_EV("usb", "\"state\":\"gone\"");
	if (spd_usb_reacquire(&io->usb)) {
		SPD_EV("usb", "\"state\":\"reopen-failed\"");
		return -1;
	}
	SPD_EV("usb", "\"state\":\"reopened\"");
	io->recv_pos = 0;
	io->recv_len = 0;
	return 0;
}

/* Per-try receive timeout for BootROM hello try i (0-based) of `tries`.
 * Ramps from hello_to_min up to hello_to_max over the first `ramp` tries,
 * then stays at hello_to_max. Below hello_to_min, LIBUSB_ERROR_TIMEOUT is
 * indistinguishable from "BootROM not listening yet"; above hello_to_max,
 * the ceiling exists because some phones genuinely take that long to answer
 * once they are listening. The device can't tell you which situation you're
 * in, so the ramp buys more attempts at cheap timeouts early — when "not
 * listening yet" is the likelier explanation — while still reaching the full
 * patient timeout by the time enough short tries have failed to make that
 * less likely. Rationale, not a guarantee: on some phones the narrow window
 * really does need a near-hello_to_max wait from the very first try, which
 * is what SPDHOST_BROM_NO_RAMP=1 is for. */
/* P0-3: one `hello` event per try, sent only after that try's outcome is
 * known (never between its send and its receive). MS is from the start of
 * the BootROM hello, -1 for a loader hello (which has no wall clock). */
static void ev_hello(const char *stage, int try_no, int of, const char *result, long long ms)
{
	if (spd_ev_fd < 0)
		return;
	if (ms >= 0)
		spd_event("hello", "\"stage\":\"%s\",\"try\":%d,\"of\":%d,\"result\":\"%s\",\"ms\":%lld",
			stage, try_no, of, result, ms);
	else
		spd_event("hello", "\"stage\":\"%s\",\"try\":%d,\"of\":%d,\"result\":\"%s\"",
			stage, try_no, of, result);
}
#define EV_HELLO(st, t, of, res, ms) do { if (spd_ev_fd >= 0) ev_hello(st, t, of, res, ms); } while (0)

static int ramp_hello_to(int i, int lo, int hi, int ramp)
{
	if (ramp <= 1 || lo >= hi)
		return hi;
	if (i >= ramp - 1)
		return hi;
	return lo + (int)((long long)(hi - lo) * i / (ramp - 1));
}

int spd_check_baud(struct spd *io, int nbytes, int tries)
{
	int i;
	int brom = (nbytes == 1);
	int wait_ms;
	int hello_to;      /* ceiling; also this try's timeout when brom==0 */
	int hello_to_min;  /* brom only: ramp floor */
	int ramp_tries;    /* brom only: tries to reach the ceiling over */
	int wall_ms;
	int wall_explicit;
	int brom_trace;
	int reacqs_max = 0;
	int reacqs_done = 0;
	long long t0 = 0;

	/* BootROM hello (raw 1×0x7e): patient defaults + wall; tries arg ignored.
	 * hello_to uses SPDHOST_BROM_TIMEOUT only (default 3000) — not max'd with
	 * global --timeout / usb.timeout_ms (that still applies to CONNECT/bulk/loader).
	 *
	 * Each try's own receive timeout ramps from SPDHOST_BROM_TIMEOUT_MIN
	 * (default 250) up to SPDHOST_BROM_TIMEOUT over SPDHOST_BROM_TIMEOUT_RAMP
	 * tries (default 6), then holds at the ceiling. A timed-out try that used
	 * a short timeout costs little wall budget, so more of them fit before
	 * SPDHOST_BROM_WALL_MS runs out — which matters because the BootROM's
	 * listen window is often shorter than one try at the old fixed 3000ms.
	 * SPDHOST_BROM_NO_RAMP=1 disables this and every try uses the ceiling,
	 * matching the previous fixed-timeout behaviour.
	 *
	 * If SPDHOST_BROM_WALL_MS is not set, the wall is computed from `tries`
	 * and the ramp so that all of them actually fit (previously the 20000ms
	 * default only fit 5-6 of the documented 15 tries; the rest were silently
	 * never attempted). An explicit SPDHOST_BROM_WALL_MS always wins. */
	if (brom) {
		tries = env_int("SPDHOST_BROM_TRIES", 15, 1, 100);
		wait_ms = env_int("SPDHOST_BROM_PAUSE_MS", 500, 0, 5000);
		hello_to = env_int("SPDHOST_BROM_TIMEOUT", 3000, 1, 600000);
		hello_to_min = env_int("SPDHOST_BROM_TIMEOUT_MIN", 250, 1, hello_to);
		ramp_tries = env_int("SPDHOST_BROM_TIMEOUT_RAMP", 6, 1, tries);
		if (env_int("SPDHOST_BROM_NO_RAMP", 0, 0, 1))
			hello_to_min = hello_to; /* ramp_hello_to() then returns hello_to for every i */
		brom_trace = io->verbose || env_int("SPDHOST_BROM_TRACE", 0, 0, 1);
		/* Default OFF: forced USB close/reopen mid-hello re-prompts termux-usb
		 * Allow and often hits claim BUSY. Soft OUT TIMEOUT retries + wall stay
		 * on the same FD. REACQ>0 = soft same-handle settle+retry only (no reopen). */
		reacqs_max = env_int("SPDHOST_BROM_REACQ", 0, 0, 2);
		{
			const char *w = getenv("SPDHOST_BROM_WALL_MS");
			wall_explicit = w && w[0];
		}
		if (wall_explicit) {
			wall_ms = env_int("SPDHOST_BROM_WALL_MS", 20000, 1000, 120000);
		} else {
			long long budget = 0;
			for (i = 0; i < tries; i++) {
				if (i) budget += wait_ms;
				budget += ramp_hello_to(i, hello_to_min, hello_to, ramp_tries);
			}
			wall_ms = (int)(budget > 120000 ? 120000 : budget < 1000 ? 1000 : budget);
		}
		t0 = mono_ms();
		/* Always-on short start line (hello_to + wall + tries). */
		fprintf(stderr, "brom: hello hello_to=%d..%d(x%d) wall=%d%s tries=%d\n",
			hello_to_min, hello_to, ramp_tries, wall_ms,
			wall_explicit ? "" : "(auto)", tries);
		if (brom_trace)
			fprintf(stderr, "brom: check-baud start nbytes=1 tries=%d pause=%d hello_to=%d..%d(x%d) wall=%d%s reacq=%d @%lldms\n",
				tries, wait_ms, hello_to_min, hello_to, ramp_tries, wall_ms,
				wall_explicit ? "" : "(auto)", reacqs_max, t0);
	} else {
		wait_ms = 200;
		hello_to = io->usb.timeout_ms;
		hello_to_min = hello_to;
		ramp_tries = 1;
		wall_ms = 0;
		brom_trace = 0;
	}

reacq_restart:
	for (i = 0; i < tries; i++) {
		int n;
		int rc;
		int saved_to;
		int try_to = brom ? ramp_hello_to(i, hello_to_min, hello_to, ramp_tries) : hello_to;
		long long now;

		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopping check-baud\n");
			return -1;
		}
		if (brom) {
			now = mono_ms();
			if (now - t0 >= wall_ms) {
				fprintf(stderr, "check baud: wall %d ms exceeded after %d of %d tries\n",
					wall_ms, i, tries);
				EV_HELLO("brom", i, tries, "wall", now - t0);
				break;
			}
			if (brom_trace)
				fprintf(stderr, "brom: try %d of %d start @%lldms\n",
					i + 1, tries, now - t0);
		}
		if (i)
			pause_ms(wait_ms);
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopping check-baud\n");
			return -1;
		}
		if (brom) {
			now = mono_ms();
			if (now - t0 >= wall_ms) {
				fprintf(stderr, "check baud: wall %d ms exceeded after %d of %d tries\n",
					wall_ms, i, tries);
				EV_HELLO("brom", i, tries, "wall", now - t0);
				break;
			}
		}
		spd_encode(io, BSL_CMD_CHECK_BAUD, NULL, (size_t)nbytes);
		/* Hello-only timeout for send; do not leave global usb.timeout_ms raised. */
		saved_to = io->usb.timeout_ms;
		io->usb.timeout_ms = try_to;
		rc = spd_send(io);
		io->usb.timeout_ms = saved_to;
		if (brom && brom_trace)
			fprintf(stderr, "brom: try %d of %d send rc=%d to=%dms @%lldms\n",
				i + 1, tries, rc, try_to, mono_ms() - t0);
		if (rc < 0) {
			EV_HELLO(brom ? "brom" : "loader", i + 1, tries, io->usb.gone ? "gone" : rc == -2 ? "send-timeout" : "send-error",
				brom ? mono_ms() - t0 : -1);
			if (reopen_if_gone(io) == 0)
				continue;
			/* BootROM only: send TIMEOUT (-2, gone unset) is a soft fail —
			 * same as recv timeout: keep trying within the wall (optional soft A2). */
			if (brom && rc == -2 && !io->usb.gone) {
				fprintf(stderr, "brom: try %d of %d send TIMEOUT (soft retry) @%lldms\n",
					i + 1, tries, mono_ms() - t0);
				now = mono_ms();
				if (now - t0 >= wall_ms) {
					fprintf(stderr, "check baud: wall %d ms exceeded after %d of %d tries\n",
						wall_ms, i + 1, tries);
					EV_HELLO("brom", i + 1, tries, "wall", now - t0);
					break;
				}
				continue;
			}
			return -1;
		}
		n = spd_recv(io, try_to);
		if (brom && brom_trace) {
			if (n == 0)
				fprintf(stderr, "brom: try %d of %d recv timeout @%lldms\n",
					i + 1, tries, mono_ms() - t0);
			else if (n < 0)
				fprintf(stderr, "brom: try %d of %d recv disconnect/err @%lldms\n",
					i + 1, tries, mono_ms() - t0);
			else
				fprintf(stderr, "brom: try %d of %d recv n=%d @%lldms\n",
					i + 1, tries, n, mono_ms() - t0);
		}
		if (n < 0) {
			EV_HELLO(brom ? "brom" : "loader", i + 1, tries, io->usb.gone ? "gone" : "recv-error", brom ? mono_ms() - t0 : -1);
			if (reopen_if_gone(io) == 0)
				continue;
			return -1;
		}
		if (n == 0) {
			fprintf(stderr, "check baud %d/%d: timeout\n", i + 1, tries);
			EV_HELLO(brom ? "brom" : "loader", i + 1, tries, "timeout", brom ? mono_ms() - t0 : -1);
			if (brom) {
				now = mono_ms();
				if (now - t0 >= wall_ms) {
					fprintf(stderr, "check baud: wall %d ms exceeded after %d of %d tries\n",
						wall_ms, i + 1, tries);
					EV_HELLO("brom", i + 1, tries, "wall", now - t0);
					break;
				}
			}
			continue;
		}
		if (spd_type(io) != BSL_REP_VER) {
			fprintf(stderr, "check baud %d/%d: response 0x%04x\n",
				i + 1, tries, spd_type(io));
			EV_HELLO(brom ? "brom" : "loader", i + 1, tries, "response", brom ? mono_ms() - t0 : -1);
			continue;
		}
		{
			unsigned plen = 0;
			const uint8_t *payload = spd_payload(io, &plen);
			fprintf(stderr, "version: %.*s\n", (int)plen, (const char *)payload);
		}
		EV_HELLO(brom ? "brom" : "loader", i + 1, tries, "ver", brom ? mono_ms() - t0 : -1);
		return 0;
	}

	/* A2: after try/wall budget miss with no VER, optional soft same-FD reacq.
	 * Never force gone / never close+reopen mid-hello (that re-prompts termux-usb
	 * Allow and often claim BUSY on a still-open grant). Soft path: line-state +
	 * settle/drain on the current handle, then restart tries with a fresh wall. */
	if (brom && reacqs_done < reacqs_max) {
		fprintf(stderr, "brom: hello timeout; soft reacq same FD (reacq %d of %d)\n",
			reacqs_done + 1, reacqs_max);
		if (spd_usb_line_state(&io->usb) != 0)
			fprintf(stderr, "brom: soft reacq: line-state failed; continuing same FD\n");
		spd_brom_after_line_state(io);
		reacqs_done++;
		t0 = mono_ms();
		if (brom_trace)
			fprintf(stderr, "brom: soft reacq %d of %d done; restarting check-baud (fresh wall=%d @0ms)\n",
				reacqs_done, reacqs_max, wall_ms);
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopping check-baud\n");
			return -1;
		}
		goto reacq_restart;
	}
	return -1;
}

int spd_check_baud_loader(struct spd *io)
{
	int i;
	/* sfd_tool sends one 0x7e after FDL1 on phones. The older dumper
	 * sends four. Try the phone form first, then the older one. */
	for (i = 0; i < 10; i++) {
		int nbytes = i < 6 ? 1 : 4;
		int n;
		if (i)
			pause_ms(500);
		spd_encode(io, BSL_CMD_CHECK_BAUD, NULL, (size_t)nbytes);
		if (spd_send(io) < 0) {
			EV_HELLO("loader", i + 1, 10, io->usb.gone ? "gone" : "send-error", -1);
			if (reopen_if_gone(io) == 0)
				continue;
			return -1;
		}
		n = spd_recv(io, io->usb.timeout_ms);
		if (n < 0) {
			EV_HELLO("loader", i + 1, 10, io->usb.gone ? "gone" : "recv-error", -1);
			if (reopen_if_gone(io) == 0)
				continue;
			return -1;
		}
		if (n == 0) {
			fprintf(stderr, "loader check baud %d (%d x 0x7e): timeout\n", i + 1, nbytes);
			EV_HELLO("loader", i + 1, 10, "timeout", -1);
			continue;
		}
		if (spd_type(io) != BSL_REP_VER) {
			fprintf(stderr, "loader check baud %d: response 0x%04x\n", i + 1, spd_type(io));
			EV_HELLO("loader", i + 1, 10, "response", -1);
			continue;
		}
		{
			unsigned plen = 0;
			const uint8_t *p = spd_payload(io, &plen);
			fprintf(stderr, "version: %.*s\n", (int)plen, (const char *)p);
		}
		EV_HELLO("loader", i + 1, 10, "ver", -1);
		return 0;
	}
	return -1;
}

int spd_connect(struct spd *io)
{
	spd_encode(io, BSL_CMD_CONNECT, NULL, 0);
	return spd_check_ok(io);
}

/* spd_dump spd_dump.c:425 and :706 -- `if (keep_charge) { encode_msg(io,
 * BSL_CMD_KEEP_CHARGE, NULL, 0); if (!send_and_check(io)) DBG_LOG("KEEP_CHARGE
 * FDL1\n"); }`. Sent once per run, right after the FDL1-stage CMD_CONNECT, and
 * it tells the loader to keep charging the battery while it runs. A refusal is
 * not an error: the reference only logs the success, so a loader that does not
 * know the command still flashes. 0 = the loader took it. */
int spd_keep_charge(struct spd *io)
{
	spd_encode(io, BSL_CMD_KEEP_CHARGE, NULL, 0);
	if (spd_send(io) < 0)
		return -1;
	if (spd_recv(io, io->usb.timeout_ms) <= 0)
		return -1;
	return spd_type(io) == BSL_REP_ACK ? 0 : -1;
}

static uint8_t *load_file(const char *path, size_t *out)
{
	FILE *f = fopen(path, "rb");
	off_t n;
	uint8_t *buf;
	if (!f) {
		fprintf(stderr, "open %s: %s\n", path, strerror(errno));
		exit(1);
	}
	/* ftell returns a 32-bit long on arm32. fseeko/ftello stay 64-bit. */
	if (fseeko(f, 0, SEEK_END) != 0)
		spd_die("fseek");
	n = ftello(f);
	if (n < 0 || (unsigned long long)n > (unsigned long long)SIZE_MAX)
		spd_die("ftell");
	if (fseeko(f, 0, SEEK_SET) != 0)
		spd_die("fseek");
	buf = malloc((size_t)n);
	if (!buf)
		spd_die("out of memory");
	if (n && fread(buf, 1, (size_t)n, f) != (size_t)n)
		spd_die("short read");
	fclose(f);
	*out = (size_t)n;
	return buf;
}

int spd_send_loader(struct spd *io, const char *path, uint32_t addr)
{
	size_t size = 0;
	uint8_t *mem = load_file(path, &size);
	uint8_t hdr[8];
	size_t off;
	uint64_t ev_last = 0;
	int step = io->step > 0 && io->step < 528 ? io->step : 528;

	if (size > 0xffffffffu)
		spd_die("loader too big");
	wr32be(hdr, addr);
	wr32be(hdr + 4, (uint32_t)size);
	spd_encode(io, BSL_CMD_START_DATA, hdr, 8);
	if (spd_check_ok(io))
		exit(1);
	for (off = 0; off < size; ) {
		size_t n = size - off;
		if (n > (size_t)step)
			n = (size_t)step;
		spd_encode(io, BSL_CMD_MIDST_DATA, mem + off, n);
		if (spd_check_ok(io))
			exit(1);
		off += n;
		SPD_EV_PROGRESS("loader", path, off, size, &ev_last);
	}
	spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
	if (spd_check_ok(io))
		exit(1);
	free(mem);
	fprintf(stderr, "sent %s (%zu bytes) at 0x%08x\n", path, size, addr);
	return 0;
}

/* exec_addr path (BootROM only). Mirrors spd_dump.c's non-v2 branch:
 *   send_file(io, execfile, exec_addr, end_data=0, step=528, 0, 0)
 * i.e. BSL_CMD_START_DATA(addr,size) then BSL_CMD_MIDST_DATA chunks, with
 * NO BSL_CMD_END_DATA and NO BSL_CMD_EXEC_DATA. The caller then goes straight
 * to spd_check_baud_loader(). spd_dump uses a fixed 528-byte step here, so we
 * do too, to keep the on-wire chunking byte-identical.
 *
 * Ack handling: spd_dump's send_buf() calls send_and_check() on every packet,
 * including the last MIDST, and would ERR_EXIT on a timeout. In practice the
 * no-verify stub can seize execution the instant its last byte lands, so the
 * final MIDST's ack may never arrive. We read acks for START and every MIDST
 * but the last exactly like spd_dump; on the final MIDST we send and TOLERATE
 * a missing/timeout ack (and a non-ACK type), because that is the stub taking
 * over — not an error. The bytes put on the wire are identical either way. */
/* The final MIDST of a download the stub takes over from: send it, then accept
 * a missing ack, a recv error or any non-ACK type. The bytes on the wire are
 * what matter; the reference's send_and_check would exit here, but the stub
 * running is the normal reason for silence. Shared by the two exec_addr paths
 * so they cannot drift. */
static void send_final_chunk(struct spd *io, const char *what)
{
	int got;

	if (io->dry) {
		/* Test hook: SPDHOST_DRY_EXEC_NOACK=1 simulates the stub seizing
		 * execution before it acks the last chunk. */
		const char *e = getenv("SPDHOST_DRY_EXEC_NOACK");
		io->dry_drop_ack = e && e[0] == '1';
	}
	if (spd_send(io) < 0) {
		/* A USB reset as the stub starts is expected; anything else is a
		 * real send failure (spd_dump exits here too). */
		if (reopen_if_gone(io) != 0) {
			fprintf(stderr, "%s: send of final chunk failed\n", what);
			exit(1);
		}
	} else if ((got = spd_recv(io, io->usb.timeout_ms)) == 0) {
		fprintf(stderr, "%s: no ack on final chunk "
			"(stub likely running) - continuing\n", what);
	} else if (got < 0) {
		if (reopen_if_gone(io) != 0)
			fprintf(stderr, "%s: recv error after final chunk - continuing\n", what);
	} else if (spd_type(io) != BSL_REP_ACK) {
		fprintf(stderr, "%s: final chunk response 0x%04x "
			"(stub likely running) - continuing\n", what, spd_type(io));
	}
}

int spd_send_exec_file(struct spd *io, const char *path, uint32_t addr)
{
	size_t size = 0;
	uint8_t *mem = load_file(path, &size);
	uint8_t hdr[8];
	size_t off;
	int step = 528; /* match spd_dump send_file(...528...) */

	if (size > 0xffffffffu)
		spd_die("exec file too big");
	if (size == 0)
		spd_die("exec file is empty");
	wr32be(hdr, addr);
	wr32be(hdr + 4, (uint32_t)size);
	spd_encode(io, BSL_CMD_START_DATA, hdr, 8);
	if (spd_check_ok(io))
		exit(1);
	for (off = 0; off < size; ) {
		size_t n = size - off;
		if (n > (size_t)step)
			n = (size_t)step;
		spd_encode(io, BSL_CMD_MIDST_DATA, mem + off, n);
		if (off + n >= size)
			send_final_chunk(io, "exec_addr");
		else if (spd_check_ok(io))
			exit(1);
		off += n;
	}
	/* No END_DATA, no EXEC_DATA — exactly like spd_dump's exec_addr path. */
	free(mem);
	fprintf(stderr, "exec_addr: sent %s (%zu bytes) at 0x%08x (no END/EXEC)\n",
		path, size, addr);
	return 0;
}

int spd_send_loader_appended(struct spd *io, const char *path, uint32_t addr,
	const char *stub, uint32_t stub_addr)
{
	size_t size = 0, ssize = 0;
	uint8_t *mem = load_file(path, &size);
	uint8_t *smem = load_file(stub, &ssize);
	uint8_t hdr[8];
	uint8_t *zeros;
	size_t off;
	int step = 528; /* spd_dump's v2 branch sends every frame at a fixed 528 */
	uint64_t gap;

	if (size > 0xffffffffu)
		spd_die("loader too big");
	if (ssize > 0xffffffffu || ssize == 0)
		spd_die("exec file too big or empty");
	/* spd_dump: `int gapsize = exec_addr - addr - execsize;` -- a stub that is
	 * not past the end of the loader leaves a negative gap, and its loop then
	 * sends no filler at all. Mirror that instead of underflowing. */
	gap = (uint64_t)stub_addr > (uint64_t)addr + size
		? (uint64_t)stub_addr - addr - size : 0;

	wr32be(hdr, addr);
	wr32be(hdr + 4, (uint32_t)size);
	spd_encode(io, BSL_CMD_START_DATA, hdr, 8);
	if (spd_check_ok(io))
		exit(1);
	/* FDL1 itself, with NO END_DATA: the download stays open. */
	for (off = 0; off < size; ) {
		size_t n = size - off;
		if (n > (size_t)step)
			n = (size_t)step;
		spd_encode(io, BSL_CMD_MIDST_DATA, mem + off, n);
		if (spd_check_ok(io))
			exit(1);
		off += n;
	}
	/* The filler, up to the stub's address. The reference sends an
	 * uninitialized malloc(528) here; nothing reads it, so zeros are sent. */
	zeros = calloc(1, (size_t)step);
	if (!zeros)
		spd_die("out of memory");
	if (ssize > 0xffff) {
		free(zeros);
		free(mem);
		free(smem);
		fprintf(stderr, "exec_addr2: stub %s (%zu bytes) exceeds max frame size\n", stub, ssize);
		return -1;
	}
	for (off = 0; off < (size_t)gap; ) {
		size_t n = (size_t)gap - off;
		if (n > (size_t)step)
			n = (size_t)step;
		spd_encode(io, BSL_CMD_MIDST_DATA, zeros, n);
		if (spd_check_ok(io))
			exit(1);
		off += n;
	}
	free(zeros);
	/* The stub: ONE MIDST with the whole file (spd_dump's
	 * `encode_msg(BSL_CMD_MIDST_DATA, buf, execsize)`), which is also the last
	 * packet of the download -- so its ack may never come. */
	spd_encode(io, BSL_CMD_MIDST_DATA, smem, (uint32_t)ssize);
	send_final_chunk(io, "exec_addr2");
	free(mem);
	free(smem);
	fprintf(stderr, "exec_addr2: sent %s (%zu bytes) at 0x%08x + %zu zero bytes,"
		" then %s (%zu bytes) in the same download (no END/EXEC)\n",
		path, size, addr, (size_t)gap, stub, ssize);
	return 0;
}

/* spd_dump get_Da_Info() (common.c:1955): the reply to EXEC_DATA on a loader that
 * answers BSL_REP_INCOMPATIBLE_PARTITION carries its Da_Info. Two shapes on the
 * wire: a `newt` key/length/value list, or the DA_INFO_T struct itself
 * (common.h:162, packed). Only two fields change what we do, so only two are
 * read: dwStorageType (BSL: key 6 / offset 16) and bDisableHDLC (key 0 /
 * offset 4). bSupportRawData (key 2 / offset 9) and dwFlushSize are decoded by
 * the reference into a raw-data write protocol this tool does not implement;
 * see the README's divergence list. */
static void da_info_parse(struct spd *io)
{
	unsigned plen = 0;
	const uint8_t *pl = spd_payload(io, &plen);
	uint32_t hdlc = 0, storage = 0;

	if (plen > 6 && rd32le(pl) == 0x7477656e) { /* "newt" */
		size_t off = 4;
		while (off + 4 <= plen) {
			uint16_t key = (uint16_t)(pl[off] | ((uint16_t)pl[off + 1] << 8));
			uint16_t vlen = (uint16_t)(pl[off + 2] | ((uint16_t)pl[off + 3] << 8));
			off += 4;
			if (off + vlen > plen)
				break;
			if (key == 0 && vlen >= 4)
				hdlc = rd32le(pl + off);
			else if (key == 6 && vlen >= 4)
				storage = rd32le(pl + off);
			off += vlen;
		}
	} else if (plen >= 20) { /* DA_INFO_T: dwVersion, bDisableHDLC, ... dwStorageType */
		hdlc = rd32le(pl + 4);
		storage = rd32le(pl + 16);
	}
	if (storage)
		io->storage = (int)storage;
	if (hdlc)
		io->hdlc_off_wanted = 1;
	fprintf(stderr, "FDL2: incompatible partition\n");
}

int spd_exec(struct spd *io, int timeout_ms, int allow_incompatible)
{
	unsigned t;
	spd_encode(io, BSL_CMD_EXEC_DATA, NULL, 0);
	if (spd_send(io) < 0) {
		/* The loader often resets USB as it starts, before the ack. */
		if (reopen_if_gone(io) == 0)
			return 0;
		return -1;
	}
	{
		int n = spd_recv(io, timeout_ms);
		if (n < 0) {
			if (reopen_if_gone(io) == 0)
				return 0;
			return -1;
		}
		if (n == 0) {
			fprintf(stderr, "timeout waiting for exec\n");
			return -1;
		}
	}
	t = spd_type(io);
	if (t == BSL_REP_ACK)
		return 0;
	if (allow_incompatible && t == BSL_REP_INCOMPATIBLE_PARTITION) {
		/* The reply body is the loader's Da_Info (spd_dump.c:731-732). */
		da_info_parse(io);
		return 0;
	}
	fprintf(stderr, "exec response 0x%04x\n", t);
	return -1;
}

/* spd_dump's fdl2 stage, after the EXEC_DATA reply (spd_dump.c:736-752): ask the
 * loader for its flash info, then honour a Da_Info request to turn HDLC off.
 * A BSL_REP_READ_FLASH_INFO reply is NAND (Da_Info.dwStorageType = 0x101); any
 * other reply is logged and ignored, exactly as the reference does -- most
 * loaders answer nothing useful here. Non-fatal either way: a device that does
 * not answer is not asked twice. */
int spd_flash_info(struct spd *io)
{
	unsigned t;

	spd_encode(io, BSL_CMD_READ_FLASH_INFO, NULL, 0);
	if (spd_send(io) < 0)
		return -1;
	if (spd_recv(io, io->usb.timeout_ms) <= 0)
		return -1;
	t = spd_type(io);
	if (t == BSL_REP_READ_FLASH_INFO) {
		io->storage = SPD_STORAGE_NAND;
		fprintf(stderr, "Storage is nand\n");
	} else if (t != BSL_REP_ACK) {
		fprintf(stderr, "unexpected response (0x%04x)\n", t);
	}
	if (io->hdlc_off_wanted) {
		spd_encode(io, BSL_CMD_DISABLE_TRANSCODE, NULL, 0);
		if (!spd_check_ok(io)) {
			io->flags &= ~SPD_F_TRANSCODE;
			if (io->verbose)
				fprintf(stderr, "DISABLE_TRANSCODE\n");
		}
	}
	return 0;
}


int spd_chip_uid(struct spd *io)
{
	unsigned t, n = 0, i;
	const uint8_t *p;
	spd_encode(io, BSL_CMD_READ_CHIP_UID, NULL, 0);
	if (spd_send(io) < 0)
		return -1;
	{
		int got = spd_recv(io, io->usb.timeout_ms);
		if (got == 0)
			spd_die("timeout waiting for chip uid");
		if (got < 0)
			return -1;
	}
	t = spd_type(io);
	if (t != BSL_REP_READ_CHIP_UID) {
		fprintf(stderr, "chip uid response 0x%04x\n", t);
		return -1;
	}
	p = spd_payload(io, &n);
	printf("chip-uid:");
	for (i = 0; i < n; i++)
		printf(" %02x", p[i]);
	printf("\n");
	return 0;
}

int spd_simple(struct spd *io, unsigned type)
{
	spd_encode(io, type, NULL, 0);
	return spd_check_ok(io);
}

int spd_selftest(void)
{
	static const uint8_t msg[] = "123456789";
	struct spd *io;
	uint8_t body[8] = {0x00, 0x00, 0x00, 0x01, 0x11, 0x22};
	uint8_t odd[5] = {0x00, 0x00, 0x00, 0x01, 0x11};
	uint8_t payload[4] = {0x7e, 0x7d, 0x00, 0x01};
	uint8_t unesc[64];
	unsigned sum;
	int i, n, esc;

	if (crc16(msg, 9) != 0x31c3) {
		fprintf(stderr, "crc16 self-test failed: %04x\n", crc16(msg, 9));
		return 1;
	}
	/* Even length: both checksum modes byte-swap. Value checked against
	 * an independent implementation of the same fold. */
	sum = sum16(body, 6, CHK_FIXZERO);
	if (sum != 0xeedc || sum16(body, 6, CHK_ORIG) != 0xeedc) {
		fprintf(stderr, "sum16 self-test failed: %04x\n", sum);
		return 1;
	}
	/* Odd length: FIXZERO does not swap; ORIG does. */
	sum = sum16(odd, 5, CHK_FIXZERO);
	if (sum != 0xfeee || sum16(odd, 5, CHK_ORIG) != 0xeefe) {
		fprintf(stderr, "sum16 odd-length self-test failed: %04x / %04x\n",
			sum, sum16(odd, 5, CHK_ORIG));
		return 1;
	}

	io = spd_new(0, 0);
	io->flags = SPD_F_TRANSCODE | SPD_F_CRC16;
	spd_encode(io, BSL_CMD_CONNECT, NULL, 0);
	/* Mark, escaped body, mark. Body is 6 bytes plus places 0x7e would grow. */
	if (io->enc[0] != HDLC_MARK || io->enc[io->enc_len - 1] != HDLC_MARK) {
		fprintf(stderr, "frame marks missing\n");
		return 1;
	}
	if (io->enc_len < 8) {
		fprintf(stderr, "frame too short\n");
		return 1;
	}

	/* Encode a body that contains HDLC specials; unescape and match raw. */
	spd_encode(io, BSL_CMD_MIDST_DATA, payload, sizeof(payload));
	if (io->enc[0] != HDLC_MARK || io->enc[io->enc_len - 1] != HDLC_MARK) {
		fprintf(stderr, "escaped frame marks missing\n");
		return 1;
	}
	esc = 0;
	n = 0;
	for (i = 1; i < io->enc_len - 1; i++) {
		uint8_t a = io->enc[i];
		if (esc) {
			unesc[n++] = (uint8_t)(a ^ 0x20);
			esc = 0;
			continue;
		}
		if (a == HDLC_ESC) {
			esc = 1;
			continue;
		}
		if (a == HDLC_MARK) {
			fprintf(stderr, "unescape saw bare mark inside frame\n");
			return 1;
		}
		unesc[n++] = a;
	}
	if (esc || n != io->raw_len || memcmp(unesc, io->raw, (size_t)n) != 0) {
		fprintf(stderr, "encode/unescape round-trip failed (n=%d raw_len=%d)\n",
			n, io->raw_len);
		return 1;
	}
	/* Escaped form must contain 0x7d 0x5e (for 0x7e) and 0x7d 0x5d (for 0x7d). */
	{
		int saw_7e = 0, saw_7d = 0;
		for (i = 1; i < io->enc_len - 2; i++) {
			if (io->enc[i] == HDLC_ESC && io->enc[i + 1] == (HDLC_MARK ^ 0x20))
				saw_7e = 1;
			if (io->enc[i] == HDLC_ESC && io->enc[i + 1] == (HDLC_ESC ^ 0x20))
				saw_7d = 1;
		}
		if (!saw_7e || !saw_7d) {
			fprintf(stderr, "escape of 0x7e/0x7d missing in encoded frame\n");
			return 1;
		}
	}

	spd_free(io);
	printf("self-test ok\n");
	return 0;
}
