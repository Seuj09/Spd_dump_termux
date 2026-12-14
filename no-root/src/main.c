#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64

#include "proto.h"
#include "dumpcmd.h"
#include "writecmd.h"
#include "sha256.h"
#include "dhtb.h"
#include "pac.h"
#include "events.h"
#include "plan.h"
#include "loaders.h"
#include "ops.h"

#include <errno.h>
#include <stdarg.h>
#include <fcntl.h>
#include <dirent.h>
#include <getopt.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <sys/stat.h>
#include <unistd.h>

/* P0-2 `spdhost caps`. The build stamps the commit it was built from
 * (Makefile and scripts/cross-arm32.sh pass -DSPDHOST_BUILD_SHA); a build
 * outside git says "unknown". SPDHOST_PROTOCOL is the caller interface
 * version (commands, their arguments and exit codes, SPDHOST_STATUS_FILE
 * keys): it changes only when something existing changes incompatibly. A
 * new feature adds a cap instead. */
#ifndef SPDHOST_BUILD_SHA
#define SPDHOST_BUILD_SHA "unknown"
#endif
/* P0-3 follow-up (a): 1 when the build tree had uncommitted changes to
 * tracked files, 0 when clean; stamped next to the sha. */
#ifndef SPDHOST_BUILD_DIRTY
#define SPDHOST_BUILD_DIRTY "unknown"
#endif
#define SPDHOST_CAPS_FORMAT 1
#define SPDHOST_PROTOCOL 1

volatile sig_atomic_t spd_interrupted = 0;

/* SIGINT/SIGTERM: set a flag and return. Everything unsafe to call from a
 * signal handler (libusb, fprintf) happens later, at a checkpoint the caller
 * already visits between tries/chunks — never here. A second signal restores
 * the default action, so a stuck loop can still be force-killed by hitting
 * Ctrl-C twice. */
static void on_interrupt(int sig)
{
	spd_interrupted = 1;
	signal(sig, SIG_DFL);
}

static void install_signal_handlers(void)
{
	struct sigaction sa;
	memset(&sa, 0, sizeof(sa));
	sa.sa_handler = on_interrupt;
	sigemptyset(&sa.sa_mask);
	sa.sa_flags = 0; /* no SA_RESTART: let a blocked syscall return EINTR */
	sigaction(SIGINT, &sa, NULL);
	sigaction(SIGTERM, &sa, NULL);
}

static void usage(void)
{
	fprintf(stderr,
		"spdhost — Unisoc download-mode client (one USB device per run)\n"
		"\n"
		"Desktop:\n"
		"  spdhost [--vid 1782 --pid 4d00] <commands>\n"
		"Termux (fd comes from termux-usb -E):\n"
		"  spdhost-usb <commands>\n"
		"  spdhost --usb-fd \"$TERMUX_USB_FD\" <commands>\n"
		"\n"
		"Options:\n"
		"  --usb-fd N          adopt an already-open usbfs descriptor\n"
"  env TERMUX_USB_FD / SPD_USB_FD  same as --usb-fd when unset\n"
		"  --usb-fd-sock PATH  take the usbfs descriptor from an app's unix socket\n"
		"                      (same uid only; README \"USB fd socket\")\n"
		"  --vid/--pid         desktop enumeration (default 1782:4d00)\n"
		"  --timeout MS        bulk timeout (default 1000)\n"
		"  --step N            partition chunk size, decimal or 0x hex; clamped to\n"
		"                      0xf800 and rounded up to 0x800 (spd_dump blk_size)\n"
		"                      (default 4096; 0xf800 after an fdl at 0x5500 or\n"
		"                      0x65000800, like spd_dump's highspeed blk_size)\n"
		"  --keep-going        a failed read-part is logged and the next command\n"
		"                      runs; exit status is 1 and failures are listed\n"
		"  --no-line-state     skip the smartphone line-state control transfer\n"
		"  --yes               do not prompt before write / erase / repartition / reboot-*\n"
		"                      Does NOT authorize verity, frp-reset, danger-erase, or a\n"
		"                      repartition that moves rows before the last.\n"
		"  --dangerous         authorize those without a typed word. The menu\n"
		"                      never passes this. A terminal user types dangerous.\n"
		"  --confirm-token SHA256  authorize ONE misc write (reboot-*, write-part\n"
		"                      misc; for set-active the sha256 of its patch\n"
		"                      line, see set-active) whose exact bytes have this sha256; any\n"
		"                      other bytes are refused before sending. For a\n"
		"                      caller that already took a typed confirm.\n"
		"  --confirm-plan SHA  run the plan `spdhost plan` printed (same commands):\n"
		"                      rebuilt before USB opens, refused on any difference,\n"
		"                      single use (nonce), 10 min; it is then the only\n"
		"                      authorization (no prompt; not with --yes/--dangerous/\n"
		"                      --confirm-token/--dry-run). README \"Confirm-plan\".\n"
		"  --part-xml DIR      leave partition_<unixtime>.xml in DIR every time the\n"
		"                      partition table is read (spd_dump writes that file\n"
		"                      on every session; the menu points DIR at the dump\n"
		"                      folder). env SPDHOST_PART_XML_DIR when unset.\n"
		"  --verbose\n"
		"  --self-test         framing check, no device\n"
		"  --spd-dump-slot     set-active/write-parts write spd_dump's exact slot\n"
		"                      block (other slot tries 1, successful 0)\n"
		"  --dry-run           no USB: fake ACK/VER replies, print each packet\n"
		"                      (DRY <cmd> addr/len) to stdout; for sequence tests\n"
		"  --events FD|PATH    JSON-lines progress events (stage, hello tries,\n"
		"                      bytes/total, per-command result) to an open FD >= 3\n"
		"                      or appended to PATH. Never waits: events a slow or\n"
		"                      absent reader cannot take are dropped and counted.\n"
		"\n"
		"Commands, run in order on the same connection:\n"
		"  ping [--fdl]                 BootROM hello, or FDL hello with --fdl\n"
		"  exec_addr ADDR [FILE]        BootROM stage only, before the first fdl:\n"
		"                               send FDL1 (START/MIDST/END), then FILE at\n"
		"                               ADDR (START/MIDST, no END, no EXEC) so the\n"
		"                               no-verify stub starts FDL1 (spd_dump's\n"
		"                               exec_addr). FILE defaults to\n"
		"                               fdl/<soc>/custom_exec_no_verify_<hex>.bin\n"
		"                               next to spdhost, <soc> being the chip the\n"
		"                               address belongs to (6501xxxx ums9230,\n"
		"                               3ee8/3f48 ums512, 4ee8/4f48 sc9863a).\n"
		"                               A stub whose chip does not match the\n"
		"                               first fdl's address is refused (0x65000800,\n"
		"                               0x5500, 0x5000). ADDR 0 disables.\n"
		"  exec_addr2 ADDR [FILE]       the same, with the stub appended to FDL1's\n"
		"                               own download (zero filler, then the stub,\n"
		"                               one START, no END) for a BootROM that takes\n"
		"                               only one download (spd_dump's exec_addr2).\n"
		"  loadexec FILE                exec_addr taken from FILE's own name\n"
		"                               (custom_exec_no_verify_<hex>.bin); sends\n"
		"                               nothing and is BootROM stage only.\n"
		"  loadexec2 FILE               the same, in exec_addr2's one-download form.\n"
		"  fdl FILE ADDR                send one loader and execute it\n"
		"  loadfdl FILE                 the same, with ADDR read out of FILE's\n"
		"                               name: the last 0X (or 0x) in it.\n"
		"  parts [FILE]                 list partitions (FILE or '-' optional)\n"
		"  partition-list [FILE]        the same table as the XML repartition\n"
		"                               reads back, size in MiB, last row\n"
		"                               0xffffffff ('take the rest'). Dump it,\n"
		"                               edit it, feed it to repartition.\n"
		"  read-part NAME OFF SIZE OUT  SIZE may be - or full (or 0xffffffff) for\n"
		"                               the whole partition, like spd_dump read_part\n"
		"  print (or p)                 the live table as read, splloader 256KB\n"
		"                               first then one row per line in MiB, in\n"
		"                               spd_dump's own layout\n"
		"  read-parts FILE.xml [DIR]    spd_dump read_parts: every partition the\n"
		"                               list names into DIR/NAME.bin, in order.\n"
		"                               Skips userdata and names not in the table;\n"
		"                               splloader is 256 KiB; size 0xffffffff asks\n"
		"                               the device; the rest are MiB. DIR defaults\n"
		"                               to `path`, then the current directory.\n"
		"  check-part NAME              print 1 when the partition exists, 0 when\n"
		"                               it does not (a note on stderr), like\n"
		"                               spd_dump check_part. Needs parts.\n"
		"  part-size NAME               print the byte size from the live table,\n"
		"                               0 when absent, like spd_dump size_part /\n"
		"                               part_size. Needs parts.\n"
		"  dump all|all_lite|NAME DIR   after parts, same session: size from the\n"
		"                               live table (units -> bytes like spd_dump),\n"
		"                               slot from misc, splloader 256K in all*,\n"
		"                               skips blackbox/cache/userdata. Writes\n"
		"                               DIR/NAME.img (failed: NAME.img.partial),\n"
		"                               DIR/dump-manifest.txt. Keeps going.\n"
		"  dump preset_modem DIR        spd_dump r preset_modem: every l_* and nr_*\n"
		"                               row, plus misc when the device is A/B\n"
		"  dump preset_resign DIR       spd_dump r preset_resign: vbmeta, splloader,\n"
		"                               uboot, sml, trustos, teecfg, boot, recovery\n"
		"  ops dump DIR --preset P [--preset P ...] [--headroom MIB]\n"
		"                               reads the table into DIR/meta/, plans the\n"
		"                               bytes from it, refuses before any read when\n"
		"                               DIR has less free space than that + MIB\n"
		"                               (default 64), dumps, then writes size-checked\n"
		"                               sha256 lines to DIR/meta/SHA256SUMS. P: all,\n"
		"                               all_lite, preset_modem, preset_resign, imei,\n"
		"                               or partition names (README \"ops dump\").\n"
		"  misc-backup FILE             read all of misc to FILE and check it;\n"
		"                               a later misc write in this session is\n"
		"                               then read back and verified. Failure\n"
		"                               stops the session before any write.\n"
		"  misc-backup-expect FILE SHA256  misc-backup, then stop the session\n"
		"                               unless the misc read hashes to SHA256\n"
		"                               (misc unchanged since an earlier read).\n"
		"  write-part NAME FILE     one partition. misc is 2048 bytes or the\n"
		"                          whole partition. fixnv1 uses NV framing.\n"
		"                          A same-size NAME_bak is also written when\n"
		"                          the device is not A/B. Does not edit vbmeta.\n"
		"  write-part-plain NAME FILE  write-part to NAME only: never the NAME_bak\n"
		"                          copy, never a temporary repartition.\n"
		"  wof NAME OFF FILE      spd_dump wof: put FILE into the partition at\n"
		"                         OFF. At OFF 0 the partition becomes exactly\n"
		"                         FILE; past 0 the whole partition is read to\n"
		"                         <NAME>.bin, patched, and written back. Not\n"
		"                         fixnv / runtimenv / userdata (spd_dump's own\n"
		"                         blacklist). Same confirm as write-part.\n"
		"  wov NAME OFF VALUE     the same with 4 bytes, little-endian, max\n"
		"                         0xffffffff (spd_dump wov).\n"
		"  firstmode MODE_ID      spd_dump firstmode: write MODE_ID + 0x53464D00\n"
		"                         at miscdata+0x2420 (the mode the device boots\n"
		"                         into). Reads miscdata whole if OFFSET is not 0,\n"
		"                         so it needs the partition table.\n"
		"  path [DIR]             where wof / wov / firstmode put the <NAME>.bin\n"
		"                         they build (default: the current directory).\n"
		"                         An explicit output path in read-part / dump /\n"
		"                         read_flash / read_mem is used exactly as given.\n"
		"  w-force NAME FILE       spd_dump w_force: rename the row to 'w_force'\n"
		"                          in a temporary table, write, then send the\n"
		"                          table back. Gets through where a plain write\n"
		"                          is refused, and is the one write that does not\n"
		"                          stop at the row's size. Never splloader or misc.\n"
		"  write-parts DIR         restore: every image in DIR (NAME.img), skip\n"
		"                          the inactive slot, then set the active slot.\n"
		"                          write-parts-a / write-parts-b force that slot\n"
		"                          when those files exist. Run parts first.\n"
		"                          super without metadata.img erases metadata.\n"
		"                          No w_force repartition.\n"
		"  write-files DIR         flash: every named image, including the\n"
		"                          inactive slot. Does not erase metadata and\n"
		"                          does not change the active slot.\n"
		"  repartition FILE.xml    replace the partition table from XML\n"
		"                          <Partition id=\"..\" size=\"..\"/>. Destructive.\n"
		"                          Prints the XML against the live table first;\n"
		"                          refuses duplicate names, a total past the live\n"
		"                          capacity, and any session that did not save the\n"
		"                          current table as XML (--part-xml DIR).\n"
		"  set-active a|b [--bcb recovery|fastboot]\n"
		"                          one session: read misc, patch the slot block at\n"
		"                          0x800 (and with --bcb the BCB at 0), write the\n"
		"                          whole misc, verify; with --bcb also reset. Keeps\n"
		"                          the other slot's tries/successful (see\n"
		"                          --spd-dump-slot). Refused without uboot_a/uboot_b.\n"
		"                          --confirm-token = sha256 of the line\n"
		"                          'spdhost-set-active <a|b> <BCB sha256|none>\\n'.\n"
		"  pack-slot a|b IN OUT    offline: patch a misc image at offset 0x800\n"
		"  gen-spl-unlock IN OUT   offline: patch a dumped splloader into an\n"
		"                          unlock image (DHTB, aarch64). Ported from the\n"
		"                          release's x86-64 gen_spl-unlock so it runs here.\n"
		"  gen-spl-unlock-legacy IN OUT   the same for an older SoC generation\n"
		"  gen-fdl1-dl IN OUT      offline: patch an fdl1 for download mode\n"
		"  chsize IN OUT           offline: cut a DHTB image to its real size\n"
		"  unpac [-d DIR] {list|extract|check} FILE.pac [names]\n"
		"                          offline: read or extract a Spreadtrum .pac\n"
		"  plan <commands>         offline: print and store the confirm-plan of\n"
		"                          those commands (every gated step, image sha256,\n"
		"                          target, saved table) ending plan-sha256=SHA\n"
		"  caps                    offline: build sha, protocol version and\n"
		"                          capability flags, key=value lines (README)\n"
		"  loaders check [--soc S|none] [--exec ADDR|0] [--stub F] FDL1 A1 FDL2 A2\n"
		"                          offline: chip/pair/stub check of a loader set\n"
		"                          against fdl/index (also: loaders list|verify)\n"
		"  images list DIR [--json] [--verify]\n"
		"                          offline: the images a restore of DIR picks,\n"
		"                          with size and the meta/SHA256SUMS digest\n"
		"  The ten offline commands open no USB and ignore the device options.\n"
		"  Unlike the release tools they never overwrite their input file.\n"
		"  read_flash ADDR OFF SIZE OUT  raw read by address, no partition\n"
		"                               table involved (spd_dump read_flash).\n"
		"                               All three are 32-bit; a bigger value is\n"
		"                               refused before anything is sent.\n"
		"  read_mem ADDR SIZE OUT  the same opcode for RAM (spd_dump read_mem:\n"
		"                          the address goes in the offset field).\n"
		"  erase_flash ADDR SIZE   raw erase by address (spd_dump erase_flash).\n"
		"                          --yes confirms it; it never names a partition,\n"
		"                          so erase-part's blacklist has nothing to match.\n"
		"  erase-part NAME         not persist, not splloader, not all. NAME is\n"
		"                          resolved first, as spd_dump does: boot -> boot_a\n"
		"                          on slot a, 0 -> splloader; the refusals apply to\n"
		"                          the resolved name. erase-part userdata is\n"
		"                          refused: unlike spd_dump's `e userdata` it would\n"
		"                          NOT write the wipe BCB to misc and does NOT erase\n"
		"                          persist, so recovery would have nothing to format.\n"
		"                          Factory reset is menu [10]->[1] (write-part misc\n"
		"                          misc/misc-wipe.bin).\n"
		"  verity 0|1 [DIR]        DANGEROUS. Byte 0x7B of vbmeta (spd_dump): the low\n"
		"                          byte of the AVB header's big-endian flags at 0x78.\n"
		"                          0 writes 0x01 (HASHTREE_DISABLED, dm-verity off),\n"
		"                          1 writes 0x00 on each vbmeta* that exists.\n"
		"                          Refuses a partition without the AVB0 magic. Saves\n"
		"                          each original as DIR/vbmeta-before-<name>-<time>.img\n"
		"                          (DIR: --part-xml folder, else .) and prints its\n"
		"                          sha256 first. Needs an UNLOCKED bootloader to boot.\n"
		"                          Needs parts. Over 64MB is refused. --yes is not enough.\n"
		"  frp-reset OUT           DANGEROUS. Read all of the FRP partition to OUT,\n"
		"                          check the file size, then erase it: whichever of\n"
		"                          frp / persist the table has. With both, set\n"
		"                          SPDHOST_FRP_PART=frp|persist (getprop ro.frp.pst)\n"
		"                          or it refuses. A failed or short read does not\n"
		"                          erase. Needs parts.\n"
		"                          Over 512MB is refused.\n"
		"  danger-erase NAME       DANGEROUS. Only persist, persist_a, persist_b,\n"
		"                          splloader, splloader_bak. erase-part still refuses\n"
		"                          those names. --yes is not enough.\n"
		"  chip-uid\n"
		"  reboot-recovery            2048-byte BCB spliced into misc, whole misc\n"
		"                             written + verified, then reset\n"
		"  reboot-fastboot            same with --fastboot recovery arg\n"
		"  reset\n"
		"  power-off                  also accepted as poweroff (release menu)\n"
		"\n"
		"ADDR, OFF and SIZE accept a 0x hex prefix and a K/M/G suffix.\n"
		"The first fdl talks to BootROM (CRC-16). A second fdl talks to FDL1\n"
		"(additive checksum). Loaders and addresses must match that exact chip.\n"
		"This tree ships one example pair under fdl/ums9230/infinix/; a wrong\n"
		"pair or address can brick the phone.\n"
		"\n"
		"reboot-recovery and reboot-fastboot synthesize a 2048-byte Android\n"
		"bootloader_message (boot-recovery at offset 0; fastbootd also puts\n"
		"recovery\\n--fastboot\\n at 0x40), write exactly those 2048 bytes to\n"
		"partition \"misc\", then reset. Do not erase misc; do not write more\n"
		"than 2048 at offset 0 (A/B bootloader_control starts at 0x800).\n"
		"\n"
		"If the phone resets USB after a loader starts, spdhost asks termux-usb\n"
		"for a new descriptor (or scans again on the desktop) and continues\n"
		"the handshake. A reset in the middle of read-part or write-part stops\n"
		"that command. ping --fdl marks the link as already in FDL1, so the\n"
		"next fdl sends the second loader.\n");
}

static uint64_t parse_size(const char *str)
{
	char *end = NULL;
	unsigned long long n;
	int shift = 0;

	errno = 0;
	n = strtoull(str, &end, 0);
	if (end == str || errno)
		goto bad;
	if (*end) {
		if (strcmp(end, "K") == 0 || strcmp(end, "k") == 0)
			shift = 10;
		else if (strcmp(end, "M") == 0 || strcmp(end, "m") == 0)
			shift = 20;
		else if (strcmp(end, "G") == 0 || strcmp(end, "g") == 0)
			shift = 30;
		else
			goto bad;
	}
	if (shift && n > (~0ull >> shift))
		goto bad;
	return (uint64_t)(n << shift);
bad:
	fprintf(stderr, "bad size: %s\n", str);
	exit(1);
}

/* Scoped authorization from a caller that already took a typed confirm on
 * its own terminal (scripts/menu.sh): --confirm-token SHA256 authorizes ONE
 * write to partition "misc" whose exact bytes hash to SHA256. Nothing else. */
static const char *confirm_token;
/* --spd-dump-slot: set-active / write-parts write spd_dump's fresh slot block
 * (other slot priority 14, tries 1, successful 0) instead of keeping it (M1). */
static int spd_dump_slot;
static int confirm_token_used;

/* P0-4 --confirm-plan: set once the run's plan was rebuilt, matched and its
 * nonce consumed (before USB opens). Every gate then takes the matching plan
 * step instead of a prompt, and refuses anything the plan does not hold. */
static int plan_mode;
static int cur_argi = -1; /* argv index of the command being run */
static void plan_gate(int cls, const char *verb, const char *name, const uint8_t *buf, size_t len);

/* Read one line from FD (raw read(2), no stdio buffering). Returns bytes read
 * (0 = EOF), -1 on error. */
