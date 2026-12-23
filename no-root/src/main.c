/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
 */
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
#include "cli_priv.h"
#include "util.h"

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

volatile sig_atomic_t spd_interrupted = 0;

/* SIGINT/SIGTERM: set a flag and return. Everything unsafe to call from a
 * signal handler (libusb, fprintf) happens later, at a checkpoint the caller
 * already visits between tries/chunks — never here. A second signal restores
 * the default action, so a stuck loop can still be force-killed by hitting
 * Ctrl-C twice. */
static void on_interrupt(int sig)
{
	(void)sig;
	spd_interrupted = 1;
}

static void install_signal_handlers(void)
{
	struct sigaction sa;
	memset(&sa, 0, sizeof(sa));
	sa.sa_handler = on_interrupt;
	sigemptyset(&sa.sa_mask);
	sa.sa_flags = SA_RESETHAND; /* no SA_RESTART; 2nd signal uses SIG_DFL */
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
		"  --vid/--pid         desktop enumeration, hex 0x0001..0xffff (default 1782:4d00)\n"
		"  --wait N            wait up to N seconds for desktop USB device arrival\n"
		"  --stage [N] / -r / --reconnect\n"
		"                      reconnect to an already-running BROM/FDL1/FDL2 device\n"
		"                      (auto-detects CRC16/sum16 and SPRD4 banner)\n"
		"  --kick              send diag-mode kick (AT+SPREF=\"AUTODLOADER\") and wait for 1782:4d00\n"
		"  --kickto MODE       send diag bootmode kick (0..127) and wait for 1782:4d00\n"
		"  --version           print version (" SPDHOST_VERSION ") and exit\n"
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
		"                               3ee8/3f48 ums512/ums312, 4ee8/4f48 sc9863a).\n"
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
		"                               DIR/meta/dump-manifest.txt. Keeps going.\n"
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
		"  ops misc-reboot recovery|fastboot|wipe DIR [--expect SHA256]\n"
		"                               guarded misc backup into DIR/meta/, BCB splice,\n"
		"                               verify, and reset (wipe is DANGEROUS)\n"
		"  ops set-active a|b DIR [--bcb recovery|fastboot] [--ending reset|power-off]\n"
		"                         [--expect SHA256]\n"
		"                               guarded misc backup into DIR/meta/, A/B slot\n"
		"                               switch, verify, and optional reset/power-off\n"
		"  keep_charge [0|1]            toggle BSL_CMD_KEEP_CHARGE after FDL1 connect\n"
		"                               (default 1; takes effect on the next fdl)\n"
		"  rawdata [0|1|2]              opt-in rawdata write protocol (default 0/off;\n"
		"                               requires FDL2 Da_Info rawdata support)\n"
		"  nand_id [ID]                 set 4th NAND ID byte (default 0x15) for ubi<N>m\n"
		"                               size calculations on NAND devices\n"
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
		"  usb-scan                read-only: list USB devices (prioritizing vid=1782)\n"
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
		"  erase-part NAME         not persist, not misc, not splloader, not all. NAME is\n"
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

uint64_t spd_parse_size(const char *str)
{
	char *end = NULL;
	unsigned long long n;
	int shift = 0;

	if (!str || str[0] < '0' || str[0] > '9')
		goto bad;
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

uint64_t spd_parse_size_ubi(const struct spd *io, const char *str)
{
	char *end = NULL;
	unsigned long long n;

	if (!str || strncmp(str, "ubi", 3) != 0)
		return spd_parse_size(str);
	if (str[3] < '0' || str[3] > '9') {
		fprintf(stderr, "bad size: %s\n", str);
		exit(1);
	}
	errno = 0;
	n = strtoull(str + 3, &end, 0);
	if (end == str + 3 || errno) {
		fprintf(stderr, "bad size: %s\n", str);
		exit(1);
	}
	if (*end == '\0')
		return (uint64_t)n;
	if ((end[0] == 'm' || end[0] == 'M') && end[1] == '\0') {
		int p = io ? io->nand_info[0] : 2;
		int sp = io ? io->nand_info[1] : 16;
		int b = io ? io->nand_info[2] : 128;
		if (b <= 0 || sp <= 0 || b <= 2 * p || b > 1024 || sp > 512) {
			fprintf(stderr, "bad nand_info for ubi size\n");
			exit(1);
		}
		{
			uint64_t b_per_mb = 1024u / (uint64_t)b;
			uint64_t spare_div = 512u / (uint64_t)sp;
			uint64_t blocks = (uint64_t)n * b_per_mb +
				(spare_div ? ((uint64_t)n * b_per_mb) / spare_div : 0) + 1;
			return 1024ull * (uint64_t)(b - 2 * p) * blocks;
		}
	}
	fprintf(stderr, "ubi size: only M suffix is supported; parsing %s as plain size\n", str + 3);
	return spd_parse_size(str + 3);
}


void spd_need_fdl2(struct spd *io, const char *cmd)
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
void spd_need_fdl1(struct spd *io, const char *cmd)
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
const char *spd_cmd_alias(const char *s)
{
	static const struct { const char *ref, *ours; } tab[] = {
		{ "read_part", "read-part" },
		{ "read_parts", "read-parts" },
		{ "check_part", "check-part" },
		{ "size_part", "part-size" },
		{ "part_size", "part-size" },
		{ "partition_list", "partition-list" },
		{ "write_part", "write-part" },
		{ "write_part_plain", "write-part-plain" },
		{ "write_parts", "write-parts" },
		{ "write_parts_a", "write-parts-a" },
		{ "write_parts_b", "write-parts-b" },
		{ "write_files", "write-files" },
		{ "erase_part", "erase-part" },
		{ "danger_erase", "danger-erase" },
		{ "frp_reset", "frp-reset" },
		{ "set_active", "set-active" },
		{ "w_force", "w-force" },
		{ "keep-charge", "keep_charge" },
		{ "read-flash", "read_flash" },
		{ "read-mem", "read_mem" },
		{ "erase-flash", "erase_flash" },
		{ "chip_uid", "chip-uid" },
		{ "reboot_recovery", "reboot-recovery" },
		{ "reboot_fastboot", "reboot-fastboot" },
		{ "power_off", "power-off" },
		{ "poweroff", "power-off" },
		{ "misc_backup", "misc-backup" },
		{ "misc_backup_expect", "misc-backup-expect" },
		{ "exec-addr", "exec_addr" },
		{ "exec-addr2", "exec_addr2" },
		{ "nand-id", "nand_id" },
		{ "raw_data", "rawdata" },
	};
	size_t k;
	for (k = 0; k < sizeof(tab) / sizeof(tab[0]); k++)
		if (strcmp(s, tab[k].ref) == 0)
			return tab[k].ours;
	return NULL;
}

int spd_is_command(const char *s)
{
	const char *a = spd_cmd_alias(s);
	if (a)
		s = a;
	return strcmp(s, "ping") == 0 || strcmp(s, "fdl") == 0 ||
		strcmp(s, "loadfdl") == 0 || strcmp(s, "exec_addr") == 0 ||
		strcmp(s, "exec_addr2") == 0 ||
		strcmp(s, "loadexec") == 0 || strcmp(s, "loadexec2") == 0 ||
		strcmp(s, "parts") == 0 || strcmp(s, "read-part") == 0 ||
		strcmp(s, "read-parts") == 0 ||
		strcmp(s, "print") == 0 || strcmp(s, "p") == 0 ||
		strcmp(s, "partition-list") == 0 ||
		strcmp(s, "check-part") == 0 || strcmp(s, "part-size") == 0 ||
		strcmp(s, "write-part") == 0 || strcmp(s, "write-part-plain") == 0 ||
		strcmp(s, "w-force") == 0 || strcmp(s, "erase-part") == 0 ||
		strcmp(s, "wof") == 0 || strcmp(s, "wov") == 0 ||
		strcmp(s, "firstmode") == 0 || strcmp(s, "path") == 0 ||
		strcmp(s, "keep_charge") == 0 || strcmp(s, "rawdata") == 0 ||
		strcmp(s, "nand_id") == 0 ||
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
		strcmp(s, "power-off") == 0;
}

/* Number of argv tokens consumed by the command at argv[j] (at least 1). */
int spd_cmd_arity(int argc, char **argv, int j)
{
	const char *c, *al;
	if (j < 0 || j >= argc)
		return 1;
	c = argv[j];
	al = spd_cmd_alias(c);
	if (al)
		c = al;
	if (!strcmp(c, "ping"))
		return (j + 1 < argc && !strcmp(argv[j + 1], "--fdl")) ? 2 : 1;
	if (!strcmp(c, "exec_addr") || !strcmp(c, "exec_addr2"))
		return (j + 2 < argc && !spd_is_command(argv[j + 2])) ? 3 : 2;
	if (!strcmp(c, "fdl") || !strcmp(c, "dump") || !strcmp(c, "misc-backup-expect") ||
		!strcmp(c, "write-part") || !strcmp(c, "write-part-plain") ||
		!strcmp(c, "w-force") || !strcmp(c, "erase_flash"))
		return 3;
	if (!strcmp(c, "loadfdl") || !strcmp(c, "loadexec") || !strcmp(c, "loadexec2") ||
		!strcmp(c, "check-part") || !strcmp(c, "part-size") ||
		!strcmp(c, "misc-backup") || !strcmp(c, "firstmode") ||
		!strcmp(c, "write-parts") || !strcmp(c, "write-parts-a") ||
		!strcmp(c, "write-parts-b") || !strcmp(c, "write-files") ||
		!strcmp(c, "repartition") || !strcmp(c, "erase-part") ||
		!strcmp(c, "frp-reset") || !strcmp(c, "danger-erase"))
		return 2;
	if (!strcmp(c, "parts") || !strcmp(c, "partition-list") ||
		!strcmp(c, "path") || !strcmp(c, "keep_charge") ||
		!strcmp(c, "rawdata") || !strcmp(c, "nand_id"))
		return (j + 1 < argc && !spd_is_command(argv[j + 1])) ? 2 : 1;
	if (!strcmp(c, "read-parts") || !strcmp(c, "verity"))
		return (j + 2 < argc && !spd_is_command(argv[j + 2])) ? 3 : 2;
	if (!strcmp(c, "set-active"))
		return (j + 2 < argc && !strcmp(argv[j + 2], "--bcb")) ? 4 : 2;
	if (!strcmp(c, "read-part") || !strcmp(c, "read_flash"))
		return 5;
	if (!strcmp(c, "wof") || !strcmp(c, "wov") || !strcmp(c, "read_mem"))
		return 4;
	if (!strcmp(c, "ops")) {
		int k = j + 1;
		while (k < argc && !spd_is_command(argv[k]))
			k++;
		return k - j;
	}
	return 1;
}

int spd_need(int argc, int i, int n, const char *what)
{
	if (i + n >= argc) {
		fprintf(stderr, "%s: missing argument\n", what);
		exit(1);
	}
	return 0;
}

/* Defined with the other command state, below: whether to send KEEP_CHARGE. */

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
	"usb-fd-sock",   /* --usb-fd-sock PATH: fd via SCM_RIGHTS (README) */
	"usb-fd-sock-reacq", /* --usb-fd-sock REACQ yes-path: adopt new fd from app */
	"usb-scan",      /* usb-scan: read-only USB bus scan */
};

static int is_sha1_hex(const char *s)
{
	size_t k;
	for (k = 0; s[k]; k++)
		if (!((s[k] >= '0' && s[k] <= '9') || (s[k] >= 'a' && s[k] <= 'f')))
			return 0;
	return k == 40;
}

const char *spd_build_sha(void)
{
	return is_sha1_hex(SPDHOST_BUILD_SHA) ? SPDHOST_BUILD_SHA : "unknown";
}

const char *spd_build_dirty(void)
{
	const char *d = SPDHOST_BUILD_DIRTY;
	return (!strcmp(d, "0") || !strcmp(d, "1")) && is_sha1_hex(SPDHOST_BUILD_SHA) ? d : "unknown";
}

#ifndef SPDHOST_ORIGIN
#define SPDHOST_ORIGIN "https://github.com/Seuj09/Spd_dump_termux"
#endif
#ifndef SPDHOST_LICENSE
#define SPDHOST_LICENSE "GPL-3.0-or-later"
#endif

#if defined(__GNUC__) || defined(__clang__)
__attribute__((used))
#endif
static const char spdhost_ident[] =
	"@(#) spdhost " SPDHOST_VERSION " by Seuj09 - " SPDHOST_ORIGIN " (" SPDHOST_LICENSE ")";

/* `spdhost caps`: stdout only, no USB, no device, no files. Format 1:
 *   caps_format=1
 *   build_sha=<40 lowercase hex | unknown>
 *   protocol=<n>
 *   build_dirty=<0 | 1 | unknown>     (additive key, P0-3)
 *   origin=<url>                      (additive provenance key)
 *   license=<spdx>                    (additive provenance key)
 *   cap=<name>        (zero or more, sorted)
 *   end
 * Readers check caps_format=1 on the first line, ignore keys they do not
 * know, and treat output without the final `end` as no caps. */
static int print_caps(void)
{
	size_t k;
	printf("caps_format=%d\n", SPDHOST_CAPS_FORMAT);
	printf("build_sha=%s\n", spd_build_sha());
	printf("protocol=%d\n", SPDHOST_PROTOCOL);
	printf("build_dirty=%s\n", spd_build_dirty());
	printf("version=%s\n", SPDHOST_VERSION);
	printf("origin=%s\n", SPDHOST_ORIGIN);
	printf("license=%s\n", SPDHOST_LICENSE);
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

void spd_ev_stage(const struct spd *io)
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
	spd_ev_stage(io); /* a stage the previous command reached comes before its result */
	ev_cmd_close(nfailed == ev_cmd_nfailed);
	ev_cmd = cmd;
	ev_cmd_nfailed = nfailed;
	spd_event("cmd", "\"name\":%s,\"state\":\"start\"", spd_ev_q(cmd, q, sizeof(q)));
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

static int parse_usb_id(const char *s, unsigned *out)
{
	char *end = NULL;
	unsigned long v;

	if (!s || !s[0] || s[0] == '-' || s[0] == '+')
		return -1;
	errno = 0;
	v = strtoul(s, &end, 16);
	if (end == s || *end || errno || v == 0 || v > 0xffffUL)
		return -1;
	*out = (unsigned)v;
	return 0;
}

static int parse_stage_arg(const char *s, int *out)
{
	if (!s || !s[0])
		return -1;
	if (!strcmp(s, "0") || !strcmp(s, "brom") || !strcmp(s, "BROM")) {
		*out = 0;
		return 0;
	}
	if (!strcmp(s, "1") || !strcmp(s, "fdl1") || !strcmp(s, "FDL1")) {
		*out = 1;
		return 0;
	}
	if (!strcmp(s, "2") || !strcmp(s, "fdl2") || !strcmp(s, "FDL2")) {
		*out = 2;
		return 0;
	}
	return -1;
}

static const char *peek_next_fdl_chip(int argc, char **argv, int start)
{
	int j;
	for (j = start; j < argc; ) {
		const char *a = spd_cmd_alias(argv[j]);
		const char *c = a ? a : argv[j];
		if ((strcmp(c, "fdl") == 0 || strcmp(c, "loadfdl") == 0) && j + 1 < argc) {
			const char *ch = spd_exec_chip_from_path(argv[j + 1]);
			if (ch)
				return ch;
		}
		j += spd_cmd_arity(argc, argv, j);
	}
	return NULL;
}

static int spdhost_main(int argc, char **argv)
{
	enum {
		OPT_VERSION = 256,
		OPT_WAIT,
		OPT_STAGE,
		OPT_KICK,
		OPT_KICKTO
	};
	static const struct option opts[] = {
		{"usb-fd", required_argument, NULL, 'f'},
		{"usb-fd-sock", required_argument, NULL, 'U'},
		{"vid", required_argument, NULL, 'V'},
		{"pid", required_argument, NULL, 'P'},
		{"timeout", required_argument, NULL, 't'},
		{"wait", required_argument, NULL, OPT_WAIT},
		{"stage", optional_argument, NULL, OPT_STAGE},
		{"reconnect", no_argument, NULL, 'r'},
		{"kick", no_argument, NULL, OPT_KICK},
		{"kickto", required_argument, NULL, OPT_KICKTO},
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
		{"version", no_argument, NULL, OPT_VERSION},
		{"help", no_argument, NULL, 'h'},
		{NULL, 0, NULL, 0}
	};
	int fd = -1, verbose = 0, yes = 0, line = 1, selftest = 0, dry = 0, keep_going = 0;
	int show_version = 0, wait_sec = 0, reconnect = 0, stage_hint = -1;
	int kick_at = 0, kick_mode = -1;
	char failed[1024] = "";
	int step_set = 0;
	int nfailed = 0;
	int interrupted_stop = 0;
	int usb_open = 0;
	int ret = 0;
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
	struct spd_popts popts;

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

	while ((c = getopt_long(argc, argv, "+hr", opts, NULL)) != -1) {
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
			if (parse_usb_id(optarg, &vid)) {
				fprintf(stderr, "bad --vid: %s (need hex 0x0001..0xffff)\n", optarg);
				return 2;
			}
			break;
		case 'P':
			if (parse_usb_id(optarg, &pid)) {
				fprintf(stderr, "bad --pid: %s (need hex 0x0001..0xffff)\n", optarg);
				return 2;
			}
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
		case OPT_WAIT: {
			char *end = NULL;
			long v;
			errno = 0;
			v = strtol(optarg, &end, 10);
			if (end == optarg || *end || errno || v < 0 || v > 86400) {
				fprintf(stderr, "bad --wait: %s (need 0..86400 seconds)\n", optarg);
				return 2;
			}
			wait_sec = (int)v;
			break;
		}
		case OPT_STAGE:
			reconnect = 1;
			if (optarg) {
				if (parse_stage_arg(optarg, &stage_hint)) {
					fprintf(stderr, "bad --stage: %s (need 0/1/2 or brom/fdl1/fdl2)\n", optarg);
					return 2;
				}
			} else if (optind < argc && parse_stage_arg(argv[optind], &stage_hint) == 0) {
				optind++;
			}
			break;
		case 'r':
			reconnect = 1;
			break;
		case OPT_KICK:
			kick_at = 1;
			kick_mode = -1;
			break;
		case OPT_KICKTO: {
			char *end = NULL;
			long v;
			errno = 0;
			if (!optarg[0] || optarg[0] == '-' || optarg[0] == '+') {
				fprintf(stderr, "bad --kickto: %s (need 0..127)\n", optarg);
				return 2;
			}
			v = strtol(optarg, &end, 0);
			if (end == optarg || *end || errno || v < 0 || v > 127) {
				fprintf(stderr, "bad --kickto: %s (need 0..127)\n", optarg);
				return 2;
			}
			kick_mode = (int)v;
			kick_at = 0;
			break;
		}
		case OPT_VERSION:
			show_version = 1;
			break;
		case 's': {
			char *end = NULL;
			unsigned long v;
			errno = 0;
			v = strtoul(optarg, &end, 0);
			if (end == optarg || *end || errno || v == 0 || v > 0x7fffffffUL) {
				fprintf(stderr, "bad --step: %s (need a positive size, e.g. 4096 or 0xf800)\n", optarg);
				return 2;
			}
			/* spd_dump blk_size: clamp to 0xf800 and round up to a multiple of 0x800. */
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
			spd_dangerous_ok = 1;
			break;
		case 'C':
			if (!spd_is_hex64(optarg)) {
				fprintf(stderr, "bad --confirm-token: need 64 lowercase hex (sha256 of the misc bytes)\n");
				return 2;
			}
			spd_confirm_token = optarg;
			break;
		case 'X':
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
			if (!spd_is_hex64(optarg)) {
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
	if (show_version) {
		printf("spdhost %s\n", SPDHOST_VERSION);
		return 0;
	}
	{
		ssize_t n = readlink("/proc/self/exe", self_path, sizeof(self_path) - 1);
		if (n < 0)
			snprintf(self_path, sizeof(self_path), "%s", argv[0]);
		else
			self_path[n] = 0;
	}
	spd_plan_self_path = self_path;
	memset(&popts, 0, sizeof(popts));
	/* One descriptor source: --usb-fd-sock is explicit; --dry-run opens no USB. */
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
	/* --confirm-plan is the only authorization in its run, and a plan
	 * is never made for, or run with, a blanket one. */
	if ((confirm_plan || (optind < argc && strcmp(argv[optind], "plan") == 0)) &&
		(yes || spd_dangerous_ok || spd_confirm_token || (confirm_plan && dry) ||
		 (confirm_plan && optind < argc && strcmp(argv[optind], "plan") == 0))) {
		fprintf(stderr, "spdhost: plan / --confirm-plan cannot be combined with --yes, --dangerous,"
			" --confirm-token, --dry-run, or each other\n");
		return 2;
	}
	if (optind < argc && strcmp(argv[optind], "plan") == 0)
		return spd_plan_command(argc, argv, optind + 1, &popts);
	/* Before the self-test and every device path: caps opens nothing. */
	if (optind < argc && strcmp(argv[optind], "caps") == 0) {
		if (optind + 1 < argc) {
			fprintf(stderr, "caps takes no arguments\n");
			return 2;
		}
		return print_caps();
	}
	/* Read-only USB bus scan: opens no interface, exits 0 even with 0 devices. */
	if (optind < argc && (strcmp(argv[optind], "usb-scan") == 0 ||
		strcmp(argv[optind], "usb_scan") == 0)) {
		if (optind + 1 < argc) {
			fprintf(stderr, "usb-scan takes no arguments\n");
			return 2;
		}
		return spd_usb_scan_print();
	}
	/* Offline like caps -- reads loader files and fdl/index only. */
	if (optind < argc && strcmp(argv[optind], "loaders") == 0)
		return spd_loaders_main(argc - optind, argv + optind, self_path);
	/* Offline like loaders -- reads one folder, opens no USB. */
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
	/* Offline image tools. No USB, so they run before a device is required. */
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

	/* Rebuild + match + consume confirm-plan before USB is opened. */
	if (confirm_plan && spd_plan_execute_start(confirm_plan, argc, argv, optind, &popts))
		return 1;

	envfd = getenv("TERMUX_USB_FD");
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

	/* Opened once the USB fd is known, so it can never be the USB fd. */
	if (events_spec) {
		if (spd_ev_is_usb_fd(events_spec, fd)) {
			fprintf(stderr, "bad --events: %s is the USB fd\n", events_spec);
			return 2;
		}
		spd_ev_open(events_spec, spd_build_sha(), spd_build_dirty(), SPDHOST_PROTOCOL);
	}

	if (step < 0x800 || step > 0xf800 || (step & 0x7ff)) {
		fprintf(stderr, "--step must be a multiple of 0x800 between 0x800 and 0xf800\n");
		return 2;
	}

	io = spd_new(verbose, step);
	io->step_set = step_set;
	io->usb.timeout_ms = timeout;
	io->part_xml_dir = part_xml_dir;
	spd_plan_io = io;
	if (dry) {
		io->dry = 1;
		line = 0;
		fprintf(stderr, "dry-run: no USB; packet sequence on stdout\n");
		if (kick_at || kick_mode >= 0) {
			if (spd_kick_exchange(io, kick_mode, kick_at) < 0) {
				ret = 1;
				goto out;
			}
		}
	} else {
		if (usb_sock) {
			fd = spd_usb_sock_get_fd(usb_sock, &usb_sock_fd);
			if (fd < 0) {
				ret = 1;
				goto out;
			}
		}
		if ((kick_at || kick_mode >= 0) && fd < 0) {
			unsigned diag_pid = (pid != 0x4d00) ? pid : 0x4d03;
			int krc;
			spd_usb_open_wait(&io->usb, -1, vid, diag_pid, timeout, wait_sec);
			usb_open = 1;
			krc = spd_kick_exchange(io, kick_mode, kick_at);
			if (krc < 0) {
				ret = 1;
				goto out;
			}
			if (krc == 0) {
				spd_usb_close(&io->usb);
				usb_open = 0;
				spd_usb_open_wait(&io->usb, -1, vid, 0x4d00, timeout,
					wait_sec > 0 ? wait_sec : 10);
				usb_open = 1;
			}
		} else {
			if (usb_sock) {
				if (spd_usb_sock_open(&io->usb, fd, usb_sock_fd, vid, pid, timeout) != 0) {
					ret = 1;
					goto out;
				}
			} else {
				spd_usb_open_wait(&io->usb, fd, vid, pid, timeout, wait_sec);
			}
			usb_open = 1;
			if (kick_at || kick_mode >= 0) {
				if (spd_kick_exchange(io, kick_mode, kick_at) < 0) {
					ret = 1;
					goto out;
				}
			}
		}
		spd_usb_enable_reacquire(&io->usb, self_path);
		if (usb_sock)
			spd_usb_attach_sock(&io->usb, usb_sock_fd);
	}
	SPD_EV("session", "\"usb\":\"%s\"", dry ? "dry" : usb_sock ? "sock" : fd >= 0 ? "fd" : "scan");
	if (reconnect) {
		if (spd_probe_stage(io, line, stage_hint)) {
			ret = 1;
			goto out;
		}
		line = 0;
		if (io->fdl_stage == 2 && !dry && io->storage != SPD_STORAGE_NAND)
			(void)spd_parts_ensure(io);
	}

	for (i = optind; i < argc; ) {
		const char *cmd = argv[i];
		{
			const char *a = spd_cmd_alias(cmd);
			if (a)
				cmd = a;
		}
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopping before '%s'\n", cmd);
			interrupted_stop = 1;
			break;
		}
		if (spd_ev_fd >= 0)
			ev_cmd_next(io, cmd, nfailed);
		spd_cur_argi = i;
		spd_g_argc = argc;
		spd_g_argv = argv;
		if (strcmp(cmd, "ping") == 0) {
			int fdl = 0;
			if (i + 1 < argc && strcmp(argv[i + 1], "--fdl") == 0) {
				fdl = 1;
				i++;
			}
			spd_do_ping(io, line, fdl);
			line = 0;
			i++;
		} else if (strcmp(cmd, "exec_addr") == 0 || strcmp(cmd, "exec_addr2") == 0) {
			uint64_t ea;
			const char *file = NULL;
			int v2 = cmd[9] == '2';
			spd_need(argc, i, 1, "exec_addr");
			ea = spd_parse_size(argv[i + 1]);
			if (ea > 0xffffffffull) {
				fprintf(stderr, "exec_addr does not fit in 32 bits\n");
				ret = 1;
				goto out;
			}
			if (i + 2 < argc && !spd_is_command(argv[i + 2])) {
				file = argv[i + 2];
				i++;
			}
			i += 2;
			if (io->fdl_stage != 0) {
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
				file = spd_find_exec_file_hint(self_path, (uint32_t)ea,
					peek_next_fdl_chip(argc, argv, i));
			if (!file || access(file, R_OK) != 0) {
				fprintf(stderr,
					"exec_addr 0x%x: custom_exec_no_verify_%x.bin not found%s%s\n"
					"  expected next to spdhost in fdl/<soc>/ (or pass FILE).\n"
					"  menu.sh: SPDHOST_EXEC_ADDR=0 disables exec_addr.\n",
					(unsigned)ea, (unsigned)ea,
					file ? ": " : "", file ? file : "");
				ret = 1;
				goto out;
			}
			io->exec_addr = (uint32_t)ea;
			io->exec_file = file;
			io->exec_v2 = v2;
			fprintf(stderr, "exec_addr%s: 0x%08x using %s\n", v2 ? "2" : "",
				io->exec_addr, io->exec_file);
		} else if (strcmp(cmd, "fdl") == 0) {
			spd_need(argc, i, 2, "fdl");
			{
				uint64_t addr = spd_parse_size(argv[i + 2]);
				if (addr > 0xffffffffull) {
					fprintf(stderr, "fdl address does not fit in 32 bits\n");
					ret = 1;
					goto out;
				}
				spd_do_fdl(io, line, argv[i + 1], (uint32_t)addr);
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
			uint32_t addr = 0;
			char err[256];
			spd_need(argc, i, 1, "loadfdl");
			if (spd_parse_loadfdl_addr(argv[i + 1], &addr, err, sizeof(err))) {
				fprintf(stderr, "loadfdl: %s\n", err);
				ret = 1;
				goto out;
			}
			spd_do_fdl(io, line, argv[i + 1], addr);
			if (!step_set && (addr == 0x5500 || addr == 0x65000800) && io->step != 0xf800) {
				io->step = 0xf800;
				if (verbose)
					fprintf(stderr, "step: 0xf800 (FDL1 at 0x%x, like spd_dump highspeed; --step overrides)\n",
						(unsigned)addr);
			}
			line = 0;
			i += 2;
		} else if (strcmp(cmd, "loadexec") == 0 || strcmp(cmd, "loadexec2") == 0) {
			uint32_t ea;
			int v2 = cmd[8] == '2';
			spd_need(argc, i, 1, "loadexec");
			ea = spd_parse_loadexec_addr(argv[i + 1]);
			i += 2;
			if (io->fdl_stage != 0) {
				fprintf(stderr, "loadexec: ignored (only valid before the first fdl); current exec_addr is 0x%x\n",
					(unsigned)io->exec_addr);
				continue;
			}
			io->exec_file = argv[i - 1];
			if (!ea) {
				const char *base = strrchr(argv[i - 1], '/');
				base = base ? base + 1 : argv[i - 1];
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
			spd_need_fdl2(io, "parts");
			if (i + 1 < argc && !spd_is_command(argv[i + 1])) {
				out = argv[i + 1];
				i++;
			}
			if (spd_list_parts(io, out)) {
				ret = 1;
				goto out;
			}
			if (!dry)
				spd_state_save_table(io);
			i++;
		} else if (strcmp(cmd, "read-part") == 0) {
			uint64_t rsize, rnamesz = 0, roff;
			char rnamebuf[40], ralt[40];
			const char *rname = argv[i + 1];
			spd_need(argc, i, 4, "read-part");
			spd_need_fdl2(io, "read-part");
			if (!strcmp(argv[i + 3], "-") || !strcmp(argv[i + 3], "full")) {
				rsize = 0xffffffffu;
			} else {
				rsize = spd_parse_size_ubi(io, argv[i + 3]);
			}
			if (spd_resolve_part(io, rname, rnamebuf, sizeof(rnamebuf), &rnamesz) == 0) {
				rname = rnamebuf;
				if (rsize == 0xffffffffu) {
					uint64_t probed = 0;
					if (strncmp(rname, "splloader", 9))
						probed = spd_check_partition(io, rname, 1,
							spd_active_slot(io));
					rsize = probed ? probed : rnamesz;
				}
			} else if (rsize == 0xffffffffu) {
				uint64_t probed = 0;
				if (!strncmp(rname, "splloader", 9))
					probed = 256u * 1024u;
				else if (io->nparts <= 0)
					probed = spd_check_partition(io, rname, 1, 0);
				if (probed) {
					rsize = probed;
				} else {
					fprintf(stderr, "read-part: no size for '%s' in the live table; "
						"run parts first or give an explicit size\n", rname);
					if (!keep_going) {
						ret = 1;
						goto out;
					}
					nfailed++;
					i += 5;
					continue;
				}
			}
			/* Preserve an explicit non-zero offset on nv1 reads; apply the
			 * spd_dump nv1 -> nv2+512 adjustment only when offset is 0. */
			roff = spd_parse_size(argv[i + 2]);
			if (roff == 0) {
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
			if (spd_userdata_declined(rname, yes)) {
				i += 5;
				continue;
			}
			if (!strcmp(rname, "super"))
				spd_metadata_beside(io, argv[i + 4], spd_active_slot(io));
			if (spd_read_part(io, rname, roff, rsize, argv[i + 4])) {
				if (!keep_going) {
					ret = 1;
					goto out;
				}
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
			uint64_t sz;
			spd_need(argc, i, 1, "check-part");
			spd_need_fdl2(io, cmd);
			if (io->nparts <= 0)
				sz = spd_check_partition(io, argv[i + 1], 0, 0);
			else
				sz = spd_check_part(io, argv[i + 1]);
			printf("%d\n", sz ? 1 : 0);
			if (!sz)
				fprintf(stderr, "check-part: '%s' is not in the live table\n", argv[i + 1]);
			i += 2;
		} else if (strcmp(cmd, "part-size") == 0) {
			uint64_t sz;
			spd_need(argc, i, 1, cmd);
			spd_need_fdl2(io, cmd);
			sz = spd_check_part(io, argv[i + 1]);
			printf("%llu\n", (unsigned long long)sz);
			if (!sz)
				fprintf(stderr, "%s: '%s' is not in the live table\n", cmd, argv[i + 1]);
			i += 2;
		} else if (strcmp(cmd, "print") == 0 || strcmp(cmd, "p") == 0) {
			int k;
			if (io->nparts > 0) {
				printf("  0 %36s     256KB\n", "splloader");
				for (k = 0; k < io->nparts; k++)
					printf("%3d %36s %7lluMB\n", k + 1, io->ptab[k].name,
						(unsigned long long)(io->ptab[k].size >> 20));
			}
			i++;
		} else if (strcmp(cmd, "read-parts") == 0) {
			const char *dir, *xml;
			int named = 0;
			spd_need(argc, i, 1, "read-parts");
			spd_need_fdl2(io, "read-parts");
			xml = argv[i + 1];
			if (i + 2 < argc && !spd_is_command(argv[i + 2])) {
				dir = argv[i + 2];
				named = 1;
				i++;
			} else {
				dir = spd_save_dir && spd_save_dir[0] ? spd_save_dir : ".";
				named = spd_save_dir && spd_save_dir[0] ? 1 : 0;
			}
			if (spd_read_parts(io, xml, dir, named)) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "dump") == 0) {
			spd_need(argc, i, 2, "dump");
			spd_need_fdl2(io, "dump");
			if (spd_dump(io, argv[i + 1], argv[i + 2], yes)) {
				if (!keep_going) {
					ret = 1;
					goto out;
				}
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
			if (nx < 0) {
				ret = 2;
				goto out;
			}
			if (yes) {
				fprintf(stderr, "ops %s: refusing --yes (use --confirm-token, --confirm-plan or the"
					" typed confirm); nothing sent\n", argv[i + 1]);
				ret = 2;
				goto out;
			}
			spd_need_fdl2(io, ma.set_active ? "ops set-active" : "ops misc-reboot");
			if (spd_run_ops_misc(io, &ma, yes)) {
				ret = 1;
				goto out;
			}
			i = nx;
			if (ma.ending)
				break;
		} else if (strcmp(cmd, "ops") == 0) {
			struct spd_ops_dump_args oa;
			int nx = spd_ops_dump_args(argc, argv, i, &oa);
			if (nx < 0) {
				ret = 2;
				goto out;
			}
			spd_need_fdl2(io, "ops dump");
			if (spd_ops_dump(io, &oa, yes)) {
				if (!keep_going) {
					ret = 1;
					goto out;
				}
				nfailed++;
				if (strlen(failed) + 10 < sizeof(failed))
					strcat(failed, " ops:dump");
			}
			i = nx;
		} else if (strcmp(cmd, "misc-backup") == 0) {
			spd_need(argc, i, 1, "misc-backup");
			spd_need_fdl2(io, "misc-backup");
			if (spd_misc_backup(io, argv[i + 1])) {
				ret = 1;
				goto out;
			}
			spd_status_misc_bytes();
			i += 2;
		} else if (strcmp(cmd, "misc-backup-expect") == 0) {
			spd_need(argc, i, 2, "misc-backup-expect");
			spd_need_fdl2(io, "misc-backup-expect");
			if (spd_misc_backup_expect(io, argv[i + 1], argv[i + 2])) {
				ret = 1;
				goto out;
			}
			i += 3;
		} else if (strcmp(cmd, "write-part") == 0 || strcmp(cmd, "write-part-plain") == 0) {
			char key[64];
			int wrc;
			spd_need(argc, i, 2, cmd);
			spd_need_fdl2(io, cmd);
			io->write_no_twin = strcmp(cmd, "write-part-plain") == 0;
			snprintf(key, sizeof(key), "write-%s", argv[i + 1]);
			spd_status_note(key, "started");
			wrc = spd_do_write_part(io, yes, argv[i + 1], argv[i + 2]);
			io->write_no_twin = 0;
			spd_status_note(key, wrc ? "failed" : "ok");
			if (wrc) {
				ret = 1;
				goto out;
			}
			i += 3;
		} else if (strcmp(cmd, "wof") == 0 || strcmp(cmd, "wov") == 0) {
			char img[1200];
			uint8_t val[4];
			const uint8_t *mem;
			size_t len;
			uint64_t off, flen = 0;
			int slot, wov = strcmp(cmd, "wov") == 0;

			spd_need(argc, i, 3, cmd);
			spd_need_fdl2(io, cmd);
			off = spd_parse_size(argv[i + 2]);
			if (wov) {
				unsigned long long v;
				char *end = NULL;
				errno = 0;
				v = (argv[i + 3][0] >= '0' && argv[i + 3][0] <= '9')
					? strtoull(argv[i + 3], &end, 0) : 0;
				if (!end || end == argv[i + 3] || *end || errno || v > 0xffffffffull) {
					fprintf(stderr, "wov: value %s is not a 32-bit number\n", argv[i + 3]);
					ret = 1;
					goto out;
				}
				val[0] = (uint8_t)v;
				val[1] = (uint8_t)(v >> 8);
				val[2] = (uint8_t)(v >> 16);
				val[3] = (uint8_t)(v >> 24);
				mem = val;
				len = 4;
			} else {
				FILE *f;
				if (spd_file_len(argv[i + 3], &flen)) {
					fprintf(stderr, "%s: cannot read %s\n", cmd, argv[i + 3]);
					ret = 1;
					goto out;
				}
				if (flen > 256ull * 1024 * 1024) {
					fprintf(stderr, "%s: %s is %llu bytes; over the 256 MB"
						" in-memory patch limit\n", cmd, argv[i + 3],
						(unsigned long long)flen);
					ret = 1;
					goto out;
				}
				mem = malloc(flen ? (size_t)flen : 1);
				if (!mem) {
					fprintf(stderr, "%s: out of memory for %s\n", cmd, argv[i + 3]);
					ret = 1;
					goto out;
				}
				f = fopen(argv[i + 3], "rb");
				if (!f || (flen && fread((void *)mem, 1, (size_t)flen, f) != flen)) {
					fprintf(stderr, "%s: read %s failed\n", cmd, argv[i + 3]);
					if (f)
						fclose(f);
					free((void *)mem);
					ret = 1;
					goto out;
				}
				fclose(f);
				if (SPD_SRC_CHECK(argv[i + 3], mem, (size_t)flen, cmd)) {
					free((void *)mem);
					ret = 1;
					goto out;
				}
				len = (size_t)flen;
			}
			slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			if (spd_mem_to_part_file(io, argv[i + 1], off, mem, len, spd_save_dir, slot,
				    img, sizeof(img))) {
				if (!wov)
					free((void *)mem);
				ret = 1;
				goto out;
			}
			if (!wov)
				free((void *)mem);
			if (spd_plan_mode && spd_plan_register_file(img)) {
				ret = 1;
				goto out;
			}
			if (spd_do_write_part(io, yes, argv[i + 1], img)) {
				ret = 1;
				goto out;
			}
			i += 4;
		} else if (strcmp(cmd, "firstmode") == 0) {
			char img[1200];
			uint8_t modebuf[4];
			uint64_t mode;
			int slot, saved = io->step, rc;

			spd_need(argc, i, 1, "firstmode");
			spd_need_fdl2(io, "firstmode");
			{
				uint64_t raw = spd_parse_size(argv[i + 1]);
				if (raw > 0xffffffffull - 0x53464D00ull) {
					fprintf(stderr, "firstmode: mode_id + 0x53464D00 does not fit in 32 bits\n");
					ret = 1;
					goto out;
				}
				mode = raw + 0x53464D00ull;
			}
			modebuf[0] = (uint8_t)mode;
			modebuf[1] = (uint8_t)(mode >> 8);
			modebuf[2] = (uint8_t)(mode >> 16);
			modebuf[3] = (uint8_t)(mode >> 24);
			io->step = 0x1000;
			slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			rc = spd_mem_to_part_file(io, "miscdata", 0x2420, modebuf, 4, spd_save_dir, slot,
				img, sizeof(img));
			if (!rc && spd_plan_mode && spd_plan_register_file(img))
				rc = 1;
			if (!rc)
				rc = spd_do_write_part(io, yes, "miscdata", img);
			io->step = saved;
			if (rc) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "path") == 0) {
			if (i + 1 < argc && !spd_is_command(argv[i + 1])) {
				spd_save_dir = argv[i + 1];
				i++;
			}
			fprintf(stderr, "save dir is %s\n", spd_save_dir ? spd_save_dir : ".");
			i++;
		} else if (strcmp(cmd, "keep_charge") == 0) {
			if (i + 1 >= argc || spd_is_command(argv[i + 1])) {
				fprintf(stderr, "keep_charge is %d\n", spd_keep_charge_on());
			} else if (strcmp(argv[i + 1], "0") == 0 || strcmp(argv[i + 1], "1") == 0) {
				spd_keep_charge_opt = argv[i + 1][0] - '0';
				i++;
			} else {
				fprintf(stderr, "keep_charge: want 0 or 1 (got '%s')\n", argv[i + 1]);
				ret = 2;
				goto out;
			}
			i++;
		} else if (strcmp(cmd, "rawdata") == 0) {
			if (i + 1 >= argc || spd_is_command(argv[i + 1])) {
				fprintf(stderr, "rawdata is %d (loader supports %d, flush %u KiB)\n",
					io->rawdata_mode, io->da_rawdata, io->da_flush_size);
			} else if (strcmp(argv[i + 1], "0") == 0 || strcmp(argv[i + 1], "1") == 0 ||
				strcmp(argv[i + 1], "2") == 0) {
				int rmode = argv[i + 1][0] - '0';
				if (rmode > 0)
					spd_need_fdl2(io, "rawdata");
				if (spd_enable_rawdata(io, rmode)) {
					ret = 1;
					goto out;
				}
				i++;
			} else {
				fprintf(stderr, "rawdata: want 0, 1, or 2 (got '%s')\n", argv[i + 1]);
				ret = 2;
				goto out;
			}
			i++;
		} else if (strcmp(cmd, "nand_id") == 0) {
			if (i + 1 >= argc || spd_is_command(argv[i + 1])) {
				fprintf(stderr, "nand_id is 0x%x (info %u/%u/%u)\n",
					io->nand_id, io->nand_info[0], io->nand_info[1], io->nand_info[2]);
			} else {
				char *end = NULL;
				long v;
				errno = 0;
				if (!argv[i + 1][0] || argv[i + 1][0] == '-' || argv[i + 1][0] == '+') {
					fprintf(stderr, "nand_id: bad id '%s' (need 0..0xff)\n", argv[i + 1]);
					ret = 2;
					goto out;
				}
				v = strtol(argv[i + 1], &end, 0);
				if (end == argv[i + 1] || *end || errno || v < 0 || v > 0xff) {
					fprintf(stderr, "nand_id: bad id '%s' (need 0..0xff)\n", argv[i + 1]);
					ret = 2;
					goto out;
				}
				spd_set_nand_id(io, (int)v);
				fprintf(stderr, "nand_id set to 0x%x (info %u/%u/%u)\n",
					io->nand_id, io->nand_info[0], io->nand_info[1], io->nand_info[2]);
				i++;
			}
			i++;
		} else if (strcmp(cmd, "w-force") == 0) {
			int part_slot;
			spd_need(argc, i, 2, "w-force");
			spd_need_fdl2(io, "w-force");
			spd_authorize_write(yes, "w-force", argv[i + 1], NULL, 0);
			part_slot = io->nparts > 0 ? spd_active_slot(io) : 0;
			if (spd_write_force(io, argv[i + 1], argv[i + 2], part_slot) ||
				spd_plan_readback(io, argv[i + 1], part_slot, argv[i + 2])) {
				ret = 1;
				goto out;
			}
			i += 3;
		} else if (strcmp(cmd, "write-parts") == 0 || strcmp(cmd, "write-parts-a") == 0 ||
			strcmp(cmd, "write-parts-b") == 0 || strcmp(cmd, "write-files") == 0) {
			int force = 0, flash = 0;
			spd_need(argc, i, 1, cmd);
			spd_need_fdl2(io, cmd);
			if (!strcmp(cmd, "write-files"))
				flash = 1;
			else if (!strcmp(cmd, "write-parts-a"))
				force = 1;
			else if (!strcmp(cmd, "write-parts-b"))
				force = 2;
			if (spd_run_write_plan(io, yes, argv[i + 1], force, flash)) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "repartition") == 0) {
			spd_need(argc, i, 1, "repartition");
			spd_need_fdl2(io, "repartition");
			if (access(argv[i + 1], R_OK) != 0) {
				fprintf(stderr, "repartition: file does not exist: %s\n", argv[i + 1]);
				ret = 1;
				goto out;
			}
			{
				int moved = 0;
				if (spd_repartition_preview(io, argv[i + 1], &moved)) {
					ret = 1;
					goto out;
				}
				if (moved || spd_plan_mode) {
					char what[96], rkey[48];
					if (moved)
						snprintf(what, sizeof(what), "repartition: %d row(s) move, with their data", moved);
					else
						snprintf(what, sizeof(what), "repartition from %s", argv[i + 1]);
					snprintf(rkey, sizeof(rkey), "repartition %d", i);
					spd_confirm_dangerous(what, rkey);
				} else
					spd_confirm(yes, "repartition from", argv[i + 1]);
			}
			if (spd_repartition_xml(io, argv[i + 1])) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "partition-list") == 0) {
			const char *out = NULL;
			spd_need_fdl2(io, "partition-list");
			if (i + 1 < argc && !spd_is_command(argv[i + 1])) {
				out = argv[i + 1];
				i++;
			}
			if (spd_part_xml(io, out)) {
				ret = 1;
				goto out;
			}
			if (!dry)
				spd_state_save_table(io);
			i++;
		} else if (strcmp(cmd, "set-active") == 0) {
			spd_need(argc, i, 1, "set-active");
			spd_need_fdl2(io, "set-active");
			if ((argv[i + 1][0] != 'a' && argv[i + 1][0] != 'b') || argv[i + 1][1]) {
				fprintf(stderr, "set-active: want a or b\n");
				ret = 1;
				goto out;
			}
			{
				int bcb_kind = -1;
				if (i + 2 < argc && !strcmp(argv[i + 2], "--bcb")) {
					if (i + 3 >= argc || (strcmp(argv[i + 3], "recovery") && strcmp(argv[i + 3], "fastboot"))) {
						fprintf(stderr, "set-active: --bcb wants recovery or fastboot\n");
						ret = 1;
						goto out;
					}
					bcb_kind = !strcmp(argv[i + 3], "fastboot");
				}
				if (spd_set_active_slot(io, yes, argv[i + 1][0], 1, bcb_kind)) {
					ret = 1;
					goto out;
				}
				if (bcb_kind >= 0) {
					if (spd_end_session(io, 0x05)) {
						ret = 1;
						goto out;
					}
					i += 4;
					break;
				}
			}
			i += 2;
		} else if (strcmp(cmd, "erase-part") == 0) {
			char ename[40];
			uint64_t esz = 0;
			int lk;
			spd_need(argc, i, 1, "erase-part");
			spd_need_fdl2(io, "erase-part");
			if (spd_erase_refused(argv[i + 1])) {
				ret = 1;
				goto out;
			}
			lk = spd_resolve_part(io, argv[i + 1], ename, sizeof(ename), &esz);
			if (lk == -2) {
				fprintf(stderr, "erase-part: no partition table in this session; run parts"
					" first. Nothing erased.\n");
				ret = 1;
				goto out;
			}
			if (lk != 0) {
				fprintf(stderr, "erase-part: '%s' is not in the live partition table"
					" (also tried the active slot's _a/_b row). Nothing erased.\n",
					argv[i + 1]);
				ret = 1;
				goto out;
			}
			if (strcmp(ename, argv[i + 1]))
				fprintf(stderr, "erase-part: %s -> %s\n", argv[i + 1], ename);
			if (spd_erase_refused(ename)) {
				ret = 1;
				goto out;
			}
			if (!strcmp(ename, "userdata") || !strcmp(ename, "userdata_a") || !strcmp(ename, "userdata_b")) {
				fprintf(stderr,
					"erase-part: refusing '%s'. Erasing userdata directly leaves recovery nothing to format\n"
					"  (spd_dump's `e userdata` writes the wipe BCB to misc and erases persist instead).\n"
					"  For a factory reset use menu [10] -> [1], or: write-part misc misc/misc-wipe.bin reset\n"
					"  Nothing erased.\n", ename);
				ret = 1;
				goto out;
			}
			spd_confirm(yes, "erase", ename);
			if (spd_erase_part(io, ename)) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "read_flash") == 0) {
			int saved = io->step, rc;
			spd_need(argc, i, 4, "read_flash");
			spd_need_fdl2(io, "read_flash");
			if (!step_set)
				io->step = 1024;
			rc = spd_dump_flash(io, spd_parse_size(argv[i + 1]), spd_parse_size(argv[i + 2]),
				spd_parse_size(argv[i + 3]), argv[i + 4]);
			io->step = saved;
			if (rc) {
				ret = 1;
				goto out;
			}
			i += 5;
		} else if (strcmp(cmd, "read_mem") == 0) {
			int saved = io->step, rc;
			spd_need(argc, i, 3, "read_mem");
			spd_need_fdl2(io, "read_mem");
			if (!step_set)
				io->step = 1024;
			rc = spd_dump_mem(io, spd_parse_size(argv[i + 1]), spd_parse_size(argv[i + 2]), argv[i + 3]);
			io->step = saved;
			if (rc) {
				ret = 1;
				goto out;
			}
			i += 4;
		} else if (strcmp(cmd, "erase_flash") == 0) {
			spd_need(argc, i, 2, "erase_flash");
			spd_need_fdl2(io, "erase_flash");
			spd_confirm(yes, "erase flash at", argv[i + 1]);
			if (spd_erase_flash(io, spd_parse_size(argv[i + 1]), spd_parse_size(argv[i + 2]))) {
				ret = 1;
				goto out;
			}
			i += 3;
		} else if (strcmp(cmd, "verity") == 0) {
			char what[64], vkey[16];
			spd_need(argc, i, 1, "verity");
			spd_need_fdl2(io, "verity");
			if (strcmp(argv[i + 1], "0") != 0 && strcmp(argv[i + 1], "1") != 0) {
				fprintf(stderr, "verity: want 0 (disable) or 1 (enable)\n");
				ret = 1;
				goto out;
			}
			snprintf(what, sizeof(what), "%s verity (vbmeta byte 0x7b)",
				argv[i + 1][0] == '0' ? "disable" : "enable");
			{
				const char *bdir = io->part_xml_dir;
				int extra = 0;
				if (i + 2 < argc && !spd_is_command(argv[i + 2])) {
					bdir = argv[i + 2];
					extra = 1;
				}
				if (argv[i + 1][0] == '0')
					fprintf(stderr, "verity: a patched vbmeta boots only with an UNLOCKED"
						" bootloader (the flags are inside the signed header); a locked one"
						" refuses it. `verity 1` (or the saved original) is the undo.\n");
				snprintf(vkey, sizeof(vkey), "verity %s", argv[i + 1]);
				spd_confirm_dangerous(what, vkey);
				if (spd_verity(io, argv[i + 1][0] == '1', bdir)) {
					ret = 1;
					goto out;
				}
				i += 2 + extra;
			}
		} else if (strcmp(cmd, "frp-reset") == 0) {
			char frpwhat[96];
			const char *fb;
			spd_need(argc, i, 1, "frp-reset");
			spd_need_fdl2(io, "frp-reset");
			fb = spd_frp_base(io);
			if (!fb) {
				spd_frp_base_refused();
				ret = 1;
				goto out;
			}
			snprintf(frpwhat, sizeof(frpwhat), "reset FRP (backup %s, then erase it)", fb);
			spd_confirm_dangerous(frpwhat, "frp-reset");
			if (spd_frp_reset(io, argv[i + 1])) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "danger-erase") == 0) {
			char what[80];
			char dkey[96];
			spd_need(argc, i, 1, "danger-erase");
			spd_need_fdl2(io, "danger-erase");
			snprintf(what, sizeof(what), "erase %s", argv[i + 1]);
			snprintf(dkey, sizeof(dkey), "danger-erase %s", argv[i + 1]);
			spd_confirm_dangerous(what, dkey);
			if (spd_danger_erase(io, argv[i + 1])) {
				ret = 1;
				goto out;
			}
			i += 2;
		} else if (strcmp(cmd, "chip-uid") == 0) {
			spd_need_fdl1(io, "chip-uid");
			if (spd_chip_uid(io)) {
				ret = 1;
				goto out;
			}
			i++;
		} else if (strcmp(cmd, "reboot-recovery") == 0) {
			spd_need_fdl2(io, "reboot-recovery");
			if (spd_do_reboot_bcb(io, yes, 0)) {
				ret = 1;
				goto out;
			}
			i++;
			break;
		} else if (strcmp(cmd, "reboot-fastboot") == 0) {
			spd_need_fdl2(io, "reboot-fastboot");
			if (spd_do_reboot_bcb(io, yes, 1)) {
				ret = 1;
				goto out;
			}
			i++;
			break;
		} else if (strcmp(cmd, "reset") == 0) {
			spd_need_fdl1(io, "reset");
			if (spd_end_session(io, 0x05)) {
				ret = 1;
				goto out;
			}
			i++;
			break;
		} else if (strcmp(cmd, "power-off") == 0 || strcmp(cmd, "poweroff") == 0) {
			spd_need_fdl1(io, "power-off");
			if (spd_end_session(io, 0x17)) {
				ret = 1;
				goto out;
			}
			i++;
			break;
		} else {
			fprintf(stderr, "unknown command: %s\n", cmd);
			ret = 2;
			goto out;
		}
	}
	if (i < argc && !interrupted_stop)
		fprintf(stderr, "note: ignored after reset/power-off/reboot-*: %s ... (the device left FDL2)\n", argv[i]);
	if (spd_ev_fd >= 0) {
		spd_ev_stage(io);
		ev_cmd_close(!interrupted_stop && nfailed == ev_cmd_nfailed);
	}
	if (interrupted_stop)
		ret = 1;
	else if (nfailed) {
		fprintf(stderr, "commands failed (%d):%s\n", nfailed, failed);
		ret = 1;
	}

out:
	if (usb_open)
		spd_usb_close(&io->usb);
	spd_free(io);
	return ret;
}