static int read_line_fd(int fd, char *buf, int cap)
{
	int n = 0;
	while (n < cap - 1) {
		char c;
		ssize_t r = read(fd, &c, 1);
		if (r < 0 && errno == EINTR)
			continue;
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
static int confirm_ask(int yes, const char *verb, const char *name)
{
	char buf[64], prompt[256], hex[3 * 64 + 1];
	int in_fd = -1, out_fd = -1, tty = -1, n, k;
	if (plan_mode) {
		plan_gate(1, verb, name, NULL, 0); /* refuses (exit) when not planned */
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
	if (tty >= 0)
		close(tty);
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
static void confirm(int yes, const char *verb, const char *name)
{
	if (!confirm_ask(yes, verb, name))
		exit(1);
}

/* spd_dump check_confirm() on the read side (dump_partition's "read userdata").
 * --yes passes it, as skip_confirm does there. A "no" is not an error: the
 * caller skips that read. */
int spd_confirm_read(int yes, const char *what)
{
	if (plan_mode)
		return confirm_ask(0, "read", what);
	if (yes) {
		fprintf(stderr, "confirmed via --yes: read '%s'\n", what);
		return 1;
	}
	return confirm_ask(0, "read", what);
}

/* verity / frp-reset / danger-erase. --yes does not pass this gate.
 * --dangerous does (tests and a caller that already took the word). */
static int dangerous_ok;

/* A typed "dangerous" covers the dangerous steps its prompt NAMED, not the rest
 * of the process. The prompt lists every dangerous step still ahead in argv and
 * only those are let through afterwards, so a chain (the unlock session erases
 * splloader_bak and then splloader) is answered once, while a step the prompt
 * never listed asks again. */
#define DANGER_MAX 8
static char danger_key[DANGER_MAX][96];
static int danger_nkey;
static int g_argc;
static char **g_argv;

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
	const char *c = g_argv[j];
	const char *a = j + 1 < g_argc ? g_argv[j + 1] : NULL;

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
	return 0;
}

static void confirm_dangerous(const char *what, const char *key)
{
	char buf[64], prompt[1024], hex[3 * 64 + 1];
	char pkey[DANGER_MAX][96], plabel[DANGER_MAX][96];
	int in_fd = -1, out_fd = -1, tty = -1, n, k, j, npend = 0;

	if (plan_mode) {
		plan_gate(2, what, what, NULL, 0);
		return;
	}
	if (dangerous_ok) {
		fprintf(stderr, "DANGEROUS confirmed via --dangerous: %s\n", what);
		return;
	}
	if (danger_authorized(key)) {
		fprintf(stderr, "spdhost: DANGEROUS confirmed earlier in this run: %s\n", what);
		return;
	}
	fprintf(stderr, "spdhost: DANGEROUS: %s. --yes does not authorize this.\n", what);
	/* Every other dangerous step still ahead in argv goes on the same prompt. */
	for (j = cur_argi + 1; cur_argi >= 0 && j < g_argc && npend < DANGER_MAX; j++) {
		char sk[96], sl[96];
		int dup = 0;
		if (!danger_step_at(j, sk, sizeof(sk), sl, sizeof(sl)) || !strcmp(sk, key))
			continue;
		for (k = 0; k < npend; k++)
			if (!strcmp(pkey[k], sk))
				dup = 1;
		if (dup)
			continue;
		memcpy(pkey[npend], sk, sizeof(sk));
		memcpy(plabel[npend], sl, sizeof(sl));
		npend++;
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
	if (tty >= 0)
		close(tty);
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
static void authorize_write(int yes, const char *verb, const char *name, const uint8_t *buf, size_t len)
{
	char got[65];
	if (plan_mode) {
		plan_gate(1, verb, name, buf, len);
		return;
	}
	if (!confirm_token) {
		confirm(yes, verb, name);
		return;
	}
	if (strcmp(name, "misc") != 0) {
		fprintf(stderr, "spdhost: --confirm-token only authorizes a misc write, not '%s'\n", name);
		confirm(yes, verb, name);
		return;
	}
	if (confirm_token_used) {
		fprintf(stderr, "spdhost: refusing a second misc write: --confirm-token authorizes one write per session\n");
		exit(1);
	}
	sha256_hex(buf, len, got);
	if (strcmp(got, confirm_token) != 0) {
		fprintf(stderr, "spdhost: confirm-token mismatch (expected %s, got %s); nothing written\n",
			confirm_token, got);
		exit(1);
	}
	confirm_token_used = 1;
	fprintf(stderr, "spdhost: confirm-token matches sha256 %s (%zu bytes to misc); authorized\n", got, len);
}

/* Whole file into memory (misc images are at most a few MiB). */
static uint8_t *load_small_file(const char *path, size_t *len, size_t cap)
{
	FILE *f = fopen(path, "rb");
	uint8_t *b;
	size_t n;
	if (!f) {
		fprintf(stderr, "open %s: %s\n", path, strerror(errno));
		return NULL;
	}
	b = malloc(cap + 1);
	n = b ? fread(b, 1, cap + 1, f) : 0;
	fclose(f);
	if (!b || n == 0 || n > cap) {
		fprintf(stderr, "%s: %s\n", path, !b ? "out of memory" : n ? "too large for misc" : "empty");
		free(b);
		return NULL;
	}
	*len = n;
	return b;
}

static void need_fdl2(struct spd *io, const char *cmd)
{
	if (io->fdl_stage < 2) {
		fprintf(stderr,
			"%s requires FDL2 (fdl_stage >= 2); run two fdl commands first (now at stage %d)\n",
			cmd, io->fdl_stage);
		exit(1);
	}
}

/* The reference gates reset, reboot-recovery, reboot-fastboot and poweroff on
 * `if (!fdl1_loaded) { DBG_LOG("FDL NOT READY"); continue; }` (spd_dump.c:1303,
 * 1314, 1330, 1347) -- all four are FDL opcodes and none of them means anything
 * to a BootROM still waiting for a loader, so at stage 0 it does nothing at all.
 * We refuse instead of skipping: a reset that silently did not happen would let
 * the menu report success and leave the phone sitting in download mode. Stage 1
 * is enough, matching the reference, which treats fdl1_loaded == -1 (FDL2
 * executed) as loaded just the same. */
static void need_fdl1(struct spd *io, const char *cmd)
{
	if (io->fdl_stage < 1) {
		fprintf(stderr,
			"%s requires a loader (fdl_stage >= 1); run an fdl command first (now at stage %d)\n",
			cmd, io->fdl_stage);
		exit(1);
	}
}

/* The reference spells six verbs with an underscore where spdhost uses a
 * hyphen (`read_part`, `check_part`, `write_part`, `write_parts`,
 * `erase_part`, `set_active`). Both spellings are accepted so a command line
 * copied out of spd_dump's own documentation runs unchanged; the rest of the
 * reference's underscore names (read_parts, partition_list,
 * size_part/part_size, w_force, keep_charge, read_flash, read_mem,
 * erase_flash) are already spelled that way in the dispatch chain. Returns
 * the canonical name, or NULL when S is already one. */
static const char *cmd_alias(const char *s)
{
	static const struct { const char *ref, *ours; } tab[] = {
		{ "read_part", "read-part" },
		{ "check_part", "check-part" },
		{ "write_part", "write-part" },
		{ "write_parts", "write-parts" },
		{ "erase_part", "erase-part" },
		/* spd_dump.c:1220 spells the A/B slot switch with an underscore; the
		 * line above it in its own usage text is `set_active {a,b}`. A command
		 * line copied out of spd_dump's documentation has to run unchanged. */
		{ "set_active", "set-active" },
	};
	size_t k;
	for (k = 0; k < sizeof(tab) / sizeof(tab[0]); k++)
		if (strcmp(s, tab[k].ref) == 0)
			return tab[k].ours;
	return NULL;
}

static int is_command(const char *s)
{
	const char *a = cmd_alias(s);
	if (a)
		s = a;
	return strcmp(s, "ping") == 0 || strcmp(s, "fdl") == 0 ||
		strcmp(s, "loadfdl") == 0 || strcmp(s, "exec_addr") == 0 ||
		strcmp(s, "exec_addr2") == 0 ||
		strcmp(s, "loadexec") == 0 || strcmp(s, "loadexec2") == 0 ||
		strcmp(s, "parts") == 0 || strcmp(s, "read-part") == 0 ||
		strcmp(s, "read-parts") == 0 || strcmp(s, "read_parts") == 0 ||
		strcmp(s, "print") == 0 || strcmp(s, "p") == 0 ||
		strcmp(s, "partition-list") == 0 || strcmp(s, "partition_list") == 0 ||
		strcmp(s, "check-part") == 0 ||
		strcmp(s, "part-size") == 0 || strcmp(s, "size_part") == 0 ||
		strcmp(s, "part_size") == 0 ||
		strcmp(s, "write-part") == 0 || strcmp(s, "write-part-plain") == 0 ||
		strcmp(s, "w-force") == 0 ||
		strcmp(s, "w_force") == 0 || strcmp(s, "erase-part") == 0 ||
		strcmp(s, "wof") == 0 || strcmp(s, "wov") == 0 ||
		strcmp(s, "firstmode") == 0 || strcmp(s, "path") == 0 ||
		strcmp(s, "keep_charge") == 0 || strcmp(s, "keep-charge") == 0 ||
		strcmp(s, "read_flash") == 0 || strcmp(s, "read_mem") == 0 ||
		strcmp(s, "erase_flash") == 0 ||
		strcmp(s, "verity") == 0 || strcmp(s, "frp-reset") == 0 ||
		strcmp(s, "danger-erase") == 0 ||
		strcmp(s, "write-parts") == 0 || strcmp(s, "write-parts-a") == 0 ||
		strcmp(s, "write-parts-b") == 0 || strcmp(s, "write-files") == 0 ||
		strcmp(s, "repartition") == 0 ||
		strcmp(s, "set-active") == 0 || strcmp(s, "pack-slot") == 0 ||
		strcmp(s, "chip-uid") == 0 ||
		strcmp(s, "reboot-recovery") == 0 || strcmp(s, "reboot-fastboot") == 0 ||
		strcmp(s, "reset") == 0 || strcmp(s, "dump") == 0 ||
		strcmp(s, "ops") == 0 ||
		strcmp(s, "misc-backup") == 0 || strcmp(s, "misc-backup-expect") == 0 ||
		strcmp(s, "power-off") == 0 || strcmp(s, "poweroff") == 0;
}

static int need(int argc, int i, int n, const char *what)
{
	if (i + n >= argc) {
		fprintf(stderr, "%s: missing argument\n", what);
		exit(1);
	}
	return 0;
}

/* Defined with the other command state, below: whether to send KEEP_CHARGE. */
static int keep_charge_on(void);

/* The chip an exec stub address belongs to (the release package's stubs, by
 * address), or NULL for an address this tree does not ship a stub for. */
static const char *exec_chip(uint32_t ea)
{
	if ((ea & 0xffff0000u) == 0x65010000u)
		return "ums9230";
	if (ea == 0x3ee8 || ea == 0x3f48)
		return "ums512";
	if (ea == 0x4ee8 || ea == 0x4f48)
		return "sc9863a";
	return NULL;
}

/* M4: FDL1's load address for that chip. A stub built for one BootROM run
 * behind another chip's FDL1 address jumps into the wrong memory map. */
static uint32_t exec_chip_fdl1(const char *chip)
{
	if (!chip)
		return 0;
	if (!strcmp(chip, "ums9230"))
		return 0x65000800u;
	if (!strcmp(chip, "ums512"))
		return 0x5500u;
	return 0x5000u; /* sc9863a */
}

static void do_fdl(struct spd *io, int line, const char *path, uint32_t addr)
{
	if (io->fdl_stage == 0 && io->exec_addr) {
		const char *chip = exec_chip(io->exec_addr);
		uint32_t want = exec_chip_fdl1(chip);
		if (chip && addr != want) {
			fprintf(stderr,
				"fdl: refusing: exec stub 0x%x is the %s stub, which goes with FDL1 at 0x%x, "
				"not 0x%x. Pick the chip's own addresses (menu option 3); nothing sent\n",
				io->exec_addr, chip, want, addr);
			exit(1);
		}
	}
	if (io->fdl_stage == 0) {
		io->flags |= SPD_F_CRC16 | SPD_F_TRANSCODE;
		if (!io->linked) {
			if (line && spd_usb_line_state(&io->usb))
				exit(1);
			if (line)
				spd_brom_after_line_state(io);
			/* nbytes==1: BootROM path; tries arg ignored (SPDHOST_BROM_*). */
			if (spd_check_baud(io, 1, 4))
				exit(1);
			if (spd_connect(io))
				exit(1);
			io->linked = 1;
		}
		if (io->exec_addr && io->exec_v2) {
			/* spd_dump exec_addr2/loadexec2: the stub rides along in the
			 * same download, behind zero filler. */
			spd_send_loader_appended(io, path, addr, io->exec_file, io->exec_addr);
		} else {
			spd_send_loader(io, path, addr);
			if (io->exec_addr) {
				/* spd_dump non-v2 exec_addr: stub at exec_addr, no END, no EXEC. */
				spd_send_exec_file(io, io->exec_file, io->exec_addr);
			} else if (spd_exec(io, io->usb.timeout_ms > 3000 ? io->usb.timeout_ms : 3000, 0)) {
				exit(1);
			}
		}
		io->flags &= ~SPD_F_CRC16;
		if (spd_check_baud_loader(io))
			exit(1);
		if (spd_connect(io))
			exit(1);
		/* spd_dump spd_dump.c:706 sends this right after the FDL1-stage
		 * CMD_CONNECT, and only there -- the loader is the one that holds
		 * the charger on while it flashes. A loader that refuses it still
		 * flashes: the reference only prints when it is taken. */
		if (keep_charge_on() && !spd_keep_charge(io))
			fprintf(stderr, "KEEP_CHARGE FDL1\n");
		io->fdl_stage = 1;
		io->linked = 1;
		fprintf(stderr, "FDL1 is running\n");
	} else if (io->fdl_stage == 1) {
		spd_send_loader(io, path, addr);
		if (spd_exec(io, 15000, 1))
			exit(1);
		io->fdl_stage = 2;
		fprintf(stderr, "FDL2 is running\n");
		/* spd_dump spd_dump.c:736-752, the two frames between the EXEC and
		 * the table read: the flash-info ask (a BSL_REP_READ_FLASH_INFO
		 * reply means NAND) and DISABLE_TRANSCODE if the loader's Da_Info
		 * asked for it. A device that ignores the ask is not fatal. */
		spd_flash_info(io);
		/* spd_dump's FDL2 stage ends by loading the partition table
		 * (spd_dump.c:753-771 -> partition_list), so from here on every
		 * command that names a partition has one, and the session has
		 * already written partition_<time>.xml. Ours does the same read at
		 * the same point; it just does not print the table, which is
		 * `print`'s job. A device that refuses one is not fatal here.
		 * NAND is the one case the reference skips: it has no SPRD table
		 * to read, and says so instead (spd_dump.c:772). */
		if (io->storage == SPD_STORAGE_NAND)
			fprintf(stderr, "Storage is nand\n");
		else
			spd_parts_ensure(io);
	} else {
		fprintf(stderr, "only two fdl stages are supported in one run\n");
		exit(1);
	}
}

static void do_ping(struct spd *io, int line, int fdl)
{
	io->flags |= SPD_F_TRANSCODE;
	if (fdl)
		io->flags &= ~SPD_F_CRC16;
	else
		io->flags |= SPD_F_CRC16;
	if (line && spd_usb_line_state(&io->usb))
		exit(1);
	if (line)
		spd_brom_after_line_state(io);
	if (fdl) {
		if (spd_check_baud_loader(io))
			exit(1);
	} else if (spd_check_baud(io, 1, 4)) {
		/* nbytes==1 BootROM; tries arg ignored (SPDHOST_BROM_*). */
		exit(1);
	}
	if (spd_connect(io))
		exit(1);
	io->linked = 1;
	if (fdl)
		io->fdl_stage = 1;
}


/* Android bootloader_message: first 0x800 bytes of misc. A/B metadata @0x800. */
enum { SPD_MISC_BCB_LEN = 0x800 };

static int ensure_misc_backup(struct spd *io);

/* Backup misc once per session before any misc write. The file lands in the
 * current directory so a bare reboot-* or write-part misc can be restored. */
static int ensure_misc_backup(struct spd *io)
{
	char path[64];
	time_t now;
	struct tm tm;
	if (spd_misc_guard_armed())
		return 0;
	now = time(NULL);
	if (!localtime_r(&now, &tm))
		return -1;
	snprintf(path, sizeof(path), "misc-before-%04d%02d%02d-%02d%02d%02d.img",
		tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday,
		tm.tm_hour, tm.tm_min, tm.tm_sec);
	fprintf(stderr, "misc: reading the partition into %s before writing\n", path);
	return spd_misc_backup(io, path);
}

static int have_part(struct spd *io, const char *name)
{
	int i;
	for (i = 0; i < io->nparts; i++)
		if (strcmp(io->ptab[i].name, name) == 0)
			return 1;
	return 0;
}

/* SPDHOST_STATUS_FILE=PATH: one "key=value" line per result the menu reports
 * on its own (misc-verify, then the ending), appended as they happen, so a
 * misc that verified is not reported as failed when only the reset ack was
 * lost, and the other way round. */
static char last_misc_verify[16], last_ending[16]; /* P0-8: for the ops result */
static void status_note(const char *key, const char *val)
{
	const char *p = getenv("SPDHOST_STATUS_FILE");
	FILE *f;
	if (!strcmp(key, "misc-verify"))
		snprintf(last_misc_verify, sizeof(last_misc_verify), "%s", val);
	else if (!strcmp(key, "reset") || !strcmp(key, "power-off"))
		snprintf(last_ending, sizeof(last_ending), "%s", val);
	/* P0-3: every status line is also an event (the channel is a superset
	 * of this file, which is written exactly as before). */
	if (spd_ev_fd >= 0) {
		char qk[96], qv[96];
		spd_event("status", "\"key\":%s,\"value\":%s", spd_ev_q(key, qk, sizeof(qk)),
			spd_ev_q(val, qv, sizeof(qv)));
	}
	if (!p || !p[0] || !(f = fopen(p, "a")))
		return;
	fprintf(f, "%s=%s\n", key, val);
	fclose(f);
}

/* C10: the size misc-backup actually read (on an unverified table that is the
 * device's probe, not the table row), for the menu's backup-size check. */
static void status_misc_bytes(void)
{
	size_t n = 0;
	char v[32];
	spd_misc_guard_image(&n);
	snprintf(v, sizeof(v), "%zu", n);
	status_note("misc-bytes", v);
}

/* misc is written whole, always (H3). A 2048-byte BCB used to go out as one
 * 2048-byte MIDST, the way spd_dump's reboot-* does it; but a loader that
 * programs misc in 4 KiB (or larger) units fills the rest of the unit itself,
 * and on these phones the rest is the A/B slot block at 0x800. Here the BCB
 * (HEAD, HLEN bytes at 0) and/or the slot switch (WHICH, 32 bytes at 0x800)
 * are spliced into the session's current misc image -- the misc-backup read,
 * moved forward by every verified write -- and the whole partition goes back,
 * then the whole partition is read back and compared. Returns 0 only when the
 * read-back matched. */
static int misc_rmw_write(struct spd *io, const uint8_t *head, size_t hlen, char which,
	const char *label)
{
	const uint8_t *cur;
	uint8_t *img;
	size_t full = 0;
	int rc;
	if (ensure_misc_backup(io))
		return -1;
	cur = spd_misc_guard_image(&full);
	if (!cur || full < 0x820 || hlen > full) {
		fprintf(stderr, "%s: misc is %zu bytes; refusing (need at least 0x820)\n", label, full);
		return -1;
	}
	img = malloc(full);
	if (!img)
		return -1;
	memcpy(img, cur, full);
	if (head && hlen)
		memcpy(img, head, hlen);
	if (which) {
		uint8_t abc[32];
		int kept = spd_slot_abc_switch(abc, cur + 0x800, which, spd_dump_slot);
		if (kept < 0) {
			free(img);
			return -1;
		}
		memcpy(img + 0x800, abc, 32);
		fprintf(stderr, "%s: slot %c; %s\n", label, which,
			kept ? "kept the other slot's tries/successful_boot (valid bootloader_control)"
			     : spd_dump_slot ? "spd_dump's fresh slot block (--spd-dump-slot)"
					     : "spd_dump's fresh slot block (misc had no valid bootloader_control)");
	}
	fprintf(stderr, "%s: writing the whole misc (%zu bytes: %s%s%s at offset 0, rest as read)\n",
		label, full, head && hlen ? "BCB" : "", head && hlen && which ? " + " : "",
		which ? "slot block at 0x800" : "");
	rc = spd_write_part_buf(io, "misc", img, full);
	if (rc) {
		status_note("misc-verify", "not-reached");
	} else if (spd_misc_verify(io, img, full)) {
		fprintf(stderr, "misc read-back mismatch (misc-verify FAILED): NOT resetting. Restore misc from the backup.\n");
		status_note("misc-verify", "failed");
		rc = -1;
	} else {
		status_note("misc-verify", "ok");
	}
	free(img);
	return rc ? -1 : 0;
}

/* H1: the last frame of a session (NORMAL_RESET 0x05, POWER_OFF 0x17). A
 * loader that resets at once often drops off the bus before its ACK gets out;
 * libusb then answers the read with NO_DEVICE or IO. Once the frame WAS sent,
 * that is what a reset looks like, so it counts as success. A timeout (device
 * still there, no answer) or a frame that never went out stays a failure. */
static int end_session(struct spd *io, unsigned type)
{
	const char *what = type == 0x17 ? "power-off" : "reset";
	int n;
	spd_encode(io, type, NULL, 0);
	if (spd_send(io) < 0) {
		fprintf(stderr, "%s: FAILED: the frame was not sent\n", what);
		status_note(what, "not-sent");
		return -1;
	}
	n = spd_recv(io, io->usb.timeout_ms);
	if (n < 0) {
		/* B2-7.1/C9: a PIPE stall marks gone too (the hello/exec paths
		 * reacquire on it), but the device is still enumerated, so here it
		 * is NOT the reset leaving the bus. */
		if (io->usb.gone && io->usb.stalled) {
			fprintf(stderr, "%s: FAILED: USB error waiting for the ack"
				" (stall; device still on the bus)\n", what);
			status_note(what, "usb-error");
			return -1;
		}
		if (io->usb.gone) {
			fprintf(stderr, "%s: device left the bus on %s (expected)\n", what,
				type == 0x17 ? "power-off" : "reset");
			status_note(what, "left-bus");
			return 0;
		}
		fprintf(stderr, "%s: FAILED: USB error waiting for the ack\n", what);
		status_note(what, "usb-error");
		return -1;
	}
	if (n == 0) {
		fprintf(stderr, "%s: FAILED: timeout waiting for the ack (the device is still on the bus)\n", what);
		status_note(what, "timeout");
		return -1;
	}
	if (spd_type(io) != 0x80) { /* BSL_REP_ACK */
		fprintf(stderr, "%s: FAILED: reply 0x%04x instead of an ack\n", what, spd_type(io));
		status_note(what, "nack");
		return -1;
	}
	fprintf(stderr, "%s: acknowledged\n", what);
	status_note(what, "ack");
	return 0;
}

/* M5: before an ending that boots recovery (or fastbootd) on slot SLOT (0 =
 * not A/B), look at the first 4 KiB of the images that boot has to load. A
 * slot whose boot or vbmeta was never flashed (slot b on many phones) will
 * not start recovery, whatever misc says. Warnings only; nothing refused.
 * Unisoc signed images start with a DHTB header and carry the Android header
 * at 0x200, so that offset counts too. */
static void warn_boot_images(struct spd *io, int slot)
{
	static const char *const base[3] = { "boot", "recovery", "vbmeta" };
	int k;
	for (k = 0; k < 3; k++) {
		char name[40];
		uint8_t buf[4096];
		const uint8_t *p = buf;
		int ok;
		snprintf(name, sizeof(name), "%s%s", base[k], slot == 1 ? "_a" : slot == 2 ? "_b" : "");
		if (!have_part(io, name)) {
			if (k != 1)
				fprintf(stderr, "check: %s is not in the table\n", name);
			continue;
		}
		if (spd_read_part_mem(io, name, 0, sizeof(buf), buf)) {
			fprintf(stderr, "WARNING: could not read the first 4 KiB of %s\n", name);
			continue;
		}
		if (!memcmp(buf, "DHTB", 4))
			p = buf + 0x200;
		if (k == 2)
			ok = !memcmp(p, "AVB0", 4);
		else
			ok = !memcmp(p, "ANDROID!", 8) || !memcmp(p, "VNDRBOOT", 8);
		if (ok)
			fprintf(stderr, "check: %s has its %s magic\n", name, k == 2 ? "AVB0" : "boot image");
		else
			fprintf(stderr,
				"WARNING: %s has no %s magic in its first 4 KiB -- it looks empty or erased; "
				"recovery on this slot may not boot\n",
				name, k == 2 ? "AVB0" : "ANDROID!/VNDRBOOT");
	}
}

static void build_bcb(uint8_t buf[SPD_MISC_BCB_LEN], int kind)
{
	memset(buf, 0, SPD_MISC_BCB_LEN);
	memcpy(buf, "boot-recovery", 13);
	if (kind)
		memcpy(buf + 0x40, "recovery\n--fastboot\n", 20);
}

/* kind: 0 = recovery only, 1 = recovery + --fastboot at 0x40. The token (and
 * the typed confirm) cover the 2048 BCB bytes; what goes on the wire is the
 * whole misc with those bytes at 0 (misc_rmw_write). */
static int do_reboot_bcb(struct spd *io, int yes, int kind)
{
	uint8_t buf[SPD_MISC_BCB_LEN];
	const char *label = kind ? "misc (reboot-fastboot)" : "misc (reboot-recovery)";

	_Static_assert(sizeof(buf) == 0x800, "misc BCB must be exactly 2048 bytes");
	build_bcb(buf, kind);
	authorize_write(yes, kind ? "reboot-fastboot via" : "reboot-recovery via", "misc", buf, sizeof(buf));
	warn_boot_images(io, spd_active_slot(io));
	if (misc_rmw_write(io, buf, sizeof(buf), 0, label))
		return -1;
	return end_session(io, 0x05); /* BSL_CMD_NORMAL_RESET */
}

/* 2048-byte BCB or a full-partition misc image. Backup, write, read back.
 * A BCB is spliced into the current misc and the whole partition is written
 * (H3); a full image is written as it is.
 * gate=0 means the caller already confirmed this session (write-parts). */
static int write_misc_image(struct spd *io, int yes, const char *path, int gate)
{
	size_t n = 0;
	uint64_t full = spd_misc_size(io);
	uint8_t *w = load_small_file(path, &n, (size_t)full);
	int rc;
	if (!w)
		return -1;
	if (SPD_SRC_CHECK(path, w, n, "write misc")) {
		free(w);
		return -1;
	}
	if (n != SPD_MISC_BCB_LEN && n != full) {
		fprintf(stderr,
			"write misc: refusing %zu bytes (need %d for a BCB, or %llu for the whole partition)\n",
			n, SPD_MISC_BCB_LEN, (unsigned long long)full);
		free(w);
		return -1;
	}
	if (gate)
		authorize_write(yes, "write", "misc", w, n);
	if (ensure_misc_backup(io)) {
		free(w);
		return -1;
	}
	fprintf(stderr, "write misc: %zu bytes from %s\n", n, path);
	if (n == SPD_MISC_BCB_LEN && n != full) {
		rc = misc_rmw_write(io, w, n, 0, "write misc");
		free(w);
		return rc;
	}
	rc = spd_write_part_buf(io, "misc", w, n);
	if (rc) {
		status_note("misc-verify", "not-reached");
		free(w);
		return -1;
	}
	if (spd_misc_verify(io, w, n)) {
		free(w);
		fprintf(stderr, "misc read-back mismatch: stopping (no reset). Restore misc from the backup.\n");
		status_note("misc-verify", "failed");
		return -1;
	}
	status_note("misc-verify", "ok");
	free(w);
	return 0;
}

/* What `set-active` asks --confirm-token to cover: the patch, not the image.
 * "spdhost-set-active <a|b> <sha256 of the 2048-byte BCB | none>\n"; the token
 * is the sha256 of that line. The image around the patch is whatever misc
 * holds when the session reads it, so a token over the image could only come
 * from an earlier session's read -- which is the race this replaces. */
static void set_active_desc(char which, int bcb_kind, char *out, size_t cap)
{
	char h[65];
	if (bcb_kind >= 0) {
		uint8_t buf[SPD_MISC_BCB_LEN];
		build_bcb(buf, bcb_kind);
		sha256_hex(buf, sizeof(buf), h);
	} else {
		snprintf(h, sizeof(h), "none");
	}
	snprintf(out, cap, "spdhost-set-active %c %s\n", which, h);
}

/* set-active a|b [--bcb recovery|fastboot]: one session, one misc write.
 * Reads misc (misc-backup), patches the slot block at 0x800 (keeping the other
 * slot's state, see spd_slot_abc_switch) and, with BCB_KIND >= 0, the BCB at
 * [0,0x800); writes the whole misc; reads it back. The caller resets when a
 * BCB was written. gate=0: write-parts, already confirmed. */
static int set_active_slot(struct spd *io, int yes, char which, int gate, int bcb_kind)
{
	uint64_t full;
	uint8_t bcb[SPD_MISC_BCB_LEN];
	int slot = which == 'a' ? 1 : 2;
	if (which != 'a' && which != 'b') {
		fprintf(stderr, "set-active: want a or b\n");
		return -1;
	}
	if (io->nparts <= 0 || !have_part(io, "misc")) {
		fprintf(stderr, "set-active: run parts first (misc must be in the table)\n");
		return -1;
	}
	/* M6: the test select_ab trusts -- a phone without both uboot copies is
	 * not A/B, and its bootloader never reads the slot block. */
	if (!have_part(io, "uboot_a") || !have_part(io, "uboot_b")) {
		fprintf(stderr, "set-active: refusing: the table has no uboot_a/uboot_b, so this phone is not A/B; nothing written\n");
		return -1;
	}
	full = spd_misc_size(io);
	if (full < 0x820 || full > (uint64_t)SIZE_MAX) {
		fprintf(stderr, "set-active: misc size %llu is not usable\n", (unsigned long long)full);
		return -1;
	}
	if (have_part(io, "super"))
		fprintf(stderr,
			"set-active: note: this phone has a dynamic 'super' partition; slot %c's system/vendor "
			"may be EMPTY if it was never updated (OTA/flash on that slot), and a normal boot on it fails\n",
			which);
	if (gate) {
		char desc[128];
		set_active_desc(which, bcb_kind, desc, sizeof(desc));
		fprintf(stderr, "set-active: authorizing the patch: %s", desc);
		authorize_write(yes, "set-active", "misc", (const uint8_t *)desc, strlen(desc));
	}
	if (bcb_kind >= 0) {
		build_bcb(bcb, bcb_kind);
		warn_boot_images(io, slot);
	}
	if (misc_rmw_write(io, bcb_kind >= 0 ? bcb : NULL, bcb_kind >= 0 ? sizeof(bcb) : 0, which,
		"set-active"))
		return -1;
	/* The write above dropped the cached slot; we know what it is now, so
	 * say so rather than spending three frames re-reading misc. */
	spd_slot_set(io, slot);
	return 0;
}

/* misc-backup OUT, then 1 (stop before any write) unless the misc just read
 * hashes to WANT. 0 = unchanged, -1 = the backup itself failed. The menu's
 * set-slot builds its image from a misc read in an earlier session; this is
 * how the write session proves misc has not changed since (a boot, slot
 * counters, a BCB), so the write never reverts bytes nobody looked at. */
static int misc_backup_expect(struct spd *io, const char *out, const char *want)
{
	char got[65];
	size_t n = 0;
	uint8_t *b;
	if (strlen(want) != 64 || strspn(want, "0123456789abcdef") != 64) {
		fprintf(stderr, "misc-backup-expect: want a 64-digit lowercase sha256\n");
		return 1;
	}
	if (spd_misc_backup(io, out))
		return -1;
	status_misc_bytes();
	b = load_small_file(out, &n, (size_t)spd_misc_size(io));
	if (!b)
		return 1;
	sha256_hex(b, n, got);
	free(b);
	if (strcmp(got, want)) {
		fprintf(stderr, "misc-backup-expect: misc CHANGED since it was read (now sha256 %s,"
			" expected %s). Stopping before any write; the backup of the current misc"
			" is %s.\n", got, want, out);
		return 1;
	}
	fprintf(stderr, "misc-backup-expect: misc is unchanged (sha256 %s)\n", got);
	return 0;
}

/* P0-8 `ops misc-reboot` / `ops set-active` (ops.h). One session, one misc
 * write, the backup in DIR/meta/ and SHA256SUMS before the write. Keep rule
 * (A4, audit6 C10): a backup that was read back OK is never deleted, whatever
 * happens after it (expect mismatch, refused gate, failed write or verify, a
 * lost reset ack); only a file that failed its own read-back is removed, and
 * then nothing was written. Returns 0 when misc verified (and, for an op that
 * resets, the reset counted as done). */
static int run_ops_misc(struct spd *io, const struct spd_ops_misc_args *a, int yes)
{
	const char *op = a->set_active ? "set-active" : "misc-reboot";
	const char *target = a->set_active ? (a->which == 'a' ? "a" : "b") : a->bcb ? "fastboot" : "recovery";
	char path[1200], rel[256], hex[65] = "", qd[1100], qr[300];
	uint64_t bytes = 0;
	int rc;
	last_misc_verify[0] = last_ending[0] = 0;
	if (io->nparts <= 0 || !have_part(io, "misc")) {
		fprintf(stderr, "ops %s: run parts first (misc must be in the live table); nothing written\n", op);
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"refused\",\"why\":\"no-table\"", op, target);
		return 1;
	}
	if (a->set_active && (!have_part(io, "uboot_a") || !have_part(io, "uboot_b"))) {
		fprintf(stderr, "ops set-active: refusing: the table has no uboot_a/uboot_b, so this phone is not"
			" A/B; nothing read or written\n");
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"refused\",\"why\":\"not-ab\"", op, target);
		return 1;
	}
	if (spd_ops_backup_path(a->dir, path, sizeof(path), rel, sizeof(rel))) {
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"refused\",\"why\":\"backup-dir\"", op, target);
		return 1;
	}
	fprintf(stderr, "ops %s %s: misc backup -> %s (the write is skipped if it fails)\n", op, target, path);
	status_note("misc-backup", rel);
	rc = a->expect ? misc_backup_expect(io, path, a->expect) : spd_misc_backup(io, path);
	if (!a->expect && !rc)
		status_misc_bytes();
	if (rc < 0) {
		/* The read-back of this run's own new file failed: no write was
		 * reached, and this file is not a copy of anything. */
		unlink(path);
		status_note("misc-backup-state", "removed");
		fprintf(stderr, "ops %s: misc backup FAILED; nothing written (the incomplete %s was removed)\n",
			op, rel);
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"failed\",\"why\":\"backup\","
			"\"backup\":%s,\"backup_state\":\"removed\"", op, target, spd_ev_q(rel, qr, sizeof(qr)));
		return 1;
	}
	if (spd_ops_sums_record(a->dir, rel, hex, &bytes)) {
		/* The backup is good (read back above); only the bookkeeping failed. */
		fprintf(stderr, "ops %s: could not record %s in %s/meta/SHA256SUMS; stopping before the write"
			" (backup kept)\n", op, rel, a->dir);
		status_note("misc-backup-state", "kept");
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"failed\",\"why\":\"sha256sums\","
			"\"backup\":%s,\"backup_state\":\"kept\"", op, target, spd_ev_q(rel, qr, sizeof(qr)));
		return 1;
	}
	status_note("misc-backup-sha256", hex);
	status_note("misc-backup-state", "kept");
	fprintf(stderr, "ops %s: backup %s, %llu bytes, sha256 %s (recorded in meta/SHA256SUMS; kept)\n",
		op, rel, (unsigned long long)bytes, hex);
	SPD_EV("misc-backup", "\"op\":\"%s\",\"dir\":%s,\"file\":%s,\"bytes\":%llu,\"sha256\":\"%s\"",
		op, spd_ev_q(a->dir, qd, sizeof(qd)), spd_ev_q(rel, qr, sizeof(qr)), (unsigned long long)bytes, hex);
	if (rc > 0) {
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"refused\",\"why\":\"misc-changed\","
			"\"backup\":%s,\"backup_state\":\"kept\"", op, target, spd_ev_q(rel, qr, sizeof(qr)));
		return 1;
	}
	if (a->set_active) {
		rc = set_active_slot(io, yes, a->which, 1, a->bcb);
		if (!rc && a->ending)
			rc = end_session(io, a->ending);
	} else {
		rc = do_reboot_bcb(io, yes, a->bcb);
	}
	fprintf(stderr, "ops %s %s: %s. misc backup kept: %s/%s\n"
		"  restore (typed confirm): write-part misc %s/%s reset\n", op, target,
		rc ? (strcmp(last_misc_verify, "ok") ? "FAILED" : "misc written and verified; the reset did not complete")
		   : a->ending == 0x05 ? "misc written, verified, reset" : a->ending == 0x17 ?
		   "misc written, verified, powered off" : "misc written and verified",
		a->dir, rel, a->dir, rel);
	SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"%s\",\"misc_verify\":\"%s\",\"ending\":\"%s\","
		"\"backup\":%s,\"backup_state\":\"kept\"", op, target, rc ? "failed" : "ok",
		last_misc_verify[0] ? last_misc_verify : "not-reached",
		a->ending ? (last_ending[0] ? last_ending : "not-run") : "caller",
		spd_ev_q(rel, qr, sizeof(qr)));
	return rc ? 1 : 0;
}

static int erase_refused(const char *name)
{
	if (!strcmp(name, "persist") || !strcmp(name, "persist_a") || !strcmp(name, "persist_b") ||
		!strcmp(name, "all") || !strcmp(name, "erase_all") ||
		!strcmp(name, "splloader") || !strcmp(name, "splloader_bak")) {
		fprintf(stderr,
			"erase-part: refusing '%s' (no persist erase, no erase-all, no splloader erase)\n",
			name);
		return 1;
	}
	return 0;
}

static int part_named(struct spd *io, const char *name)
{
	int i;
	if (!io || io->nparts <= 0)
		return 0;
	for (i = 0; i < io->nparts; i++)
		if (!strcmp(io->ptab[i].name, name))
			return 1;
	return 0;
}

/* The size of PATH in bytes, -1 when it cannot be read. */
static int file_size(const char *path, uint64_t *out)
{
	FILE *f;
	off_t n;
	f = fopen(path, "rb");
	if (!f)
		return -1;
	if (fseeko(f, 0, SEEK_END) != 0) {
		fclose(f);
		return -1;
	}
	n = ftello(f);
	fclose(f);
	if (n < 0)
		return -1;
	*out = (uint64_t)n;
	return 0;
}

/* `path [DIR]`: where a command that names its own output file puts it.
 * NULL means the current directory, which is what spd_dump's empty savepath
 * means. Read by wof / wov / firstmode. */
static const char *save_dir;

/* `keep_charge [0|1]`: spd_dump's own default is 1 (spd_dump.c:155), and the
 * command exists there to turn it off. Sentinel-initialised so the environment
 * can still override the default, the way the other transport knobs work. */
static int keep_charge = -1;

static int keep_charge_on(void)
{
	if (keep_charge >= 0)
		return keep_charge;
	{
		const char *v = getenv("SPDHOST_NO_KEEP_CHARGE");
		return !(v && v[0] && strcmp(v, "0") != 0);
	}
}

static int plan_readback(struct spd *io, const char *name, int slot, const char *path);

/* write-part NAME FILE, and the tail of wof / wov / firstmode, which build the
 * same kind of image file and then flash it. Every write confirm is here, so
 * no path into a partition can skip the one write-part takes. */
static int do_write_part(struct spd *io, int yes, const char *name, const char *path)
{
	int part_slot;
	if (strcmp(name, "misc") == 0)
		return write_misc_image(io, yes, path, 1);
	authorize_write(yes, "write", name, NULL, 0);
	part_slot = io->nparts > 0 ? spd_active_slot(io) : 0;
	if (spd_write_named(io, name, path, part_slot))
		return -1;
	return plan_readback(io, name, part_slot, path);
}

static int same_file_size(const char *path, uint64_t expect)
{
	FILE *f;
	off_t n;
	f = fopen(path, "rb");
	if (!f)
		return -1;
	if (fseeko(f, 0, SEEK_END) != 0) {
		fclose(f);
		return -1;
	}
	n = ftello(f);
	fclose(f);
	if (n < 0)
		return -1;
	return (uint64_t)n == expect ? 0 : -1;
}

/* G10/N3/C7: the partition that holds FRP. SPDHOST_FRP_PART (frp or persist,
 * from `getprop ro.frp.pst`) always wins. A table with only one of the two
 * uses that one. A table with BOTH and no SPDHOST_FRP_PART gives NULL: which
 * one holds FRP is phone-specific (persist also holds DRM keys/calibration on
 * phones whose FRP lives in frp), so the caller refuses and asks instead of
 * guessing. */
static const char *frp_base(struct spd *io)
{
	char r[40];
	uint64_t sz_frp = 0, sz_per = 0;
	int have_frp = 0, have_per = 0;
	const char *env;
	env = getenv("SPDHOST_FRP_PART");
	if (env && env[0]) {
		if (!strcmp(env, "frp"))
			return "frp";
		if (!strcmp(env, "persist"))
			return "persist";
	}
	if (!io || io->nparts <= 0)
		return "persist";
	have_frp = spd_lookup_part(io, "frp", spd_active_slot(io), r, sizeof(r), &sz_frp) == 0 && sz_frp;
	have_per = spd_lookup_part(io, "persist", spd_active_slot(io), r, sizeof(r), &sz_per) == 0 && sz_per;
	if (have_frp && have_per)
		return NULL;
	if (have_frp)
		return "frp";
	return "persist";
}

static void frp_base_refused(void)
{
	const char *env = getenv("SPDHOST_FRP_PART");
	if (env && env[0])
		fprintf(stderr, "frp-reset: ignoring SPDHOST_FRP_PART=%s (use frp or persist)\n", env);
	fprintf(stderr, "frp-reset: this table has both frp and persist; set SPDHOST_FRP_PART"
		" to the one `getprop ro.frp.pst` names (frp or persist). Nothing read or erased.\n");
}

/* Backup the FRP partition (frp, else persist), then erase it. A short or
 * failed read leaves the partition. */
static int frp_reset(struct spd *io, const char *out)
{
	char resolved[40];
	uint64_t sz = 0;
	int slot, lk;
	const char *base;

	if (!io || io->nparts <= 0) {
		fprintf(stderr, "frp-reset: run parts first; nothing sent\n");
		return -1;
	}
	slot = spd_active_slot(io);
	base = frp_base(io);
	if (!base) {
		frp_base_refused();
		return -1;
	}
	lk = spd_lookup_part(io, base, slot, resolved, sizeof(resolved), &sz);
	if (lk != 0 || sz == 0) {
		fprintf(stderr, "frp-reset: %s is not in the live table; nothing sent\n", base);
		return -1;
	}
	if (!strcmp(base, "frp")) {
		fprintf(stderr, "frp-reset: this table has a separate %s partition, which is where FRP"
			" lives; that is the one backed up and erased. persist is left alone.\n", resolved);
	} else {
		char fr[40];
		uint64_t fsz = 0;
		if (spd_lookup_part(io, "frp", slot, fr, sizeof(fr), &fsz) == 0 && fsz)
			fprintf(stderr, "frp-reset: SPDHOST_FRP_PART=persist: backing up and erasing %s;"
				" the %s row is left alone.\n", resolved, fr);
	}
	/* R1: a guessed table unit may have scaled this row; size it by the
	 * device instead, or do not touch it. G1: a table the probe corrected
	 * has device-confirmed sizes already. */
	if (!spd_ptab_sizes_verified(io)) {
		uint64_t probed = spd_check_partition(io, resolved, 1, 0);
		if (probed && probed < (2ull << 20))
			probed = 0; /* N2 */
		if (!probed) {
			fprintf(stderr, "frp-reset: table unit unverified and the device gave no size for %s;"
				" nothing erased\n", resolved);
			return -1;
		}
		if (probed != sz)
			fprintf(stderr, "frp-reset: table unit unverified; using the device's size for %s:"
				" %llu bytes (table says %llu)\n", resolved,
				(unsigned long long)probed, (unsigned long long)sz);
		sz = probed;
	}
	/* The read streams to a file. The cap only stops a corrupt table from
	 * filling the disk. A normal persist image is well under this. */
	if (sz > (512ull << 20)) {
		fprintf(stderr, "frp-reset: %s is %llu bytes, over the 512MB cap; nothing erased\n",
			resolved, (unsigned long long)sz);
		return -1;
	}
	fprintf(stderr, "DANGEROUS frp-reset: reading %s (%llu bytes) to %s, then erasing it\n",
		resolved, (unsigned long long)sz, out);
	if (spd_read_part(io, resolved, 0, sz, out)) {
		fprintf(stderr, "frp-reset: read failed; %s was not erased\n", resolved);
		return -1;
	}
	if (same_file_size(out, sz)) {
		fprintf(stderr, "frp-reset: %s size does not match %llu; %s was not erased\n",
			out, (unsigned long long)sz, resolved);
		return -1;
	}
	if (spd_erase_part(io, resolved)) {
		fprintf(stderr, "frp-reset: erase of %s failed; backup is %s\n", resolved, out);
		return -1;
	}
	fprintf(stderr, "DANGEROUS frp-reset: erased %s after backup %s\n", resolved, out);
	return 0;
}

static int danger_erase(struct spd *io, const char *name)
{
	int persist, spl, listed;

	persist = !strcmp(name, "persist") || !strcmp(name, "persist_a") || !strcmp(name, "persist_b");
	spl = !strcmp(name, "splloader") || !strcmp(name, "splloader_bak");
	if (!persist && !spl) {
		fprintf(stderr,
			"danger-erase: refusing '%s' (only persist, persist_a, persist_b, splloader, splloader_bak); nothing sent\n",
			name);
		return -1;
	}
	listed = part_named(io, name);
	if (persist && !listed) {
		fprintf(stderr, "danger-erase: %s is not in the live table; nothing sent\n", name);
		return -1;
	}
	if (spl && io->nparts > 0 && !listed)
		fprintf(stderr, "danger-erase: %s is not in the live table; erasing that name anyway\n", name);
	fprintf(stderr, "DANGEROUS erase: %s\n", name);
	return spd_erase_part(io, name);
}

static int run_write_plan(struct spd *io, int yes, const char *dir, int force_ab, int flash_each)
{
	struct spd_op *ops;
	int n = 0, k;
	confirm(yes, flash_each ? "write each named image from" : "write all partitions from", dir);
	ops = spd_plan_writes(io, dir, force_ab, flash_each, &n);
	if (!ops)
		return -1;
	for (k = 0; k < n; k++) {
		if (ops[k].kind == SPD_OP_WRITE && !strcmp(ops[k].name, "misc")) {
			if (write_misc_image(io, yes, ops[k].path, 0)) {
				free(ops);
				return -1;
			}
		} else if (ops[k].kind == SPD_OP_WRITE) {
			int part_slot = ops[k].slot == 'a' ? 1 : ops[k].slot == 'b' ? 2 : 0;
			if (spd_write_named(io, ops[k].name, ops[k].path, part_slot) ||
				plan_readback(io, ops[k].name, part_slot, ops[k].path)) {
				free(ops);
				return -1;
			}
		} else if (ops[k].kind == SPD_OP_ERASE_METADATA) {
			fprintf(stderr, "write-parts: erasing metadata\n");
			if (spd_erase_part(io, "metadata")) {
				free(ops);
				return -1;
			}
		} else if (ops[k].kind == SPD_OP_SET_SLOT) {
			int want = ops[k].slot == 'a' ? 1 : 2;
			if (spd_active_slot(io) == want) {
				/* M1: misc already says this slot; a rewrite would only
				 * reset its tries and the other slot's state. */
				fprintf(stderr, "write-parts: slot %c is already active; not touching the slot block\n",
					ops[k].slot);
				continue;
			}
			if (set_active_slot(io, yes, ops[k].slot, 0, -1)) {
				free(ops);
				return -1;
			}
		}
	}
	free(ops);
	return 0;
}

/* Default stub for exec_addr ADDR: custom_exec_no_verify_<hex>.bin (lowercase,
 * no 0x, same name spd_dump builds with "%x"). Look package-relative first
 * (next to the spdhost binary), then the current directory. Returns a static
 * buffer or NULL. */
static const char *find_exec_file(const char *self_path, uint32_t addr)
{
	static char out[1024];
	char name[64], dir[512];
	const char *slash, *chip = exec_chip(addr);
	/* L6: only the folder of the chip the address belongs to -- fdl/<chip>/,
	 * package-relative, then from the working directory. A stray
	 * custom_exec_no_verify_*.bin in the working directory or under another
	 * chip is not looked at; an address this tree ships no stub for has no
	 * default at all (name the FILE). */
	const char *rel[] = { "%s/fdl/%s/%s", "%s/../fdl/%s/%s", NULL };
	int k;

	if (!chip)
		return NULL;
	snprintf(name, sizeof(name), "custom_exec_no_verify_%x.bin", (unsigned)addr);
	slash = strrchr(self_path, '/');
	if (slash) {
		size_t n = (size_t)(slash - self_path);
		if (n >= sizeof(dir))
			n = sizeof(dir) - 1;
		memcpy(dir, self_path, n);
		dir[n] = 0;
		for (k = 0; rel[k]; k++) {
			snprintf(out, sizeof(out), rel[k], dir, chip, name);
			if (access(out, R_OK) == 0)
				return out;
		}
	}
	snprintf(out, sizeof(out), "fdl/%s/%s", chip, name);
	if (access(out, R_OK) == 0)
		return out;
	return NULL;
}

/* What this build can do, for a caller (menu.sh, the app) that must not
 * guess from usage text. Only features that exist in this build; sorted;
 * one name per line. A name is never reused for something else. */
static const char *const spd_caps[] = {
	"confirm-plan",  /* spdhost plan <argv> + --confirm-plan SHA (README) */
	"confirm-token", /* --confirm-token SHA256 on misc writes / set-active */
	"dry-run",       /* --dry-run: no USB, DRY packet lines on stdout */
	"events",        /* --events FD|PATH: JSON-lines event channel (README) */
	"frp-part",      /* frp-reset refuses frp+persist unless SPDHOST_FRP_PART */
	"image-tools",   /* gen-spl-unlock[-legacy], gen-fdl1-dl, chsize */
	"images-list",   /* images list DIR [--json] [--verify] (P0-7, README) */
	"loaders-check", /* loaders check|list|verify + fdl/index (P0-6, README) */
	"misc-bytes",    /* status file: misc-bytes=N after misc-backup[-expect] */
	"ops-dump",      /* ops dump DIR --preset P: preflight + meta/SHA256SUMS (P0-7) */
	"ops-misc",      /* ops misc-reboot recovery|fastboot DIR / ops set-active a|b DIR (P0-8) */
	"pack-slot",     /* pack-slot a|b IN OUT */
	"parts-header",  /* parts FILE starts "# spdhost-parts shift S verified V" */
	"status-file",   /* SPDHOST_STATUS_FILE key=value result lines */
	"unpac",         /* unpac {list|extract|check} FILE.pac */
	"usb-fd",        /* --usb-fd N / TERMUX_USB_FD: wrap an open usbfs fd */
	"usb-fd-sock",   /* --usb-fd-sock PATH: fd via SCM_RIGHTS; REACQ stub (README) */
};

static int is_sha1_hex(const char *s)
{
	size_t k;
	for (k = 0; s[k]; k++)
		if (!((s[k] >= '0' && s[k] <= '9') || (s[k] >= 'a' && s[k] <= 'f')))
			return 0;
	return k == 40;
}

static const char *build_sha(void)
{
	return is_sha1_hex(SPDHOST_BUILD_SHA) ? SPDHOST_BUILD_SHA : "unknown";
}

static const char *build_dirty(void)
{
	const char *d = SPDHOST_BUILD_DIRTY;
	return (!strcmp(d, "0") || !strcmp(d, "1")) && is_sha1_hex(SPDHOST_BUILD_SHA) ? d : "unknown";
}

/* `spdhost caps`: stdout only, no USB, no device, no files. Format 1:
 *   caps_format=1
 *   build_sha=<40 lowercase hex | unknown>
 *   protocol=<n>
 *   build_dirty=<0 | 1 | unknown>     (additive key, P0-3)
 *   cap=<name>        (zero or more, sorted)
 *   end
 * Readers check caps_format=1 on the first line, ignore keys they do not
 * know, and treat output without the final `end` as no caps. */
static int print_caps(void)
{
	size_t k;
	printf("caps_format=%d\n", SPDHOST_CAPS_FORMAT);
	printf("build_sha=%s\n", build_sha());
	printf("protocol=%d\n", SPDHOST_PROTOCOL);
	printf("build_dirty=%s\n", build_dirty()); /* P0-3, additive: after the P0-2 lines */
	for (k = 0; k < sizeof(spd_caps) / sizeof(spd_caps[0]); k++)
		printf("cap=%s\n", spd_caps[k]);
	printf("end\n");
	return fflush(stdout) == 0 && !ferror(stdout) ? 0 : 1;
}

/* P0-3 per-command events. The command loop has many exits, so a command's
 * result is settled when the next one starts (or the run ends): "ok" unless
 * it bumped nfailed (--keep-going) or the run ended non-zero inside it. */
static const char *ev_cmd;
static int ev_cmd_nfailed;
static int ev_stage_seen = -1;

static void ev_stage(const struct spd *io)
{
	static const char *const names[] = { "brom", "fdl1", "fdl2" };
	int st = io->fdl_stage < 0 ? 0 : io->fdl_stage > 2 ? 2 : io->fdl_stage;
	if (spd_ev_fd < 0 || st == ev_stage_seen)
		return;
	ev_stage_seen = st;
	spd_event("stage", "\"stage\":\"%s\"", names[st]);
}

static void ev_cmd_close(int ok)
{
	char q[96];
	if (spd_ev_fd < 0 || !ev_cmd)
		return;
	spd_event("cmd", "\"name\":%s,\"state\":\"%s\"", spd_ev_q(ev_cmd, q, sizeof(q)),
		ok ? "ok" : "failed");
	ev_cmd = NULL;
}

static void ev_cmd_next(const struct spd *io, const char *cmd, int nfailed)
{
	char q[96];
	if (spd_ev_fd < 0)
		return;
	ev_stage(io); /* a stage the previous command reached comes before its result */
	ev_cmd_close(nfailed == ev_cmd_nfailed);
	ev_cmd = cmd;
	ev_cmd_nfailed = nfailed;
	spd_event("cmd", "\"name\":%s,\"state\":\"start\"", spd_ev_q(cmd, q, sizeof(q)));
}

/* ---- P0-4 confirm-plan (README "Confirm-plan") ----
 *
 * `spdhost [opts] plan <commands>` walks the same argv the run will get,
 * offline, and prints a canonical plan: the core version, a nonce and its
 * issue/expiry times, the options that change what a run does, the target
 * (chip + the exact loader files), the sha256 of the partition table the last
 * real `parts` saved, the argv, every image the run may write (full sha256),
 * and one `step` per gate the run will reach (op, partition, slot,
 * offset/size, bound bytes, gate class), then `plan-sha256=`. The plan is
 * stored under the state dir until it is used or expires.
 *
 * `spdhost [opts] --confirm-plan SHA <the same commands>` rebuilds that plan
 * before USB is opened, staging (or holding open) every image as it hashes
 * it, refuses any difference, checks the times, and consumes the nonce
 * (O_CREAT|O_EXCL) before anything is sent. Each gate then takes its own
 * step once; anything not in the plan is refused. The live table is checked
 * against the plan's at the first gate. Device-dependent refusals stay as
 * they are. Without --confirm-plan nothing here runs. */
enum { PLAN_YES = 1, PLAN_DANGEROUS = 2 };
#define PLAN_TTL_DEFAULT 600

struct pstep {
	int argi;
	int cls;
	char verb[96];
	char data[65];
	int used;
};
static struct pstep psteps[256];
static int npsteps;
static struct spd *plan_io;
static const char *plan_self_path = "";
static char plan_table_want[65];
static int plan_table_checked;

struct popts {
	int step, step_set, spd_dump_slot, keep_going;
	const char *part_xml_dir;
	const char *self_path;
};

struct pctx {
	FILE *f;            /* body: images and steps */
	int exec;           /* execute side: stage/hold images, rewrite argv */
	const char *nonce;
	char **argv;
	int first, first_gate, parts_at, cls_max;
	char target[1024];
	int nloader;
	uint32_t first_fdl;
	int have_exec;
	uint32_t exec_addr;
	char exec_sha[65];
};

static void plan_refuse(const char *fmt, ...) __attribute__((format(printf, 1, 2), noreturn));
static void plan_refuse(const char *fmt, ...)
{
	va_list ap;
	fprintf(stderr, "plan: ");
	va_start(ap, fmt);
	vfprintf(stderr, fmt, ap);
	va_end(ap);
	fprintf(stderr, "; nothing sent\n");
	exit(1);
}

/* P0-4b: table-last as plan_build read it (NULL: none saved), and which side
 * is walking it (the message differs). */
static char *plan_tbl;
static int plan_tbl_exec;

/* 1 when table-last has a row named exactly NAME. */
static int plan_tbl_has(const char *name)
{
	size_t l = strlen(name);
	const char *p = plan_tbl;
	while (p && *p) {
		if (*p != '#' && !strncmp(p, name, l) && p[l] == ' ')
			return 1;
		p = strchr(p, '\n');
		if (p)
			p++;
	}
	return 0;
}

/* The slot a plan step binds. _a/_b name it. An unsuffixed name binds
 * slot=active only when the saved table has no A/B twins for it: when both
 * NAME_a and NAME_b are rows, which one "NAME" writes depends on the slot
 * that is active when the run starts, which the plan cannot bind. So a plan
 * (and the run that rebuilds it, before USB) refuses it and asks for the
 * suffix. argv is never rewritten to a twin. */
static const char *slot_of(const char *name)
{
	size_t l = strlen(name);
	char ta[80], tb[80];
	if (l > 2 && !strcmp(name + l - 2, "_a"))
		return "a";
	if (l > 2 && !strcmp(name + l - 2, "_b"))
		return "b";
	snprintf(ta, sizeof(ta), "%s_a", name);
	snprintf(tb, sizeof(tb), "%s_b", name);
	if (l < 70 && plan_tbl_has(ta) && plan_tbl_has(tb)) {
		if (plan_tbl_exec)
			fprintf(stderr, "confirm-plan: refusing '%s': this A/B table has both %s and %s, and"
				" an unsuffixed name follows the live active slot; make a new plan with %s or %s;"
				" nothing sent\n", name, ta, tb, ta, tb);
		else
			fprintf(stderr, "plan: '%s' is an A/B pair on the saved table (%s and %s): use %s or"
				" %s on this A/B table; nothing stored\n", name, ta, tb, ta, tb);
		exit(1);
	}
	return "active";
}

static void add_step(struct pctx *P, int argi, int cls, const char *op, const char *part,
	const char *slot, const char *off, const char *size, const char *data, const char *verb)
{
	struct pstep *s;
	if (npsteps >= (int)(sizeof(psteps) / sizeof(psteps[0])))
		plan_refuse("more than %d gated steps in one run", (int)(sizeof(psteps) / sizeof(psteps[0])));
	s = &psteps[npsteps++];
	memset(s, 0, sizeof(*s));
	s->argi = argi;
	s->cls = cls;
	snprintf(s->verb, sizeof(s->verb), "%s", verb);
	snprintf(s->data, sizeof(s->data), "%s", data ? data : "-");
	if (P->first_gate < 0)
		P->first_gate = argi;
	if (cls > P->cls_max)
		P->cls_max = cls;
	fprintf(P->f, "step %d argi=%d class=%s op=", npsteps, argi - P->first, cls == PLAN_DANGEROUS ? "dangerous" : "yes");
	spd_plan_q(P->f, op);
	fputs(" part=", P->f);
	spd_plan_q(P->f, part);
	fprintf(P->f, " slot=%s offset=", slot);
	spd_plan_q(P->f, off);
	fputs(" size=", P->f);
	spd_plan_q(P->f, size);
	fprintf(P->f, " data-sha256=%s verb=", s->data);
	spd_plan_q(P->f, verb);
	fputc('\n', P->f);
}

/* One image argument (argv[K]): its full sha256 now; on the execute side it
 * is staged or held open, and argv[K] then names what the write will read. */
static void bind_file(struct pctx *P, int k, char sha[65], uint64_t *size)
{
	const char *path = P->argv[k];
	if (!P->exec) {
		if (spd_file_sha(path, sha, size))
			plan_refuse("cannot read %s: %s", path, strerror(errno));
	} else {
		char staged[1400], tag[32];
		snprintf(tag, sizeof(tag), "a%d", k);
		if (spd_plan_take_image(path, P->nonce, tag, -1, staged, sizeof(staged), sha, size))
			plan_refuse("cannot take %s for this run", path);
		P->argv[k] = strdup(staged);
		if (!P->argv[k])
			plan_refuse("out of memory");
	}
	fprintf(P->f, "image arg=%d path=", k - P->first);
	spd_plan_q(P->f, path);
	fprintf(P->f, " size=%llu sha256=%s\n", (unsigned long long)*size, sha);
}

static int cmp_str(const void *a, const void *b)
{
	return strcmp(*(char *const *)a, *(char *const *)b);
}

/* write-parts / write-files DIR: every file that run could pick, sorted. */
static void bind_dir(struct pctx *P, int k)
{
	const char *dir = P->argv[k];
	DIR *dp = opendir(dir);
	struct dirent *de;
	char **names = NULL, newdir[1400] = "";
	int n = 0, cap = 0, j, mode = 0;
	uint64_t total = 0;
	if (!dp)
		plan_refuse("cannot open %s: %s", dir, strerror(errno));
	while ((de = readdir(dp)) != NULL) {
		char path[1400];
		struct stat st;
		snprintf(path, sizeof(path), "%s/%s", dir, de->d_name);
		if (!spd_write_candidate(de->d_name) || stat(path, &st) || !S_ISREG(st.st_mode))
			continue;
		if (n >= cap) {
			char **g;
			cap = cap ? cap * 2 : 32;
			g = realloc(names, (size_t)cap * sizeof(*names));
			if (!g)
				plan_refuse("out of memory");
			names = g;
		}
		names[n++] = strdup(de->d_name);
		total += (uint64_t)st.st_size;
	}
	closedir(dp);
	if (n)
		qsort(names, (size_t)n, sizeof(*names), cmp_str);
	fprintf(P->f, "dir arg=%d path=", k - P->first);
	spd_plan_q(P->f, dir);
	fprintf(P->f, " images=%d\n", n);
	if (P->exec && n) {
		/* One choice for the whole folder: the run reads it as a folder. */
		mode = spd_plan_choose(P->nonce, total);
		if (mode < 0)
			plan_refuse("cannot make a private staging dir");
	}
	for (j = 0; j < n; j++) {
		char path[1400], sha[65], staged[1400], tag[32];
		uint64_t size = 0;
		snprintf(path, sizeof(path), "%s/%s", dir, names[j]);
		if (!P->exec) {
			if (spd_file_sha(path, sha, &size))
				plan_refuse("cannot read %s: %s", path, strerror(errno));
		} else {
			char *slash;
			snprintf(tag, sizeof(tag), "a%d", k);
			if (spd_plan_take_image(path, P->nonce, tag, mode, staged, sizeof(staged), sha, &size))
				plan_refuse("cannot take %s for this run", path);
			if (!mode && (slash = strrchr(staged, '/'))) {
				*slash = 0;
				snprintf(newdir, sizeof(newdir), "%s", staged);
			}
		}
		fprintf(P->f, "image arg=%d file=", k - P->first);
		spd_plan_q(P->f, names[j]);
		fprintf(P->f, " size=%llu sha256=%s\n", (unsigned long long)size, sha);
		free(names[j]);
	}
	free(names);
	if (P->exec && newdir[0]) {
		P->argv[k] = strdup(newdir);
		if (!P->argv[k])
			plan_refuse("out of memory");
	}
}

static void plan_loader(struct pctx *P, const char *path, uint32_t addr)
{
	char sha[65], one[128];
	uint64_t size;
	if (spd_file_sha(path, sha, &size))
		plan_refuse("cannot read loader %s: %s", path, strerror(errno));
	if (!P->nloader)
		P->first_fdl = addr;
	P->nloader++;
	snprintf(one, sizeof(one), " loader%d=0x%08x:%s", P->nloader, (unsigned)addr, sha);
	if (strlen(P->target) + strlen(one) < sizeof(P->target))
		strcat(P->target, one);
}

static void plan_exec(struct pctx *P, uint32_t ea, const char *file)
{
	uint64_t size;
	P->have_exec = 0;
	if (!ea || !file)
		return;
	if (spd_file_sha(file, P->exec_sha, &size))
		plan_refuse("cannot read exec stub %s", file);
	P->have_exec = 1;
	P->exec_addr = ea;
}

static uint32_t loadfdl_addr(const char *name)
{
	const char *p, *last = NULL;
	unsigned long a;
	for (p = name; (p = strstr(p, "0X")) != NULL; p += 2)
		last = p;
	if (!last)
		for (p = name; (p = strstr(p, "0x")) != NULL; p += 2)
			last = p;
	if (!last)
		plan_refuse("loadfdl: \"0x\" not found in name of %s", name);
	errno = 0;
	a = strtoul(last, NULL, 16);
	if (errno == ERANGE || a > 0xffffffffUL)
		plan_refuse("loadfdl: address in %s does not fit in 32 bits", last);
	return (uint32_t)a;
}

static int next_arg(int argc, char **argv, int i)
{
	return i + 1 < argc && !is_command(argv[i + 1]);
}

/* The walk. Arity follows the command loop in spdhost_main exactly; a step
 * the walk misplaces is not taken at its gate, and the run refuses. */
static void plan_walk(struct pctx *P, int argc, char **argv, int first)
{
	int i, stop = 0;
	for (i = first; i < argc && !stop; ) {
		const char *cmd = argv[i], *al = cmd_alias(cmd);
		int a = i;
		char sha[65];
		uint64_t size = 0;
		char num[32];
		if (al)
			cmd = al;
		if (!strcmp(cmd, "ping")) {
			i += i + 1 < argc && !strcmp(argv[i + 1], "--fdl") ? 2 : 1;
		} else if (!strcmp(cmd, "exec_addr") || !strcmp(cmd, "exec_addr2")) {
			uint64_t ea;
			const char *file = NULL;
			need(argc, i, 1, cmd);
			ea = parse_size(argv[i + 1]);
			if (ea > 0xffffffffull)
				plan_refuse("exec_addr does not fit in 32 bits");
			if (i + 2 < argc && !is_command(argv[i + 2])) {
				file = argv[i + 2];
				i++;
			}
			i += 2;
			if (!P->nloader) {
				if (ea && !file)
					file = find_exec_file(plan_self_path, (uint32_t)ea);
				if (ea && !file)
					plan_refuse("exec_addr 0x%x: no stub file", (unsigned)ea);
				plan_exec(P, (uint32_t)ea, file);
			}
		} else if (!strcmp(cmd, "fdl")) {
			uint64_t addr;
			need(argc, i, 2, "fdl");
			addr = parse_size(argv[i + 2]);
			if (addr > 0xffffffffull)
				plan_refuse("fdl address does not fit in 32 bits");
			plan_loader(P, argv[i + 1], (uint32_t)addr);
			i += 3;
		} else if (!strcmp(cmd, "loadfdl")) {
			need(argc, i, 1, "loadfdl");
			plan_loader(P, argv[i + 1], loadfdl_addr(argv[i + 1]));
			i += 2;
		} else if (!strcmp(cmd, "loadexec") || !strcmp(cmd, "loadexec2")) {
			const char *base;
			char straddr[9] = { 0 };
			uint32_t ea = 0;
			need(argc, i, 1, cmd);
			base = strrchr(argv[i + 1], '/');
			base = base ? base + 1 : argv[i + 1];
			if (sscanf(base, "custom_exec_no_verify_%8[0-9a-fA-F]", straddr) == 1)
				ea = (uint32_t)strtoul(straddr, NULL, 16);
			if (!P->nloader)
				plan_exec(P, access(argv[i + 1], R_OK) == 0 ? ea : 0, argv[i + 1]);
			i += 2;
		} else if (!strcmp(cmd, "parts") || !strcmp(cmd, "partition-list") ||
			!strcmp(cmd, "partition_list") || !strcmp(cmd, "path") ||
			!strcmp(cmd, "keep_charge") || !strcmp(cmd, "keep-charge")) {
			if (!strcmp(cmd, "parts") && P->parts_at < 0)
				P->parts_at = a;
			i += next_arg(argc, argv, i) ? 2 : 1;
		} else if (!strcmp(cmd, "read-part")) {
			need(argc, i, 4, "read-part");
			if (!strncmp(argv[i + 1], "userdata", 8))
				add_step(P, a, PLAN_YES, "read-part", argv[i + 1], slot_of(argv[i + 1]),
					argv[i + 2], argv[i + 3], NULL, "read");
			i += 5;
		} else if (!strcmp(cmd, "check-part") || !strcmp(cmd, "part-size") ||
			!strcmp(cmd, "size_part") || !strcmp(cmd, "part_size") ||
			!strcmp(cmd, "misc-backup")) {
			need(argc, i, 1, cmd);
			i += 2;
		} else if (!strcmp(cmd, "print") || !strcmp(cmd, "p") || !strcmp(cmd, "chip-uid")) {
			i++;
		} else if (!strcmp(cmd, "read-parts") || !strcmp(cmd, "read_parts")) {
			need(argc, i, 1, cmd);
			i += i + 2 < argc && !is_command(argv[i + 2]) ? 3 : 2;
		} else if (!strcmp(cmd, "dump")) {
			need(argc, i, 2, "dump");
			if (!strncmp(argv[i + 1], "userdata", 8))
				add_step(P, a, PLAN_YES, "dump", argv[i + 1], slot_of(argv[i + 1]), "0", "full",
					NULL, "read");
			i += 3;
		} else if (!strcmp(cmd, "misc-backup-expect")) {
			need(argc, i, 2, cmd);
			i += 3;
		} else if (!strcmp(cmd, "write-part") || !strcmp(cmd, "write-part-plain")) {
			const char *name;
			need(argc, i, 2, cmd);
			name = argv[i + 1];
			bind_file(P, i + 2, sha, &size);
			snprintf(num, sizeof(num), "%llu", (unsigned long long)size);
			add_step(P, a, PLAN_YES, cmd, name, slot_of(name), "0", num,
				strcmp(name, "misc") ? NULL : sha, "write");
			i += 3;
		} else if (!strcmp(cmd, "wof") || !strcmp(cmd, "wov")) {
			need(argc, i, 3, cmd);
			if (!strcmp(argv[i + 1], "misc"))
				plan_refuse("%s misc is not plannable (the bytes come from the device); use"
					" write-part misc FILE", cmd);
			if (!strcmp(cmd, "wof")) {
				bind_file(P, i + 3, sha, &size);
				snprintf(num, sizeof(num), "%llu", (unsigned long long)size);
			} else {
				snprintf(num, sizeof(num), "4");
				fprintf(P->f, "value arg=%d ", i + 3 - P->first);
				spd_plan_q(P->f, argv[i + 3]);
				fputc('\n', P->f);
			}
			add_step(P, a, PLAN_YES, cmd, argv[i + 1], slot_of(argv[i + 1]), argv[i + 2], num,
				NULL, "write");
			i += 4;
		} else if (!strcmp(cmd, "firstmode")) {
			need(argc, i, 1, "firstmode");
			add_step(P, a, PLAN_YES, "firstmode", "miscdata", "active", "0x2420", "4", NULL, "write");
			fprintf(P->f, "value arg=%d ", i + 1 - P->first);
			spd_plan_q(P->f, argv[i + 1]);
			fputc('\n', P->f);
			i += 2;
		} else if (!strcmp(cmd, "w-force") || !strcmp(cmd, "w_force")) {
			need(argc, i, 2, "w-force");
			bind_file(P, i + 2, sha, &size);
			snprintf(num, sizeof(num), "%llu", (unsigned long long)size);
			add_step(P, a, PLAN_YES, "w-force", argv[i + 1], slot_of(argv[i + 1]), "0", num,
				NULL, "w-force");
			i += 3;
		} else if (!strcmp(cmd, "write-parts") || !strcmp(cmd, "write-parts-a") ||
			!strcmp(cmd, "write-parts-b") || !strcmp(cmd, "write-files")) {
			int flash = !strcmp(cmd, "write-files");
			need(argc, i, 1, cmd);
			bind_dir(P, i + 1);
			add_step(P, a, PLAN_YES, cmd, "images", !strcmp(cmd, "write-parts-a") ? "a" :
				!strcmp(cmd, "write-parts-b") ? "b" : flash ? "each" : "from-images",
				"-", "-", NULL,
				flash ? "write each named image from" : "write all partitions from");
			i += 2;
		} else if (!strcmp(cmd, "repartition")) {
			need(argc, i, 1, "repartition");
			bind_file(P, i + 1, sha, &size);
			snprintf(num, sizeof(num), "%llu", (unsigned long long)size);
			add_step(P, a, PLAN_DANGEROUS, "repartition", "table", "-", "-", num, NULL, "repartition from");
			i += 2;
		} else if (!strcmp(cmd, "set-active")) {
			int bcb_kind = -1;
			char desc[128], h[65], which;
			need(argc, i, 1, "set-active");
			if ((argv[i + 1][0] != 'a' && argv[i + 1][0] != 'b') || argv[i + 1][1])
				plan_refuse("set-active: want a or b");
			which = argv[i + 1][0];
			if (i + 2 < argc && !strcmp(argv[i + 2], "--bcb")) {
				if (i + 3 >= argc || (strcmp(argv[i + 3], "recovery") && strcmp(argv[i + 3], "fastboot")))
					plan_refuse("set-active: --bcb wants recovery or fastboot");
				bcb_kind = !strcmp(argv[i + 3], "fastboot");
			}
			set_active_desc(which, bcb_kind, desc, sizeof(desc));
			sha256_hex((const uint8_t *)desc, strlen(desc), h);
			add_step(P, a, PLAN_YES, bcb_kind < 0 ? "set-active" : bcb_kind ? "set-active+bcb-fastboot+reset" :
				"set-active+bcb-recovery+reset", "misc", which == 'a' ? "a" : "b", "0x800", "32", h,
				"set-active");
			if (bcb_kind >= 0) {
				i += 4;
				stop = 1;
			} else {
				i += 2;
			}
		} else if (!strcmp(cmd, "erase-part")) {
			need(argc, i, 1, "erase-part");
			add_step(P, a, PLAN_YES, "erase-part", argv[i + 1], slot_of(argv[i + 1]), "-", "-",
				NULL, "erase");
			i += 2;
		} else if (!strcmp(cmd, "read_flash")) {
			need(argc, i, 4, cmd);
			i += 5;
		} else if (!strcmp(cmd, "read_mem")) {
			need(argc, i, 3, cmd);
			i += 4;
		} else if (!strcmp(cmd, "erase_flash")) {
			need(argc, i, 2, cmd);
			add_step(P, a, PLAN_YES, "erase_flash", "-", "-", argv[i + 1], argv[i + 2], NULL,
				"erase flash at");
			i += 3;
		} else if (!strcmp(cmd, "verity")) {
			int extra = 0;
			need(argc, i, 1, "verity");
			if (strcmp(argv[i + 1], "0") && strcmp(argv[i + 1], "1"))
				plan_refuse("verity: want 0 (disable) or 1 (enable)");
			if (i + 2 < argc && !is_command(argv[i + 2]))
				extra = 1;
			add_step(P, a, PLAN_DANGEROUS, argv[i + 1][0] == '0' ? "verity-disable" : "verity-enable",
				"vbmeta*", "active", "0x7b", "1", NULL,
				argv[i + 1][0] == '0' ? "disable verity (vbmeta byte 0x7b)" :
				"enable verity (vbmeta byte 0x7b)");
			if (extra) {
				fprintf(P->f, "backup-dir arg=%d ", i + 2 - P->first);
				spd_plan_q(P->f, argv[i + 2]);
				fputc('\n', P->f);
			}
			i += 2 + extra;
		} else if (!strcmp(cmd, "frp-reset")) {
			const char *fp = getenv("SPDHOST_FRP_PART");
			need(argc, i, 1, "frp-reset");
			add_step(P, a, PLAN_DANGEROUS, "frp-reset", fp && fp[0] ? fp : "frp|persist (table)",
				"active", "0", "full", NULL, "reset FRP (backup, then erase)");
			i += 2;
		} else if (!strcmp(cmd, "danger-erase")) {
			need(argc, i, 1, "danger-erase");
			add_step(P, a, PLAN_DANGEROUS, "danger-erase", argv[i + 1], slot_of(argv[i + 1]),
				"-", "-", NULL, "erase");
			i += 2;
		} else if (!strcmp(cmd, "reboot-recovery") || !strcmp(cmd, "reboot-fastboot")) {
			uint8_t bcb[SPD_MISC_BCB_LEN];
			int kind = !strcmp(cmd, "reboot-fastboot");
			build_bcb(bcb, kind);
			sha256_hex(bcb, sizeof(bcb), sha);
			add_step(P, a, PLAN_YES, kind ? "reboot-fastboot+reset" : "reboot-recovery+reset", "misc",
				"active", "0", "2048", sha, kind ? "reboot-fastboot via" : "reboot-recovery via");
			stop = 1;
		} else if (!strcmp(cmd, "ops") && spd_ops_is_misc(argc, argv, i)) {
			/* P0-8: the same step as reboot-* / set-active, at the `ops`
			 * argv index (the gate runs there). The backup folder and an
			 * --expect digest are argv, so the plan binds them too. */
			struct spd_ops_misc_args m;
			char desc[128];
			int nx = spd_ops_misc_args(argc, argv, i, &m);
			if (nx < 0)
				plan_refuse("bad ops %s arguments", argv[i + 1]);
			if (m.set_active) {
				set_active_desc(m.which, m.bcb, desc, sizeof(desc));
				sha256_hex((const uint8_t *)desc, strlen(desc), sha);
				add_step(P, a, PLAN_YES, m.bcb < 0 ? "set-active" : m.bcb ? "set-active+bcb-fastboot+reset" :
					"set-active+bcb-recovery+reset", "misc", m.which == 'a' ? "a" : "b", "0x800", "32", sha,
					"set-active");
			} else {
				uint8_t bcb[SPD_MISC_BCB_LEN];
				build_bcb(bcb, m.bcb);
				sha256_hex(bcb, sizeof(bcb), sha);
				add_step(P, a, PLAN_YES, m.bcb ? "reboot-fastboot+reset" : "reboot-recovery+reset", "misc",
					"active", "0", "2048", sha, m.bcb ? "reboot-fastboot via" : "reboot-recovery via");
			}
			fprintf(P->f, "backup-dir arg=%d ", m.dir_at - P->first);
			spd_plan_q(P->f, m.dir);
			fputc('\n', P->f);
			if (m.expect)
				fprintf(P->f, "expect arg=%d sha256=%s\n", m.expect_at - P->first, m.expect);
			if (m.ending)
				stop = 1;
			i = nx;
		} else if (!strcmp(cmd, "ops")) {
			plan_refuse("unknown or unplannable command: ops %s (ops dump writes nothing to the phone;"
				" run it without a plan)", i + 1 < argc ? argv[i + 1] : "");
		} else if (!strcmp(cmd, "reset") || !strcmp(cmd, "power-off") || !strcmp(cmd, "poweroff")) {
			stop = 1;
		} else {
			plan_refuse("unknown or unplannable command: %s", cmd);
		}
	}
}

/* The whole plan text up to and including "end\n" (malloc'd). */
static char *plan_build(int exec, int argc, char **argv, int first, const struct popts *o,
	const char *nonce, long issued, long expires)
{
	struct pctx P;
	char *body = NULL, *text = NULL, tsha[65];
	size_t blen = 0, tlen = 0;
	FILE *f;
	int k;
	const char *chip = NULL, *fp, *env_kc;
	char **orig;

	memset(&P, 0, sizeof(P));
	P.exec = exec;
	P.nonce = nonce;
	P.argv = argv;
	P.first = first;
	P.first_gate = P.parts_at = -1;
	npsteps = 0;
	/* The argv as given, before the execute side points images at staging. */
	orig = calloc((size_t)argc + 1, sizeof(*orig));
	if (!orig)
		plan_refuse("out of memory");
	for (k = 0; k < argc; k++)
		orig[k] = argv[k];
	P.f = open_memstream(&body, &blen);
	if (!P.f)
		plan_refuse("out of memory");
	free(plan_tbl);
	plan_tbl = spd_state_table_load();
	plan_tbl_exec = exec;
	plan_walk(&P, argc, argv, first);
	fclose(P.f);
	if (!npsteps)
		plan_refuse("these commands reach no confirm gate; run them without a plan");
	if (P.parts_at < 0 || P.parts_at > P.first_gate)
		plan_refuse("`parts` must come before the first gated step (argv %d): the run checks the"
			" live table against the plan's there", P.first_gate - first);
	if (spd_state_table_sha(tsha))
		plan_refuse("no saved partition table in the state dir; run a session with `parts` on"
			" this phone first (it saves %s/table-last)", spd_state_dir() ? spd_state_dir() : "<state>");
	if (P.have_exec)
		chip = exec_chip(P.exec_addr);
	if (!chip && P.nloader)
		chip = P.first_fdl == 0x65000800u ? "ums9230" : P.first_fdl == 0x5500u ? "ums512" :
			P.first_fdl == 0x5000u ? "sc9863a" : NULL;

	f = open_memstream(&text, &tlen);
	if (!f)
		plan_refuse("out of memory");
	fprintf(f, "spdhost-plan 1\n");
	fprintf(f, "build_sha=%s\nbuild_dirty=%s\nprotocol=%d\n", build_sha(), build_dirty(), SPDHOST_PROTOCOL);
	fprintf(f, "nonce=%s\nissued-at=%ld\nexpires-at=%ld\n", nonce, issued, expires);
	if (o->step_set)
		fprintf(f, "opt step=0x%x\n", (unsigned)o->step);
	else
		fprintf(f, "opt step=default\n");
	fprintf(f, "opt spd-dump-slot=%d\nopt keep-going=%d\nopt part-xml=", o->spd_dump_slot, o->keep_going);
	spd_plan_q(f, o->part_xml_dir);
	fputs("\nenv SPDHOST_FRP_PART=", f);
	fp = getenv("SPDHOST_FRP_PART");
	spd_plan_q(f, fp);
	fputs("\nenv SPDHOST_NO_KEEP_CHARGE=", f);
	env_kc = getenv("SPDHOST_NO_KEEP_CHARGE");
	spd_plan_q(f, env_kc);
	fprintf(f, "\ntarget chip=%s", chip ? chip : "unknown");
	if (P.have_exec)
		fprintf(f, " exec=0x%08x:%s", (unsigned)P.exec_addr, P.exec_sha);
	else
		fprintf(f, " exec=none");
	fprintf(f, "%s\n", P.nloader ? P.target : " loaders=none");
	fprintf(f, "table-sha256=%s\n", tsha);
	fprintf(f, "argc=%d\n", argc - first);
	for (k = first; k < argc; k++) {
		fprintf(f, "arg %d ", k - first);
		spd_plan_q(f, orig[k]);
		fputc('\n', f);
	}
	fputs(body, f);
	fprintf(f, "gate=%s\nend\n", P.cls_max == PLAN_DANGEROUS ? "dangerous" : "yes");
	fclose(f);
	free(body);
	free(orig);
	snprintf(plan_table_want, sizeof(plan_table_want), "%s", tsha);
	return text;
}

static int plan_ttl(void)
{
	const char *e = getenv("SPDHOST_PLAN_TTL");
	long v;
	char *end = NULL;
	if (!e || !e[0])
		return PLAN_TTL_DEFAULT;
	v = strtol(e, &end, 10);
	/* Shorter only: the default is also the ceiling. */
	if (*end || v < 1 || v > PLAN_TTL_DEFAULT) {
		fprintf(stderr, "plan: SPDHOST_PLAN_TTL=%s ignored (1..%d seconds)\n", e, PLAN_TTL_DEFAULT);
		return PLAN_TTL_DEFAULT;
	}
	return (int)v;
}

static int random_hex(char *out, size_t bytes)
{
	uint8_t b[32];
	size_t k, got = 0;
	int fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC);
	if (fd < 0 || bytes > sizeof(b))
		return -1;
	while (got < bytes) {
		ssize_t r = read(fd, b + got, bytes - got);
		if (r < 0 && errno == EINTR)
			continue;
		if (r <= 0) {
			close(fd);
			return -1;
		}
		got += (size_t)r;
	}
	close(fd);
	for (k = 0; k < bytes; k++)
		snprintf(out + 2 * k, 3, "%02x", b[k]);
	return 0;
}

/* `spdhost [opts] plan <commands>`: offline; prints the plan, stores it. */
static int plan_command(int argc, char **argv, int first, const struct popts *o)
{
	char nonce[33], sha[65], *text, *full;
	long issued, expires;
	const char *now_env = getenv("SPDHOST_PLAN_NOW");
	if (first >= argc) {
		fprintf(stderr, "plan <commands>: the same commands the run will get\n");
		return 2;
	}
	if (!spd_state_dir())
		return 1;
	spd_plan_prune(time(NULL));
	if (random_hex(nonce, 16)) {
		fprintf(stderr, "plan: no randomness (/dev/urandom)\n");
		return 1;
	}
	/* SPDHOST_PLAN_NOW (tests): the issue time. It cannot make a plan
	 * outlive the TTL: a later time is refused as future-dated. */
	issued = now_env && now_env[0] ? strtol(now_env, NULL, 10) : (long)time(NULL);
	expires = issued + plan_ttl();
	text = plan_build(0, argc, argv, first, o, nonce, issued, expires);
	sha256_hex((const uint8_t *)text, strlen(text), sha);
	full = malloc(strlen(text) + 80);
	if (!full)
		return 1;
	sprintf(full, "%splan-sha256=%s\n", text, sha);
	if (spd_plan_store(sha, full)) {
		fprintf(stderr, "plan: cannot store the plan under %s/pending\n", spd_state_dir());
		return 1;
	}
	fputs(full, stdout);
	free(text);
	free(full);
	return fflush(stdout) == 0 && !ferror(stdout) ? 0 : 1;
}

static long rec_long(const char *t, const char *key)
{
	size_t kl = strlen(key);
	const char *p = t;
	while (p && *p) {
		if (!strncmp(p, key, kl) && p[kl] == '=')
			return strtol(p + kl + 1, NULL, 10);
		p = strchr(p, '\n');
		if (p)
			p++;
	}
	return -1;
}

static int rec_str(const char *t, const char *key, char *out, size_t cap)
{
	size_t kl = strlen(key), n;
	const char *p = t, *e;
	while (p && *p) {
		if (!strncmp(p, key, kl) && p[kl] == '=') {
			p += kl + 1;
			e = strchr(p, '\n');
			n = e ? (size_t)(e - p) : strlen(p);
			if (n >= cap)
				return -1;
			memcpy(out, p, n);
			out[n] = 0;
			return 0;
		}
		p = strchr(p, '\n');
		if (p)
			p++;
	}
	return -1;
}

/* Print the first line where the stored plan and the rebuilt one differ. */
static void plan_diff(const char *want, const char *got)
{
	int line = 1;
	while (*want || *got) {
		const char *we = strchr(want, '\n'), *ge = strchr(got, '\n');
		size_t wl = we ? (size_t)(we - want) : strlen(want), gl = ge ? (size_t)(ge - got) : strlen(got);
		if (wl != gl || memcmp(want, got, wl)) {
			fprintf(stderr, "confirm-plan: first difference, line %d:\n  planned: %.*s\n  now:     %.*s\n",
				line, (int)(wl > 300 ? 300 : wl), want, (int)(gl > 300 ? 300 : gl), got);
			return;
		}
		want = we ? we + 1 : want + wl;
		got = ge ? ge + 1 : got + gl;
		line++;
	}
}

/* --confirm-plan SHA: everything before USB opens. 0 = this run owns the
 * plan now (nonce consumed); otherwise a refusal was printed. */
static int plan_execute_start(const char *sha, int argc, char **argv, int first, const struct popts *o)
{
	char *rec, *text, got[65], nonce[40];
	long issued, expires, now = (long)time(NULL);
	int rc;
	if (!spd_state_dir())
		return -1;
	spd_plan_prune((time_t)now);
	rec = spd_plan_load(sha);
	if (!rec) {
		fprintf(stderr, "confirm-plan: no pending plan %s under %s/pending (unknown, already used,"
			" or expired); nothing sent\n", sha, spd_state_dir());
		return -1;
	}
	issued = rec_long(rec, "issued-at");
	expires = rec_long(rec, "expires-at");
	if (rec_str(rec, "nonce", nonce, sizeof(nonce)) || strlen(nonce) != 32 || issued < 0 || expires < issued) {
		fprintf(stderr, "confirm-plan: the stored plan %s is malformed; nothing sent\n", sha);
		return -1;
	}
	if (issued > now + 5) {
		fprintf(stderr, "confirm-plan: refusing a future-dated plan (issued-at %ld, now %ld); nothing sent\n",
			issued, now);
		return -1;
	}
	if (now > expires) {
		fprintf(stderr, "confirm-plan: the plan expired at %ld (now %ld); make a new plan; nothing sent\n",
			expires, now);
		return -1;
	}
	text = plan_build(1, argc, argv, first, o, nonce, issued, expires);
	sha256_hex((const uint8_t *)text, strlen(text), got);
	if (strcmp(got, sha)) {
		fprintf(stderr, "confirm-plan: refusing: this run's plan (sha256 %s) is not the confirmed plan %s;"
			" nothing sent\n", got, sha);
		plan_diff(rec, text);
		free(text);
		free(rec);
		return -1;
	}
	free(text);
	free(rec);
	/* Single use, decided here, before USB opens and long before the first
	 * device write: a crash or a cable drop after this point is not
	 * replayable; resuming takes a new plan and a new confirm. */
	rc = spd_plan_consume(nonce, sha, expires);
	if (rc) {
		fprintf(stderr, "confirm-plan: %s; nothing sent\n", rc == 1 ?
			"the plan's nonce was already used (another run took it)" :
			"cannot record the nonce as used");
		return -1;
	}
	plan_mode = 1;
	spd_plan_hooks_on();
	fprintf(stderr, "confirm-plan: plan %s accepted; nonce consumed (single use); %d step%s, %d image%s"
		" staged, %d streamed\n", sha, npsteps, npsteps == 1 ? "" : "s",
		spd_plan_staged_count(), spd_plan_staged_count() == 1 ? "" : "s", spd_plan_stream_count());
	return 0;
}

static void plan_gate(int cls, const char *verb, const char *name, const uint8_t *buf, size_t len)
{
	int k;
	char got[65];
	if (!plan_table_checked) {
		char live[65];
		if (!plan_io || spd_table_sha(plan_io, live)) {
			fprintf(stderr, "confirm-plan: refusing %s '%s': no partition table was read in this"
				" session; nothing sent\n", verb, name);
			exit(1);
		}
		if (strcmp(live, plan_table_want)) {
			fprintf(stderr, "confirm-plan: refusing %s '%s': the live partition table (sha256 %s) is"
				" not the one the plan was made against (%s): another phone, or the table"
				" changed. Nothing sent.\n", verb, name, live, plan_table_want);
			exit(1);
		}
		plan_table_checked = 1;
		fprintf(stderr, "confirm-plan: live partition table matches the plan (sha256 %s)\n", live);
	}
	for (k = 0; k < npsteps; k++)
		if (psteps[k].argi == cur_argi && !psteps[k].used && psteps[k].cls == cls &&
			(cls == PLAN_DANGEROUS || !strcmp(psteps[k].verb, verb)))
			break;
	if (k == npsteps) {
		fprintf(stderr, "confirm-plan: refusing %s '%s': not a step of the confirmed plan (or"
			" already taken); nothing sent for it\n", verb, name);
		exit(1);
	}
	if (strcmp(psteps[k].data, "-")) {
		if (!buf) {
			fprintf(stderr, "confirm-plan: refusing %s '%s': no bytes to check\n", verb, name);
			exit(1);
		}
		sha256_hex(buf, len, got);
		if (strcmp(got, psteps[k].data)) {
			fprintf(stderr, "confirm-plan: refusing %s '%s': the bytes hash to %s, the plan bound %s;"
				" nothing written\n", verb, name, got, psteps[k].data);
			exit(1);
		}
	} else if (buf) {
		fprintf(stderr, "confirm-plan: refusing %s '%s': the plan bound no bytes for it\n", verb, name);
		exit(1);
	}
	psteps[k].used = 1;
	fprintf(stderr, "confirm-plan: step %d authorized: %s '%s'%s\n", k + 1, verb, name,
		cls == PLAN_DANGEROUS ? " (dangerous)" : "");
}

/* Post-write read-back for the small critical images (misc has its own). */
static int plan_readback(struct spd *io, const char *name, int slot, const char *path)
{
	char resolved[40], base[40], got[65], fsha[65];
	const char *want;
	uint64_t psz = 0, flen = 0;
	uint8_t *mem;
	size_t l;
	if (!plan_mode)
		return 0;
	if (spd_lookup_part(io, name, slot, resolved, sizeof(resolved), &psz) != 0)
		snprintf(resolved, sizeof(resolved), "%s", name);
	snprintf(base, sizeof(base), "%s", resolved);
	l = strlen(base);
	if (l > 2 && (!strcmp(base + l - 2, "_a") || !strcmp(base + l - 2, "_b")))
		base[l - 2] = 0;
	if (strcmp(base, "boot") && strncmp(base, "vbmeta", 6) && strcmp(base, "frp") && strcmp(base, "persist"))
		return 0;
	if (spd_file_sha(path, fsha, &flen) || !flen)
		return 0;
	want = spd_plan_src_sha(path);
	if (!want)
		want = fsha;
	if (flen > (64ull << 20)) {
		fprintf(stderr, "confirm-plan: %s is over 64 MiB; no read-back\n", resolved);
		return 0;
	}
	mem = malloc((size_t)flen);
	if (!mem || spd_read_part_mem(io, resolved, 0, flen, mem)) {
		free(mem);
		fprintf(stderr, "confirm-plan: SUSPECT %s: the read-back after the write failed; stopping"
			" before the session ends\n", resolved);
		return -1;
	}
	sha256_hex(mem, (size_t)flen, got);
	free(mem);
	if (strcmp(got, want)) {
		fprintf(stderr, "confirm-plan: SUSPECT %s: read-back sha256 %s is not the image's %s;"
			" stopping before the session ends\n", resolved, got, want);
		return -1;
	}
	fprintf(stderr, "confirm-plan: read-back of %s matches (%llu bytes, sha256 %s)\n", resolved,
		(unsigned long long)flen, got);
	return 0;
}

static int spdhost_main(int argc, char **argv);

int main(int argc, char **argv)
{
	int rc = spdhost_main(argc, argv);
	/* A command still open here ended the run: ok only if the run is. */
	ev_cmd_close(rc == 0);
	spd_ev_end(rc);
	return rc;
}

static int spdhost_main(int argc, char **argv)
{
	static const struct option opts[] = {
		{"usb-fd", required_argument, NULL, 'f'},
		{"usb-fd-sock", required_argument, NULL, 'U'},
		{"vid", required_argument, NULL, 'V'},
		{"pid", required_argument, NULL, 'P'},
		{"timeout", required_argument, NULL, 't'},
		{"step", required_argument, NULL, 's'},
		{"keep-going", no_argument, NULL, 'k'},
		{"verbose", no_argument, NULL, 'v'},
		{"yes", no_argument, NULL, 'y'},
		{"dangerous", no_argument, NULL, 'G'},
		{"confirm-token", required_argument, NULL, 'C'},
		{"part-xml", required_argument, NULL, 'X'},
		{"no-line-state", no_argument, NULL, 'L'},
		{"self-test", no_argument, NULL, 'T'},
		{"dry-run", no_argument, NULL, 'D'},
		{"spd-dump-slot", no_argument, NULL, 'S'},
		{"events", required_argument, NULL, 'E'},
		{"confirm-plan", required_argument, NULL, 'Q'},
		{"help", no_argument, NULL, 'h'},
		{NULL, 0, NULL, 0}
	};
	int fd = -1, verbose = 0, yes = 0, line = 1, selftest = 0, dry = 0, keep_going = 0;
	char failed[1024] = "";
	int step_set = 0;
	int nfailed = 0;
	int interrupted_stop = 0;
	char self_path[512];
	int timeout = 1000, step = 4096;
	unsigned vid = 0x1782, pid = 0x4d00;
	int c, i;
	struct spd *io;
	const char *envfd;
	const char *emit;
	const char *part_xml_dir = NULL;
	const char *events_spec = NULL;
	const char *confirm_plan = NULL;
	const char *usb_sock = NULL;
	int usb_sock_fd = -1;
	struct popts popts;

	/* --part-xml wins, but the env var is how the menu configures it for a
	 * whole run. Both are taken verbatim, so an empty value (--part-xml ""
	 * or SPDHOST_PART_XML_DIR=) means "do not write it" rather than falling
	 * through to the other source. */
	part_xml_dir = getenv("SPDHOST_PART_XML_DIR");
	emit = getenv("SPDHOST_EMIT_SOCK");
	if (emit && emit[0])
		/* short helper process; no signal handling needed. argv[1] is the
		 * legacy termux-usb fd form — see spd_usb_emit_fd(). */
		return spd_usb_emit_fd(emit, argc > 1 ? argv[1] : NULL);

	install_signal_handlers();

	while ((c = getopt_long(argc, argv, "+h", opts, NULL)) != -1) {
		switch (c) {
		case 'f': {
			char *end = NULL;
			long v;
			errno = 0;
			v = strtol(optarg, &end, 10);
			if (end == optarg || *end || errno || v < 3 || v > 0x7fffffff) {
				fprintf(stderr, "bad --usb-fd: %s (need open FD >= 3)\n", optarg);
				return 2;
			}
			fd = (int)v;
			break;
		}
		case 'V':
			vid = (unsigned)strtoul(optarg, NULL, 0);
			break;
		case 'P':
			pid = (unsigned)strtoul(optarg, NULL, 0);
			break;
		case 't': {
			char *end = NULL;
			long v;
			errno = 0;
			v = strtol(optarg, &end, 10);
			if (end == optarg || *end || errno || v <= 0 || v > 600000) {
				fprintf(stderr, "bad --timeout: %s (need 1..600000 ms)\n", optarg);
				return 2;
			}
			timeout = (int)v;
			break;
		}
		case 's': {
			char *end = NULL;
			unsigned long v;
			errno = 0;
			v = strtoul(optarg, &end, 0);
			if (end == optarg || *end || errno || v == 0 || v > 0x7fffffffUL) {
				fprintf(stderr, "bad --step: %s (need a positive size, e.g. 4096 or 0xf800)\n", optarg);
				return 2;
			}
			/* spd_dump blk_size (spd_dump.c:1186-1192): clamp to 0xf800
			 * and round up to a multiple of 0x800. */
			{
				unsigned long r = v > 0xf800UL ? 0xf800UL : ((v + 0x7ffUL) & ~0x7ffUL);
				if (r != v)
					fprintf(stderr, "step: %s -> 0x%lx (clamped to 0xf800, rounded up to 0x800, like spd_dump blk_size)\n",
						optarg, r);
				v = r;
			}
			step = (int)v;
			step_set = 1;
			break;
		}
		case 'k':
			keep_going = 1;
			break;
		case 'v':
			verbose = 1;
			break;
		case 'y':
			yes = 1;
			break;
		case 'G':
			dangerous_ok = 1;
			break;
		case 'C': {
			size_t k;
			for (k = 0; optarg[k]; k++)
				if (!((optarg[k] >= '0' && optarg[k] <= '9') || (optarg[k] >= 'a' && optarg[k] <= 'f')))
					break;
			if (k != 64 || optarg[k]) {
				fprintf(stderr, "bad --confirm-token: need 64 lowercase hex (sha256 of the misc bytes)\n");
				return 2;
			}
			confirm_token = optarg;
			break;
		}
		case 'X':
			/* A folder, not a file: the name carries the timestamp, as
			 * spd_dump's partition_<unixtime>.xml does. An empty value
			 * turns the copy off, which is what the env fallback lets a
			 * caller do. */
			part_xml_dir = optarg;
			break;
		case 'L':
			line = 0;
			break;
		case 'T':
			selftest = 1;
			break;
		case 'D':
			dry = 1;
			break;
		case 'S':
			spd_dump_slot = 1;
			break;
		case 'Q':
			if (strlen(optarg) != 64 || strspn(optarg, "0123456789abcdef") != 64) {
				fprintf(stderr, "bad --confirm-plan: need the 64 lowercase hex plan-sha256 from `spdhost plan`\n");
				return 2;
			}
			confirm_plan = optarg;
			break;
		case 'E':
			if (spd_ev_check_spec(optarg)) {
				fprintf(stderr, "bad --events: %s (need an open FD >= 3, or a PATH)\n", optarg);
				return 2;
			}
			events_spec = optarg;
			break;
		case 'U':
			if (!optarg[0]) {
				fprintf(stderr, "bad --usb-fd-sock: empty path\n");
				return 2;
			}
			usb_sock = optarg;
			break;
		default:
			usage();
			return c == 'h' ? 0 : 2;
		}
	}
	{
		ssize_t n = readlink("/proc/self/exe", self_path, sizeof(self_path) - 1);
		if (n < 0)
			snprintf(self_path, sizeof(self_path), "%s", argv[0]);
		else
			self_path[n] = 0;
	}
	plan_self_path = self_path;
	memset(&popts, 0, sizeof(popts));
	/* P0-5: one descriptor source. --usb-fd-sock is explicit, so it also wins
	 * over TERMUX_USB_FD/SPD_USB_FD (ignored below); --dry-run opens no USB. */
	if (usb_sock && (fd >= 0 || dry)) {
		fprintf(stderr, "spdhost: --usb-fd-sock cannot be combined with %s\n",
			fd >= 0 ? "--usb-fd" : "--dry-run");
		return 2;
	}
	popts.step = step;
	popts.step_set = step_set;
	popts.spd_dump_slot = spd_dump_slot;
	popts.keep_going = keep_going;
	popts.part_xml_dir = part_xml_dir;
	popts.self_path = self_path;
	/* P0-4: --confirm-plan is the only authorization in its run, and a plan
	 * is never made for, or run with, a blanket one. */
	if ((confirm_plan || (optind < argc && strcmp(argv[optind], "plan") == 0)) &&
		(yes || dangerous_ok || confirm_token || (confirm_plan && dry) ||
		 (confirm_plan && optind < argc && strcmp(argv[optind], "plan") == 0))) {
		fprintf(stderr, "spdhost: plan / --confirm-plan cannot be combined with --yes, --dangerous,"
			" --confirm-token, --dry-run, or each other\n");
		return 2;
	}
	if (optind < argc && strcmp(argv[optind], "plan") == 0)
		return plan_command(argc, argv, optind + 1, &popts);
	/* Before the self-test and every device path: caps opens nothing. */
	if (optind < argc && strcmp(argv[optind], "caps") == 0) {
		if (optind + 1 < argc) {
			fprintf(stderr, "caps takes no arguments\n");
			return 2;
		}
		return print_caps();
	}
	/* P0-6: offline like caps -- reads loader files and fdl/index only. */
	if (optind < argc && strcmp(argv[optind], "loaders") == 0)
		return spd_loaders_main(argc - optind, argv + optind, self_path);
	/* P0-7: offline like loaders -- reads one folder, opens no USB. */
	if (optind < argc && strcmp(argv[optind], "images") == 0)
		return spd_images_main(argc - optind, argv + optind);
	if (selftest) {
		/* FIPS 180-4 vectors for the --confirm-token hash. */
		char h[65];
		sha256_hex((const uint8_t *)"abc", 3, h);
		if (strcmp(h, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")) {
			fprintf(stderr, "self-test: sha256(abc) wrong: %s\n", h);
			return 1;
		}
		sha256_hex((const uint8_t *)"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq", 56, h);
		if (strcmp(h, "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1")) {
			fprintf(stderr, "self-test: sha256(448-bit) wrong: %s\n", h);
			return 1;
		}
		{
			/* Bytes spd_dump set_active writes at misc+0x800 (packed bootloader_control). */
			static const uint8_t slot_a[32] = {
				0x5f,0x61,0x00,0x00,0x42,0x43,0x41,0x42,0x01,0x02,0x00,0x00,0x6f,0x00,0x1e,0x00,
				0,0,0,0,0,0,0,0,0,0,0,0,0xe6,0xbf,0xea,0xc5
			};
			static const uint8_t slot_b[32] = {
				0x5f,0x62,0x00,0x00,0x42,0x43,0x41,0x42,0x01,0x02,0x00,0x00,0x1e,0x00,0x6f,0x00,
				0,0,0,0,0,0,0,0,0,0,0,0,0x9e,0xe2,0x10,0x70
			};
			uint8_t abc[32];
			if (spd_fill_slot_abc(abc, 'a') || memcmp(abc, slot_a, 32) ||
				spd_fill_slot_abc(abc, 'b') || memcmp(abc, slot_b, 32)) {
				fprintf(stderr, "self-test: set-active slot block differs from spd_dump\n");
				return 1;
			}
			/* M1: switching a valid block keeps the old slot (priority 15 -> 14,
			 * tries and successful kept); --spd-dump-slot and an invalid block
			 * give spd_dump's bytes. */
			{
				uint8_t bad[32];
				if (spd_slot_abc_switch(abc, slot_a, 'b', 0) != 1 || abc[1] != 'b' ||
					abc[12] != 0x6e || abc[14] != 0x6f ||
					spd_slot_abc_switch(abc, slot_a, 'b', 1) != 0 || memcmp(abc, slot_b, 32)) {
					fprintf(stderr, "self-test: set-active keep-slot block wrong\n");
					return 1;
				}
				memcpy(bad, slot_a, 32);
				bad[31] ^= 1;
				if (spd_slot_abc_switch(abc, bad, 'b', 0) != 0 || memcmp(abc, slot_b, 32)) {
					fprintf(stderr, "self-test: set-active bad-crc block not replaced\n");
					return 1;
				}
			}
		}
		/* Pure computation over synthetic buffers: the header math and the
		 * three patch patterns, and the PAC CRC the extractor reports. */
		if (spd_dhtb_selftest() || spd_pac_selftest())
			return 1;
		return spd_selftest();
	}
	if (optind < argc && strcmp(argv[optind], "pack-slot") == 0) {
		if (optind + 3 >= argc || (argv[optind + 1][0] != 'a' && argv[optind + 1][0] != 'b') ||
			argv[optind + 1][1]) {
			fprintf(stderr, "pack-slot a|b IN OUT\n");
			return 2;
		}
		return spd_pack_slot_file(argv[optind + 1][0], argv[optind + 2], argv[optind + 3]) ? 1 : 0;
	}
	/* Offline image tools. No USB, so they run before a device is required
	 * (same place as pack-slot above). Each is IN OUT and writes only OUT:
	 * the release tools remove and rename over their INPUT, so running
	 * `gen_spl-unlock splloader.bin` destroys the dump it is patching. */
	{
		static const struct {
			const char *name;
			int (*fn)(const char *, const char *);
		} tools[] = {
			{ "gen-spl-unlock", spd_gen_spl_unlock },
			{ "gen-spl-unlock-legacy", spd_gen_spl_unlock_legacy },
			{ "gen-fdl1-dl", spd_gen_fdl1_dl },
			{ "chsize", spd_dhtb_chsize },
		};
		size_t t;
		for (t = 0; t < sizeof(tools) / sizeof(tools[0]); t++) {
			if (optind >= argc || strcmp(argv[optind], tools[t].name) != 0)
				continue;
			if (optind + 2 >= argc) {
				fprintf(stderr, "%s IN OUT\n", tools[t].name);
				return 2;
			}
			return tools[t].fn(argv[optind + 1], argv[optind + 2]) ? 1 : 0;
		}
	}
	if (optind < argc && strcmp(argv[optind], "unpac") == 0) {
		if (optind + 1 >= argc) {
			fprintf(stderr, "unpac [-d dir] {list|extract|check} firmware.pac [names]\n");
			return 2;
		}
		return spd_pac_main(argc - optind, argv + optind) ? 1 : 0;
	}
	if (optind >= argc) {
		usage();
		return 2;
	}

	/* Device sessions and --dry-run only: caps and the offline tools above
	 * never open the event channel. Events themselves open after the USB fd
	 * is resolved (see below), so --events can never be the USB fd. */

	/* P0-4: rebuild + match + consume, all before USB is opened. */
	if (confirm_plan && plan_execute_start(confirm_plan, argc, argv, optind, &popts))
		return 1;

	envfd = getenv("TERMUX_USB_FD");
	/* SPD_USB_FD aliases TERMUX_USB_FD for non-Termux hosts: it is read only
	 * when TERMUX_USB_FD is unset or empty. (The old form did the assignment
	 * inside an if with an empty body, which -Wempty-body flagged.) */
	if (!envfd || !envfd[0])
		envfd = getenv("SPD_USB_FD");
	if (fd < 0 && !usb_sock && envfd && envfd[0]) {
		char *end = NULL;
		long v;
		errno = 0;
		v = strtol(envfd, &end, 10);
		if (end == envfd || *end || errno || v < 3 || v > 0x7fffffff) {
			fprintf(stderr, "bad TERMUX_USB_FD/SPD_USB_FD: %s (need open FD >= 3)\n", envfd);
			return 2;
		}
		fd = (int)v;
	}

	/* Opened once the USB fd is known, so it can never be the USB fd
	 * (its flags and its data belong to usbfs). */
	if (events_spec) {
		if (spd_ev_is_usb_fd(events_spec, fd)) {
			fprintf(stderr, "bad --events: %s is the USB fd\n", events_spec);
			return 2;
		}
		spd_ev_open(events_spec, build_sha(), build_dirty(), SPDHOST_PROTOCOL);
	}

	if (step < 0x800 || step > 0xf800 || (step & 0x7ff)) {
		fprintf(stderr, "--step must be a multiple of 0x800 between 0x800 and 0xf800\n");
		return 2;
	}

	io = spd_new(verbose, step);
	io->usb.timeout_ms = timeout;
	io->part_xml_dir = part_xml_dir;
	plan_io = io;
	if (dry) {
		/* No USB at all: spd_send/spd_recv short-circuit on io->dry, and
		 * line-state / clear_halt (control transfers) are skipped. */
		io->dry = 1;
		line = 0;
		fprintf(stderr, "dry-run: no USB; packet sequence on stdout\n");
	} else {
		if (usb_sock) {
			fd = spd_usb_sock_get_fd(usb_sock, &usb_sock_fd);
			if (fd < 0)
				return 1;
		}
		spd_usb_open(&io->usb, fd, vid, pid, timeout);
		spd_usb_enable_reacquire(&io->usb, self_path);
		if (usb_sock)
			spd_usb_attach_sock(&io->usb, usb_sock_fd);
	}
	SPD_EV("session", "\"usb\":\"%s\"", dry ? "dry" : usb_sock ? "sock" : fd >= 0 ? "fd" : "scan");

	for (i = optind; i < argc; ) {
		const char *cmd = argv[i];
		{
			/* spd_dump's underscores, folded to spdhost's hyphens. */
			const char *a = cmd_alias(cmd);
			if (a)
				cmd = a;
		}
		/* An interrupt stops the run whether or not --keep-going is set.
		 * That flag covers a command that failed on its own; an interrupted
		 * one left the transfer half done, so the next command in the
		 * sequence would go to a loader still waiting for the rest of it. */
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopping before '%s'\n", cmd);
			interrupted_stop = 1;
			break;
		}
		if (spd_ev_fd >= 0)
			ev_cmd_next(io, cmd, nfailed);
		cur_argi = i;
		g_argc = argc;
		g_argv = argv;
		if (strcmp(cmd, "ping") == 0) {
			int fdl = 0;
			if (i + 1 < argc && strcmp(argv[i + 1], "--fdl") == 0) {
				fdl = 1;
				i++;
			}
			do_ping(io, line, fdl);
			line = 0;
			i++;
		} else if (strcmp(cmd, "exec_addr") == 0 || strcmp(cmd, "exec_addr2") == 0) {
			/* exec_addr2 (spd_dump.c:819) is exec_addr plus the flag that
			 * makes the stub ride along in FDL1's own download instead of
			 * starting a second one. */
			uint64_t ea;
			const char *file = NULL;
			int v2 = cmd[9] == '2';
			need(argc, i, 1, "exec_addr");
			ea = parse_size(argv[i + 1]);
			if (ea > 0xffffffffull) {
				fprintf(stderr, "exec_addr does not fit in 32 bits\n");
				return 1;
			}
			if (i + 2 < argc && !is_command(argv[i + 2])) {
				file = argv[i + 2];
				i++;
			}
			i += 2;
			if (io->fdl_stage != 0) {
				/* spd_dump ignores exec_addr once FDL1 is loaded; so do we. */
				fprintf(stderr, "exec_addr: ignored (only valid before the first fdl)\n");
				continue;
			}
			if (ea == 0) {
				io->exec_addr = 0;
				io->exec_file = NULL;
				fprintf(stderr, "exec_addr: disabled (0)\n");
				continue;
			}
			if (!file)
				file = find_exec_file(self_path, (uint32_t)ea);
			if (!file || access(file, R_OK) != 0) {
				fprintf(stderr,
					"exec_addr 0x%x: custom_exec_no_verify_%x.bin not found%s%s\n"
					"  expected next to spdhost in fdl/<soc>/ (or pass FILE).\n"
					"  menu.sh: SPDHOST_EXEC_ADDR=0 disables exec_addr.\n",
					(unsigned)ea, (unsigned)ea,
					file ? ": " : "", file ? file : "");
				return 1;
			}
			io->exec_addr = (uint32_t)ea;
			io->exec_file = file;
			io->exec_v2 = v2;
			fprintf(stderr, "exec_addr%s: 0x%08x using %s\n", v2 ? "2" : "",
				io->exec_addr, io->exec_file);
		} else if (strcmp(cmd, "fdl") == 0) {
			need(argc, i, 2, "fdl");
			{
				uint64_t addr = parse_size(argv[i + 2]);
				if (addr > 0xffffffffull) {
					fprintf(stderr, "fdl address does not fit in 32 bits\n");
					return 1;
				}
				do_fdl(io, line, argv[i + 1], (uint32_t)addr);
				/* spd_dump: FDL1 at 0x5500 / 0x65000800 sets highspeed, and
				 * after FDL2 blk_size = 0xf800 for partition reads/writes.
				 * Loader sends stay at 528 (spd_send_fdl caps the step).
				 * G12: sc9863a (FDL1 at 0x5000) deliberately stays at 4096.
				 * spd_dump never sets highspeed for 0x5000, and on that
				 * chip's eMMC FDL2 (no raw-data, not UFS) it leaves blk_size
				 * 0, so its partition reads go at 0x1000 too. Nothing shows
				 * that FDL2 takes 0xf800 frames, so no default is raised
				 * here; SPDHOST_STEP=0xf800 in the menu (or --step) is the
				 * opt-in until it is confirmed on a phone. */
				if (!step_set && (addr == 0x5500 || addr == 0x65000800) && io->step != 0xf800) {
					io->step = 0xf800;
					if (verbose)
						fprintf(stderr, "step: 0xf800 (FDL1 at 0x%llx, like spd_dump highspeed; --step overrides)\n",
							(unsigned long long)addr);
				}
			}
			line = 0;
			i += 3;
		} else if (strcmp(cmd, "loadfdl") == 0) {
			/* spd_dump loadfdl FILE: `fdl FILE addr` with the address taken
			 * from the file's own name. It is the LAST "0X" in the name, or
			 * the last "0x" when there is no upper-case one, and the rest of
			 * that string is the hex address -- so
			 * fdl2-dl_0x9efffe00.bin loads at 0x9efffe00. Nothing is
			 * special-cased: a name with no 0x is refused, as in spd_dump. */
			const char *p, *last = NULL;
			uint64_t addr;
			need(argc, i, 1, "loadfdl");
			for (p = argv[i + 1]; (p = strstr(p, "0X")) != NULL; p += 2)
				last = p;
			if (!last)
				for (p = argv[i + 1]; (p = strstr(p, "0x")) != NULL; p += 2)
					last = p;
			if (!last) {
				fprintf(stderr, "loadfdl: \"0x\" not found in name of %s\n", argv[i + 1]);
				return 1;
			}
			/* spd_dump: `addr = strtoul(last_pos, NULL, 16)`. Base 16
			 * eats the "0x" itself and stops at the first character
			 * that is not a hex digit, so fdl2-dl_0x9efffe00.bin and
			 * fdl2-dl_0x9efffe00 both mean 0x9efffe00 -- a file name
			 * with an extension is not a special case there, and must
			 * not be one here. A name whose last 0x has no digits at
			 * all parses as 0, as it does in the reference. */
			errno = 0;
			addr = strtoul(last, NULL, 16);
			if (errno == ERANGE || addr > 0xffffffffull) {
				fprintf(stderr, "loadfdl: address in %s does not fit in 32 bits\n", last);
				return 1;
			}
			do_fdl(io, line, argv[i + 1], (uint32_t)addr);
			if (!step_set && (addr == 0x5500 || addr == 0x65000800) && io->step != 0xf800) {
				io->step = 0xf800;
				if (verbose)
					fprintf(stderr, "step: 0xf800 (FDL1 at 0x%llx, like spd_dump highspeed; --step overrides)\n",
						(unsigned long long)addr);
			}
			line = 0;
			i += 2;
		} else if (strcmp(cmd, "loadexec") == 0 || strcmp(cmd, "loadexec2") == 0) {
			/* spd_dump loadexec FILE: exec_addr with the address read out of
			 * the file's own name (custom_exec_no_verify_<hex>.bin), and the
			 * file remembered as the stub. It sends nothing and is BootROM
			 * stage only, exactly like exec_addr. A name it cannot read an
			 * address from, or a file that is not there, disables exec_addr
			 * rather than failing the run -- which is what the reference does
			 * (it prints "does not exist" and sets exec_addr = 0).
			 * loadexec2 is the same command plus the same-download flag
			 * (spd_dump.c:839). */
			const char *base;
			char straddr[9] = { 0 };
			uint32_t ea = 0;
			int v2 = cmd[8] == '2';
			need(argc, i, 1, "loadexec");
			base = strrchr(argv[i + 1], '/');
			base = base ? base + 1 : argv[i + 1];
			if (sscanf(base, "custom_exec_no_verify_%8[0-9a-fA-F]", straddr) == 1)
				ea = (uint32_t)strtoul(straddr, NULL, 16);
			i += 2;
			if (io->fdl_stage != 0) {
				fprintf(stderr, "loadexec: ignored (only valid before the first fdl); current exec_addr is 0x%x\n",
					(unsigned)io->exec_addr);
				continue;
			}
			io->exec_file = argv[i - 1];
			if (!ea) {
				fprintf(stderr, "loadexec: no custom_exec_no_verify_<hex> address in %s\n", base);
				ea = 0;
			} else if (access(argv[i - 1], R_OK) != 0) {
				fprintf(stderr, "loadexec: %s does not exist\n", argv[i - 1]);
				ea = 0;
			}
			io->exec_addr = ea;
			io->exec_v2 = v2;
			fprintf(stderr, "current exec_addr is 0x%x\n", (unsigned)io->exec_addr);
		} else if (strcmp(cmd, "parts") == 0) {
			const char *out = NULL;
			need_fdl2(io, "parts");
			if (i + 1 < argc && !is_command(argv[i + 1])) {
				out = argv[i + 1];
				i++;
			}
			if (spd_list_parts(io, out))
				return 1;
			/* P0-4: the table a later `plan` binds (state dir table-last). */
			if (!dry)
				spd_state_save_table(io);
			i++;
		} else if (strcmp(cmd, "read-part") == 0) {
			uint64_t rsize, rnamesz = 0, roff;
			char rnamebuf[40], ralt[40];
			const char *rname = argv[i + 1];
			need(argc, i, 4, "read-part");
			need_fdl2(io, "read-part");
			/* spd_dump read_part treats size 0xffffffff as "whole partition";
			 * here `-` and `full` mean the same, plus a numeric 0xffffffff.
			 * The words are matched first: parse_size() errors on them. */
			if (!strcmp(argv[i + 3], "-") || !strcmp(argv[i + 3], "full")) {
				rsize = 0xffffffffu;
			} else {
				rsize = parse_size(argv[i + 3]);
			}
			/* spd_dump resolves the name through get_partition_info first and
			 * dumps the result, so `boot` reads `boot_a` on a slot-a phone.
			 * A name the table does not know still reads with an explicit
			 * size (spdhost's older behaviour); only a magic size needs it. */
			if (spd_resolve_part(io, rname, rnamebuf, sizeof(rnamebuf), &rnamesz) == 0) {
				rname = rnamebuf;
				if (rsize == 0xffffffffu) {
					/* spd_dump read_part: `if (0xffffffff == size) size =
					 * check_partition(io, gPartInfo.name, 1);` -- the
					 * device sizes it, not the table. splloader is the
					 * one name where the table has no row to probe with:
					 * it is a raw offset, so it keeps its fixed 256 KiB
					 * (documented divergence: the reference refuses the
					 * name outright). A device that will not answer falls
					 * back to the row's own size. */
					uint64_t probed = 0;
					if (strncmp(rname, "splloader", 9))
						probed = spd_check_partition(io, rname, 1,
							spd_active_slot(io));
					rsize = probed ? probed : rnamesz;
				}
			} else if (rsize == 0xffffffffu) {
				fprintf(stderr, "read-part: no size for '%s' in the live table; "
					"run parts first or give an explicit size\n", rname);
				if (!keep_going)
					return 1;
				nfailed++;
				i += 5;
				continue;
			}
			/* spd_dump dump_partition's nv rule, which read_part goes
			 * through too: an `<x>1...` name with "nv1" in it reads its
			 * `<x>2...` twin starting at 512, size less 512. It overrides
			 * the offset and size given on the command line, as the
			 * reference's own dump_partition does -- so the command line's
			 * offset is kept unless the name was one (spd_nv_read_adjust
			 * leaves *OFF at 0, and ALT untouched, for every other name). */
			roff = parse_size(argv[i + 2]);
			{
				uint64_t nvoff = 0;
				spd_nv_read_adjust(rname, ralt, sizeof(ralt), &nvoff, &rsize);
				if (nvoff) {
					rname = ralt;
					roff = nvoff;
					fprintf(stderr, "read-part: %s -> %s at offset %llu, %llu bytes\n",
						argv[i + 1], rname, (unsigned long long)roff,
						(unsigned long long)rsize);
				}
			}
			/* spd_dump dump_partition's userdata rule: the read asks first. */
			if (spd_userdata_declined(rname, yes)) {
				i += 5;
				continue;
			}
			/* and its super rule: metadata first, sized by the device. */
			if (!strcmp(rname, "super"))
				spd_metadata_beside(io, argv[i + 4], spd_active_slot(io));
			if (spd_read_part(io, rname, roff, rsize, argv[i + 4])) {
				if (!keep_going)
					return 1;
				/* The loop-top check stops the run on the next iteration, so
				 * promising to continue here would contradict it. */
				if (spd_interrupted)
					fprintf(stderr, "read-part %s FAILED; interrupted\n", argv[i + 1]);
				else
					fprintf(stderr, "read-part %s FAILED; continuing (--keep-going)\n", argv[i + 1]);
				nfailed++;
				if (strlen(failed) + strlen(argv[i + 1]) + 2 < sizeof(failed)) {
					strcat(failed, " ");
					strcat(failed, argv[i + 1]);
				}
			}
			i += 5;
		} else if (strcmp(cmd, "check-part") == 0) {
			/* spd_dump check_part prints 0/1 -- "Checks if the specified
			 * partition exists" (README.md:177, spd_dump.c:925 with
			 * need_size=0). The byte count is part-size, below. */
			uint64_t sz;
			need(argc, i, 1, "check-part");
			sz = spd_check_part(io, argv[i + 1]);
			printf("%d\n", sz ? 1 : 0);
			if (!sz)
				fprintf(stderr, "check-part: '%s' is not in the live table\n", argv[i + 1]);
			i += 2;
		} else if (strcmp(cmd, "part-size") == 0 || strcmp(cmd, "size_part") == 0 ||
			strcmp(cmd, "part_size") == 0) {
			uint64_t sz;
			need(argc, i, 1, cmd);
			sz = spd_check_part(io, argv[i + 1]);
			printf("%llu\n", (unsigned long long)sz);
			if (!sz)
				fprintf(stderr, "%s: '%s' is not in the live table\n", cmd, argv[i + 1]);
			i += 2;
		} else if (strcmp(cmd, "print") == 0 || strcmp(cmd, "p") == 0) {
			/* spd_dump p|print: the table this session already read, in the
			 * reference's own layout -- splloader first at its fixed
			 * 256 KiB, then one row per line, MiB to the nearest whole. */
			int k;
			if (io->nparts > 0) {
				printf("  0 %36s     256KB\n", "splloader");
				for (k = 0; k < io->nparts; k++)
					printf("%3d %36s %7lluMB\n", k + 1, io->ptab[k].name,
						(unsigned long long)(io->ptab[k].size >> 20));
			}
			i++;
		} else if (strcmp(cmd, "read-parts") == 0 || strcmp(cmd, "read_parts") == 0) {
			/* spd_dump read_parts FILE [DIR]: every partition the XML list
			 * names, into DIR/NAME.bin. DIR defaults to the `path`
			 * directory (or the current one). */
			const char *dir, *xml;
			int named = 0;
			need(argc, i, 1, "read-parts");
			need_fdl2(io, "read-parts");
			/* The list is argv[i+1] and the optional DIR argv[i+2]; the list
			 * is taken before I moves, because after it the DIR sits at
			 * argv[i+1] and would be read as the XML. */
			xml = argv[i + 1];
			if (i + 2 < argc && !is_command(argv[i + 2])) {
				dir = argv[i + 2];
				named = 1;
				i++;
			} else {
				dir = save_dir && save_dir[0] ? save_dir : ".";
				/* spd_dump's savepath[0] test: `path DIR` counts as named,
				 * so the dump list is copied into it. */
				named = save_dir && save_dir[0] ? 1 : 0;
			}
			if (spd_read_parts(io, xml, dir, named))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "dump") == 0) {
			need(argc, i, 2, "dump");
			need_fdl2(io, "dump");
			if (spd_dump(io, argv[i + 1], argv[i + 2], yes)) {
				if (!keep_going)
					return 1;
				nfailed++;
				if (strlen(failed) + strlen(argv[i + 1]) + 8 < sizeof(failed)) {
					strcat(failed, " dump:");
					strcat(failed, argv[i + 1]);
				}
			}
			i += 3;
		} else if (strcmp(cmd, "ops") == 0 && spd_ops_is_misc(argc, argv, i)) {
			struct spd_ops_misc_args ma;
			int nx = spd_ops_misc_args(argc, argv, i, &ma);
			if (nx < 0)
				return 2;
			if (yes) {
				/* P0-8: a misc op is authorized by --confirm-token, a
				 * --confirm-plan step or the typed confirm; never --yes. */
				fprintf(stderr, "ops %s: refusing --yes (use --confirm-token, --confirm-plan or the"
					" typed confirm); nothing sent\n", argv[i + 1]);
				return 2;
			}
			need_fdl2(io, ma.set_active ? "ops set-active" : "ops misc-reboot");
			if (run_ops_misc(io, &ma, yes))
				return 1; /* never --keep-going past a misc op */
			i = nx;
			if (ma.ending)
				break; /* it reset / powered off: the session is over */
		} else if (strcmp(cmd, "ops") == 0) {
			struct spd_ops_dump_args oa;
			int nx = spd_ops_dump_args(argc, argv, i, &oa);
			if (nx < 0)
				return 2;
			need_fdl2(io, "ops dump");
			if (spd_ops_dump(io, &oa, yes)) {
				if (!keep_going)
					return 1;
				nfailed++;
				if (strlen(failed) + 10 < sizeof(failed))
					strcat(failed, " ops:dump");
			}
			i = nx;
		} else if (strcmp(cmd, "misc-backup") == 0) {
			need(argc, i, 1, "misc-backup");
			need_fdl2(io, "misc-backup");
			if (spd_misc_backup(io, argv[i + 1]))
				return 1; /* never --keep-going past a failed backup */
			status_misc_bytes();
			i += 2;
		} else if (strcmp(cmd, "misc-backup-expect") == 0) {
			/* misc-backup, then stop before any write unless misc still
			 * hashes to SHA256 (misc_backup_expect). */
			need(argc, i, 2, "misc-backup-expect");
			need_fdl2(io, "misc-backup-expect");
			if (misc_backup_expect(io, argv[i + 1], argv[i + 2]))
				return 1;
			i += 3;
		} else if (strcmp(cmd, "write-part") == 0 || strcmp(cmd, "write-part-plain") == 0) {
			/* G2: write-part-plain is write-part without the NAME_bak twin
			 * (and its temporary repartition): the same confirm, the same
			 * size and misc guards. SPDHOST_STATUS_FILE gets one
			 * write-NAME=ok|failed line per write, so a session that
			 * writes two images reports them apart. */
			char key[64];
			int wrc;
			need(argc, i, 2, cmd);
			need_fdl2(io, cmd);
			io->write_no_twin = strcmp(cmd, "write-part-plain") == 0;
			snprintf(key, sizeof(key), "write-%s", argv[i + 1]);
			status_note(key, "started");
			wrc = do_write_part(io, yes, argv[i + 1], argv[i + 2]);
			io->write_no_twin = 0;
			status_note(key, wrc ? "failed" : "ok");
			if (wrc)
				return 1;
			i += 3;
		} else if (strcmp(cmd, "wof") == 0 || strcmp(cmd, "wov") == 0) {
			/* spd_dump wof NAME OFFSET FILE / wov NAME OFFSET VALUE: patch
			 * a small region of a partition by writing the whole image (the
			 * phone has no partial write), through the same write confirm as
			 * write-part. The reference blacklists fixnv/runtimenv/userdata
			 * inside w_mem_to_part_offset(), which is where we do it too. */
			char img[1200];
			uint8_t val[4];
			const uint8_t *mem;
			size_t len;
			uint64_t off, flen = 0;
			int slot, wov = strcmp(cmd, "wov") == 0;

			need(argc, i, 3, cmd);
			need_fdl2(io, cmd);
			off = parse_size(argv[i + 2]);
			if (wov) {
				unsigned long long v;
				errno = 0;
				v = strtoull(argv[i + 3], NULL, 0);
				if (errno || v > 0xffffffffull) {
					fprintf(stderr, "wov: value %s is not a 32-bit number\n", argv[i + 3]);
					return 1;
				}
				/* spd_dump memcpy()s the host uint32_t, so the file gets
				 * the value little-endian; spelled out here rather than
				 * copied so it does not depend on the host. */
				val[0] = (uint8_t)v;
				val[1] = (uint8_t)(v >> 8);
				val[2] = (uint8_t)(v >> 16);
				val[3] = (uint8_t)(v >> 24);
				mem = val;
				len = 4;
			} else {
				FILE *f;
				if (file_size(argv[i + 3], &flen)) {
					fprintf(stderr, "%s: cannot read %s\n", cmd, argv[i + 3]);
					return 1;
				}
				if (flen > 256ull * 1024 * 1024) {
					fprintf(stderr, "%s: %s is %llu bytes; over the 256 MB"
						" in-memory patch limit\n", cmd, argv[i + 3],
						(unsigned long long)flen);
					return 1;
				}
				mem = malloc(flen ? (size_t)flen : 1);
				if (!mem) {
					fprintf(stderr, "%s: out of memory for %s\n", cmd, argv[i + 3]);
					return 1;
				}
				f = fopen(argv[i + 3], "rb");
				if (!f || (flen && fread((void *)mem, 1, (size_t)flen, f) != flen)) {
					fprintf(stderr, "%s: read %s failed\n", cmd, argv[i + 3]);
					if (f)
						fclose(f);
					free((void *)mem);
					return 1;
				}
				fclose(f);
				if (SPD_SRC_CHECK(argv[i + 3], mem, (size_t)flen, cmd)) {
					free((void *)mem);
					return 1;
				}
				len = (size_t)flen;
			}
			slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			if (spd_mem_to_part_file(io, argv[i + 1], off, mem, len, save_dir, slot,
				    img, sizeof(img))) {
				if (!wov)
					free((void *)mem);
				return 1;
			}
			if (!wov)
				free((void *)mem);
			/* P0-4: the image this run built itself is what it may write. */
			if (plan_mode && spd_plan_register_file(img))
				return 1;
			if (do_write_part(io, yes, argv[i + 1], img))
				return 1;
			i += 4;
		} else if (strcmp(cmd, "firstmode") == 0) {
			/* spd_dump firstmode mode_id: 4 bytes at miscdata+0x2420,
			 * the mode the device boots into (mode_id + 0x53464D00).
			 * The reference drives the whole thing at its 0x1000 step,
			 * whatever blk_size says. */
			char img[1200];
			uint8_t modebuf[4];
			uint64_t mode;
			int slot, saved = io->step, rc;

			need(argc, i, 1, "firstmode");
			need_fdl2(io, "firstmode");
			mode = parse_size(argv[i + 1]) + 0x53464D00ull;
			if (mode > 0xffffffffull) {
				fprintf(stderr, "firstmode: mode_id + 0x53464D00 does not fit in 32 bits\n");
				return 1;
			}
			modebuf[0] = (uint8_t)mode;
			modebuf[1] = (uint8_t)(mode >> 8);
			modebuf[2] = (uint8_t)(mode >> 16);
			modebuf[3] = (uint8_t)(mode >> 24);
			io->step = 0x1000;
			slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			rc = spd_mem_to_part_file(io, "miscdata", 0x2420, modebuf, 4, save_dir, slot,
				img, sizeof(img));
			if (!rc && plan_mode && spd_plan_register_file(img))
				rc = 1;
			if (!rc)
				rc = do_write_part(io, yes, "miscdata", img);
			io->step = saved;
			if (rc)
				return 1;
			i += 2;
		} else if (strcmp(cmd, "path") == 0) {
			/* spd_dump path [save_location]: where a command that names
			 * its own output file puts it. Ours is the image wof / wov /
			 * firstmode build; an explicit output path (read-part, dump,
			 * read_flash, read_mem) is used exactly as given, because
			 * the menu passes absolute paths and the reference's my_fopen
			 * would silently replace the directory with savepath. */
			if (i + 1 < argc && !is_command(argv[i + 1])) {
				save_dir = argv[i + 1];
				i++;
			}
			fprintf(stderr, "save dir is %s\n", save_dir ? save_dir : ".");
			i++;
		} else if (strcmp(cmd, "keep_charge") == 0 || strcmp(cmd, "keep-charge") == 0) {
			/* spd_dump keep_charge {0,1} (spd_dump.c:1285). Takes effect
			 * on the next fdl, which is where the reference sends it. */
			if (i + 1 >= argc || is_command(argv[i + 1])) {
				fprintf(stderr, "keep_charge is %d\n", keep_charge_on());
			} else {
				keep_charge = atoi(argv[i + 1]) ? 1 : 0;
				i++;
			}
			i++;
		} else if (strcmp(cmd, "w-force") == 0 || strcmp(cmd, "w_force") == 0) {
			int part_slot;
			need(argc, i, 2, "w-force");
			need_fdl2(io, "w-force");
			/* Same write confirm as write-part: this is still a write. It
			 * is not in the menu (the reference menu has no w_force option
			 * either); it is the CLI escape hatch for a write the loader
			 * refuses by name. */
			authorize_write(yes, "w-force", argv[i + 1], NULL, 0);
			part_slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			if (spd_write_force(io, argv[i + 1], argv[i + 2], part_slot) ||
				plan_readback(io, argv[i + 1], part_slot, argv[i + 2]))
				return 1;
			i += 3;
		} else if (strcmp(cmd, "write-parts") == 0 || strcmp(cmd, "write-parts-a") == 0 ||
			strcmp(cmd, "write-parts-b") == 0 || strcmp(cmd, "write-files") == 0) {
			int force = 0, flash = 0;
			need(argc, i, 1, cmd);
			need_fdl2(io, cmd);
			if (!strcmp(cmd, "write-files"))
				flash = 1;
			else if (!strcmp(cmd, "write-parts-a"))
				force = 1;
			else if (!strcmp(cmd, "write-parts-b"))
				force = 2;
			if (run_write_plan(io, yes, argv[i + 1], force, flash))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "repartition") == 0) {
			need(argc, i, 1, "repartition");
			need_fdl2(io, "repartition");
			if (access(argv[i + 1], R_OK) != 0) {
				fprintf(stderr, "repartition: file does not exist: %s\n", argv[i + 1]);
				return 1;
			}
			/* R2: the diff and every refusal come before the question, so
			 * the answer is given to what will actually be sent. */
			{
				int moved = 0;
				if (spd_repartition_preview(io, argv[i + 1], &moved))
					return 1;
				/* A row that moves takes its data with it (prodnv, persist, l_fixnv*:
				 * IMEI and calibration), the same loss danger-erase asks the typed word
				 * for, so --yes does not cover it. A plan cannot know that before the
				 * live table is read, so a planned repartition is a dangerous step. */
				if (moved || plan_mode) {
					char what[96];
					if (moved)
						snprintf(what, sizeof(what), "repartition: %d row(s) move, with their data", moved);
					else
						snprintf(what, sizeof(what), "repartition from %s", argv[i + 1]);
					confirm_dangerous(what, "repartition");
				} else
					confirm(yes, "repartition from", argv[i + 1]);
			}
			if (spd_repartition_xml(io, argv[i + 1]))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "partition-list") == 0 || strcmp(cmd, "partition_list") == 0) {
			const char *out = NULL;
			need_fdl2(io, "partition-list");
			if (i + 1 < argc && !is_command(argv[i + 1])) {
				out = argv[i + 1];
				i++;
			}
			if (spd_part_xml(io, out))
				return 1;
			i++;
		} else if (strcmp(cmd, "set-active") == 0) {
			need(argc, i, 1, "set-active");
			need_fdl2(io, "set-active");
			if ((argv[i + 1][0] != 'a' && argv[i + 1][0] != 'b') || argv[i + 1][1]) {
				fprintf(stderr, "set-active: want a or b\n");
				return 1;
			}
			{
				int bcb_kind = -1;
				if (i + 2 < argc && !strcmp(argv[i + 2], "--bcb")) {
					if (i + 3 >= argc || (strcmp(argv[i + 3], "recovery") && strcmp(argv[i + 3], "fastboot"))) {
						fprintf(stderr, "set-active: --bcb wants recovery or fastboot\n");
						return 1;
					}
					bcb_kind = !strcmp(argv[i + 3], "fastboot");
				}
				if (set_active_slot(io, yes, argv[i + 1][0], 1, bcb_kind))
					return 1;
				if (bcb_kind >= 0) {
					/* The BCB is on misc and verified; the reset is its own
					 * result (H1), so the menu can report both. */
					if (end_session(io, 0x05))
						return 1;
					i += 4;
					break;
				}
			}
			i += 2;
		} else if (strcmp(cmd, "erase-part") == 0) {
			char ename[40];
			uint64_t esz = 0;
			int lk;
			need(argc, i, 1, "erase-part");
			need_fdl2(io, "erase-part");
			if (erase_refused(argv[i + 1]))
				return 1;
			/* spd_dump erase_partition resolves the name through
			 * get_partition_info (common.c:1592) before it sends
			 * anything, so `e boot` erases boot_a on a slot-a phone
			 * and `e 0` is splloader. Do the same, run the refusal
			 * list on the RESOLVED name (boot -> boot_a, 0 ->
			 * splloader), and send that name. A name the live table
			 * does not know is refused rather than sent literally. */
			lk = spd_resolve_part(io, argv[i + 1], ename, sizeof(ename), &esz);
			if (lk == -2) {
				fprintf(stderr, "erase-part: no partition table in this session; run parts"
					" first. Nothing erased.\n");
				return 1;
			}
			if (lk != 0) {
				fprintf(stderr, "erase-part: '%s' is not in the live partition table"
					" (also tried the active slot's _a/_b row). Nothing erased.\n",
					argv[i + 1]);
				return 1;
			}
			if (strcmp(ename, argv[i + 1]))
				fprintf(stderr, "erase-part: %s -> %s\n", argv[i + 1], ename);
			if (erase_refused(ename))
				return 1;
			if (!strcmp(ename, "userdata") || !strcmp(ename, "userdata_a") || !strcmp(ename, "userdata_b")) {
				fprintf(stderr,
					"erase-part: refusing '%s'. Erasing userdata directly leaves recovery nothing to format\n"
					"  (spd_dump's `e userdata` writes the wipe BCB to misc and erases persist instead).\n"
					"  For a factory reset use menu [10] -> [1], or: write-part misc misc/misc-wipe.bin reset\n"
					"  Nothing erased.\n", ename);
				return 1;
			}
			confirm(yes, "erase", ename);
			if (spd_erase_part(io, ename))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "read_flash") == 0) {
			/* spd_dump read_flash addr offset size FILE: a raw read by
			 * address, for areas the partition table does not name.
			 * 32-bit fields, hence the limit message from proto.c. */
			int saved = io->step, rc;
			need(argc, i, 4, "read_flash");
			need_fdl2(io, "read_flash");
			/* spd_dump calls dump_flash with `blk_size ? blk_size : 1024`
			 * -- a different default from dump_partition's 0x1000, so
			 * an unset --step must put the same 1024-byte requests on
			 * the wire (the same temporary override exec_addr makes for
			 * its 0x1000 stub chunks). */
			if (!step_set)
				io->step = 1024;
			rc = spd_dump_flash(io, parse_size(argv[i + 1]), parse_size(argv[i + 2]),
				parse_size(argv[i + 3]), argv[i + 4]);
			io->step = saved;
			if (rc)
				return 1;
			i += 5;
		} else if (strcmp(cmd, "read_mem") == 0) {
			/* The same opcode with the address put in the offset field
			 * and a zero address (spd_dump dump_mem), and the same 1024
			 * default step. */
			int saved = io->step, rc;
			need(argc, i, 3, "read_mem");
			need_fdl2(io, "read_mem");
			if (!step_set)
				io->step = 1024;
			rc = spd_dump_mem(io, parse_size(argv[i + 1]), parse_size(argv[i + 2]), argv[i + 3]);
			io->step = saved;
			if (rc)
				return 1;
			i += 4;
		} else if (strcmp(cmd, "erase_flash") == 0) {
			/* Raw erase by address. The reference asks check_confirm
			 * ("erase flash") unless skip_confirm is on; --yes is our
			 * equivalent of that flag and nothing more. It cannot name
			 * persist or splloader -- it does not know about partitions
			 * at all -- so the erase-part blacklist does not apply. */
			need(argc, i, 2, "erase_flash");
			need_fdl2(io, "erase_flash");
			confirm(yes, "erase flash at", argv[i + 1]);
			if (spd_erase_flash(io, parse_size(argv[i + 1]), parse_size(argv[i + 2])))
				return 1;
			i += 3;
		} else if (strcmp(cmd, "verity") == 0) {
			char what[64], vkey[16];
			need(argc, i, 1, "verity");
			need_fdl2(io, "verity");
			if (strcmp(argv[i + 1], "0") != 0 && strcmp(argv[i + 1], "1") != 0) {
				fprintf(stderr, "verity: want 0 (disable) or 1 (enable)\n");
				return 1;
			}
			snprintf(what, sizeof(what), "%s verity (vbmeta byte 0x7b)",
				argv[i + 1][0] == '0' ? "disable" : "enable");
			{
				/* Optional DIR for the original vbmeta; else the
				 * --part-xml folder (the menu's dump folder), else ".". */
				const char *bdir = io->part_xml_dir;
				int extra = 0;
				if (i + 2 < argc && !is_command(argv[i + 2])) {
					bdir = argv[i + 2];
					extra = 1;
				}
				if (argv[i + 1][0] == '0')
					fprintf(stderr, "verity: a patched vbmeta boots only with an UNLOCKED"
						" bootloader (the flags are inside the signed header); a locked one"
						" refuses it. `verity 1` (or the saved original) is the undo.\n");
				snprintf(vkey, sizeof(vkey), "verity %s", argv[i + 1]);
				confirm_dangerous(what, vkey);
				if (spd_verity(io, argv[i + 1][0] == '1', bdir))
					return 1;
				i += 2 + extra;
			}
		} else if (strcmp(cmd, "frp-reset") == 0) {
			char frpwhat[96];
			const char *fb;
			need(argc, i, 1, "frp-reset");
			need_fdl2(io, "frp-reset");
			fb = frp_base(io);
			if (!fb) {
				/* C7: refuse before the confirm; nothing is read or erased. */
				frp_base_refused();
				return 1;
			}
			snprintf(frpwhat, sizeof(frpwhat), "reset FRP (backup %s, then erase it)", fb);
			confirm_dangerous(frpwhat, "frp-reset");
			if (frp_reset(io, argv[i + 1]))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "danger-erase") == 0) {
			char what[80];
			need(argc, i, 1, "danger-erase");
			need_fdl2(io, "danger-erase");
			char dkey[96];
			snprintf(what, sizeof(what), "erase %s", argv[i + 1]);
			snprintf(dkey, sizeof(dkey), "danger-erase %s", argv[i + 1]);
			confirm_dangerous(what, dkey);
			if (danger_erase(io, argv[i + 1]))
				return 1;
			i += 2;
		} else if (strcmp(cmd, "chip-uid") == 0) {
			if (spd_chip_uid(io))
				return 1;
			i++;
		} else if (strcmp(cmd, "reboot-recovery") == 0) {
			need_fdl2(io, "reboot-recovery");
			if (do_reboot_bcb(io, yes, 0))
				return 1;
			i++;
			break;
		} else if (strcmp(cmd, "reboot-fastboot") == 0) {
			need_fdl2(io, "reboot-fastboot");
			if (do_reboot_bcb(io, yes, 1))
				return 1;
			i++;
			break;
		} else if (strcmp(cmd, "reset") == 0) {
			need_fdl1(io, "reset");
			if (end_session(io, 0x05))
				return 1;
			i++;
			break; /* spd_dump: `if (!send_and_check(io)) break;` */
		} else if (strcmp(cmd, "power-off") == 0 || strcmp(cmd, "poweroff") == 0) {
			need_fdl1(io, "power-off");
			if (end_session(io, 0x17))
				return 1;
			i++;
			break;
		} else {
			fprintf(stderr, "unknown command: %s\n", cmd);
			return 2;
		}
	}
	if (i < argc && !interrupted_stop)
		fprintf(stderr, "note: ignored after reset/power-off/reboot-*: %s ... (the device left FDL2)\n", argv[i]);
	if (spd_ev_fd >= 0) {
		ev_stage(io);
		ev_cmd_close(!interrupted_stop && nfailed == ev_cmd_nfailed);
	}

	if (!dry)
		spd_usb_close(&io->usb);
	spd_free(io);
	if (interrupted_stop)
		return 1;
	if (nfailed) {
		fprintf(stderr, "read-part failed (%d):%s\n", nfailed, failed);
		return 1;
	}
	return 0;
}
