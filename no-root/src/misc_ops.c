#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64

#include "cli_priv.h"
#include "events.h"
#include "sha256.h"
#include "util.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

int spd_dump_slot;

/* Whole file into memory (misc images are at most a few MiB). */
uint8_t *spd_load_small_file(const char *path, size_t *len, size_t cap)
{
	FILE *f;
	uint8_t *b;
	size_t n;
	int rerr;
	if (cap == 0 || cap >= SIZE_MAX) {
		fprintf(stderr, "%s: invalid size cap\n", path);
		return NULL;
	}
	f = fopen(path, "rb");
	if (!f) {
		fprintf(stderr, "open %s: %s\n", path, strerror(errno));
		return NULL;
	}
	b = malloc(cap + 1);
	n = b ? fread(b, 1, cap + 1, f) : 0;
	rerr = ferror(f);
	fclose(f);
	if (!b || rerr || n == 0 || n > cap) {
		fprintf(stderr, "%s: %s\n", path, !b ? "out of memory" : rerr ? "read error" : n ? "too large for misc" : "empty");
		free(b);
		return NULL;
	}
	*len = n;
	return b;
}


static int ensure_misc_backup(struct spd *io);

/* Backup misc once per session before any misc write. The file lands in the
 * current directory so a bare reboot-* or write-part misc can be restored. */
static int ensure_misc_backup(struct spd *io)
{
	char path[96];
	time_t now;
	struct tm tm;
	int k, fd = -1;
	if (spd_misc_guard_armed())
		return 0;
	now = time(NULL);
	if (!localtime_r(&now, &tm))
		return -1;
	for (k = 0; k < 100; k++) {
		if (k)
			snprintf(path, sizeof(path), "misc-before-%04d%02d%02d-%02d%02d%02d-%d.img",
				tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday,
				tm.tm_hour, tm.tm_min, tm.tm_sec, k);
		else
			snprintf(path, sizeof(path), "misc-before-%04d%02d%02d-%02d%02d%02d.img",
				tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday,
				tm.tm_hour, tm.tm_min, tm.tm_sec);
		fd = open(path, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644);
		if (fd >= 0 || errno != EEXIST)
			break;
	}
	if (fd < 0) {
		fprintf(stderr, "misc: cannot create backup file %s: %s\n", path, strerror(errno));
		return -1;
	}
	close(fd);
	fprintf(stderr, "misc: reading the partition into %s before writing\n", path);
	if (spd_misc_backup(io, path)) {
		unlink(path);
		return -1;
	}
	return 0;
}

int spd_have_part(struct spd *io, const char *name)
{
	return spd_find_part(io, name) >= 0;
}

/* SPDHOST_STATUS_FILE=PATH: one "key=value" line per result the menu reports
 * on its own (misc-verify, then the ending), appended as they happen, so a
 * misc that verified is not reported as failed when only the reset ack was
 * lost, and the other way round. */
static char last_misc_verify[16], last_ending[16]; /* P0-8: for the ops result */
void spd_status_note(const char *key, const char *val)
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
void spd_status_misc_bytes(void)
{
	size_t n = 0;
	char v[32];
	spd_misc_guard_image(&n);
	snprintf(v, sizeof(v), "%zu", n);
	spd_status_note("misc-bytes", v);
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
		spd_status_note("misc-verify", "not-reached");
	} else if (spd_misc_verify(io, img, full)) {
		fprintf(stderr, "misc read-back mismatch (misc-verify FAILED): NOT resetting. Restore misc from the backup.\n");
		spd_status_note("misc-verify", "failed");
		rc = -1;
	} else {
		spd_status_note("misc-verify", "ok");
	}
	free(img);
	return rc ? -1 : 0;
}

/* H1: the last frame of a session (NORMAL_RESET 0x05, POWER_OFF 0x17). A
 * loader that resets at once often drops off the bus before its ACK gets out;
 * libusb then answers the read with NO_DEVICE or IO. Once the frame WAS sent,
 * that is what a reset looks like, so it counts as success. A timeout (device
 * still there, no answer) or a frame that never went out stays a failure. */
int spd_end_session(struct spd *io, unsigned type)
{
	const char *what = type == 0x17 ? "power-off" : "reset";
	int n;
	spd_encode(io, type, NULL, 0);
	if (spd_send(io) < 0) {
		fprintf(stderr, "%s: FAILED: the frame was not sent\n", what);
		spd_status_note(what, "not-sent");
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
			spd_status_note(what, "usb-error");
			return -1;
		}
		if (io->usb.gone) {
			fprintf(stderr, "%s: device left the bus on %s (expected)\n", what,
				type == 0x17 ? "power-off" : "reset");
			spd_status_note(what, "left-bus");
			return 0;
		}
		fprintf(stderr, "%s: FAILED: USB error waiting for the ack\n", what);
		spd_status_note(what, "usb-error");
		return -1;
	}
	if (n == 0) {
		fprintf(stderr, "%s: FAILED: timeout waiting for the ack (the device is still on the bus)\n", what);
		spd_status_note(what, "timeout");
		return -1;
	}
	if (spd_type(io) != 0x80) { /* BSL_REP_ACK */
		fprintf(stderr, "%s: FAILED: reply 0x%04x instead of an ack\n", what, spd_type(io));
		spd_status_note(what, "nack");
		return -1;
	}
	fprintf(stderr, "%s: acknowledged\n", what);
	spd_status_note(what, "ack");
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
		if (!spd_have_part(io, name)) {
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

void spd_build_bcb(uint8_t buf[SPD_MISC_BCB_LEN], int kind)
{
	memset(buf, 0, SPD_MISC_BCB_LEN);
	memcpy(buf, "boot-recovery", 13);
	if (kind == 1)
		memcpy(buf + 0x40, "recovery\n--fastboot\n", 20);
	else if (kind == 2)
		memcpy(buf + 0x40, "recovery\n--wipe_data\n", 21);
}

/* kind: 0 = recovery only, 1 = recovery + --fastboot, 2 = recovery + --wipe_data
 * (matches misc-wipe.bin byte-for-byte; gated as DANGEROUS). The token/plan (and
 * the typed confirm) cover the 2048 BCB bytes; what goes on the wire is the
 * whole misc with those bytes at 0 (misc_rmw_write). */
int spd_do_reboot_bcb(struct spd *io, int yes, int kind)
{
	uint8_t buf[SPD_MISC_BCB_LEN];
	const char *label = kind == 2 ? "misc (wipe-userdata)" :
		kind == 1 ? "misc (reboot-fastboot)" : "misc (reboot-recovery)";

	_Static_assert(sizeof(buf) == 0x800, "misc BCB must be exactly 2048 bytes");
	spd_build_bcb(buf, kind);
	if (kind == 2) {
		if (spd_plan_mode)
			spd_plan_gate(2, "wipe-userdata via", "misc", buf, sizeof(buf));
		else
			spd_confirm_dangerous("wipe userdata via misc", "misc-wipe");
	} else {
		spd_authorize_write(yes, kind ? "reboot-fastboot via" : "reboot-recovery via", "misc", buf, sizeof(buf));
	}
	warn_boot_images(io, spd_active_slot(io));
	if (misc_rmw_write(io, buf, sizeof(buf), 0, label))
		return -1;
	return spd_end_session(io, 0x05); /* BSL_CMD_NORMAL_RESET */
}

/* 2048-byte BCB or a full-partition misc image. Backup, write, read back.
 * A BCB is spliced into the current misc and the whole partition is written
 * (H3); a full image is written as it is.
 * gate=0 means the caller already confirmed this session (write-parts). */
int spd_write_misc_image(struct spd *io, int yes, const char *path, int gate)
{
	size_t n = 0;
	uint64_t full = spd_misc_size(io);
	uint8_t *w = spd_load_small_file(path, &n, (size_t)full);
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
		spd_authorize_write(yes, "write", "misc", w, n);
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
		spd_status_note("misc-verify", "not-reached");
		free(w);
		return -1;
	}
	if (spd_misc_verify(io, w, n)) {
		free(w);
		fprintf(stderr, "misc read-back mismatch: stopping (no reset). Restore misc from the backup.\n");
		spd_status_note("misc-verify", "failed");
		return -1;
	}
	spd_status_note("misc-verify", "ok");
	free(w);
	return 0;
}

/* What `set-active` asks --confirm-token to cover: the patch, not the image.
 * "spdhost-set-active <a|b> <sha256 of the 2048-byte BCB | none>\n"; the token
 * is the sha256 of that line. The image around the patch is whatever misc
 * holds when the session reads it, so a token over the image could only come
 * from an earlier session's read -- which is the race this replaces. */
void spd_set_active_desc(char which, int bcb_kind, char *out, size_t cap)
{
	char h[65];
	if (bcb_kind >= 0) {
		uint8_t buf[SPD_MISC_BCB_LEN];
		spd_build_bcb(buf, bcb_kind);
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
int spd_set_active_slot(struct spd *io, int yes, char which, int gate, int bcb_kind)
{
	uint64_t full;
	uint8_t bcb[SPD_MISC_BCB_LEN];
	int slot = which == 'a' ? 1 : 2;
	if (which != 'a' && which != 'b') {
		fprintf(stderr, "set-active: want a or b\n");
		return -1;
	}
	if (io->nparts <= 0 || !spd_have_part(io, "misc")) {
		fprintf(stderr, "set-active: run parts first (misc must be in the table)\n");
		return -1;
	}
	/* M6: the test select_ab trusts -- a phone without both uboot copies is
	 * not A/B, and its bootloader never reads the slot block. */
	if (!spd_have_part(io, "uboot_a") || !spd_have_part(io, "uboot_b")) {
		fprintf(stderr, "set-active: refusing: the table has no uboot_a/uboot_b, so this phone is not A/B; nothing written\n");
		return -1;
	}
	full = spd_misc_size(io);
	if (full < 0x820 || full > (uint64_t)SIZE_MAX) {
		fprintf(stderr, "set-active: misc size %llu is not usable\n", (unsigned long long)full);
		return -1;
	}
	if (spd_have_part(io, "super"))
		fprintf(stderr,
			"set-active: note: this phone has a dynamic 'super' partition; slot %c's system/vendor "
			"may be EMPTY if it was never updated (OTA/flash on that slot), and a normal boot on it fails\n",
			which);
	if (gate) {
		char desc[128];
		spd_set_active_desc(which, bcb_kind, desc, sizeof(desc));
		fprintf(stderr, "set-active: authorizing the patch: %s", desc);
		spd_authorize_write(yes, "set-active", "misc", (const uint8_t *)desc, strlen(desc));
	}
	if (bcb_kind >= 0) {
		spd_build_bcb(bcb, bcb_kind);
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
int spd_misc_backup_expect(struct spd *io, const char *out, const char *want)
{
	char got[65];
	size_t n = 0;
	const uint8_t *b;
	if (!spd_is_hex64(want)) {
		fprintf(stderr, "misc-backup-expect: want a 64-digit lowercase sha256\n");
		return 1;
	}
	if (spd_misc_backup(io, out))
		return -1;
	spd_status_misc_bytes();
	/* Hash the already-verified backup buffer directly (avoids a second USB
	 * size probe on unverified tables and a second disk read). */
	b = spd_misc_guard_image(&n);
	if (!b || n == 0)
		return 1;
	sha256_hex(b, n, got);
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
int spd_run_ops_misc(struct spd *io, const struct spd_ops_misc_args *a, int yes)
{
	const char *op = a->set_active ? "set-active" : "misc-reboot";
	const char *target = a->set_active ? (a->which == 'a' ? "a" : "b") :
		a->bcb == 2 ? "wipe" : a->bcb ? "fastboot" : "recovery";
	char path[1200], rel[256], hex[65] = "", qd[1100], qr[300];
	uint64_t bytes = 0;
	int rc;
	last_misc_verify[0] = last_ending[0] = 0;
	if (io->nparts <= 0 || !spd_have_part(io, "misc")) {
		fprintf(stderr, "ops %s: run parts first (misc must be in the live table); nothing written\n", op);
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"refused\",\"why\":\"no-table\"", op, target);
		return 1;
	}
	if (a->set_active && (!spd_have_part(io, "uboot_a") || !spd_have_part(io, "uboot_b"))) {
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
	spd_status_note("misc-backup", rel);
	rc = a->expect ? spd_misc_backup_expect(io, path, a->expect) : spd_misc_backup(io, path);
	if (!a->expect && !rc)
		spd_status_misc_bytes();
	if (rc < 0) {
		/* The read-back of this run's own new file failed: no write was
		 * reached, and this file is not a copy of anything. */
		unlink(path);
		spd_status_note("misc-backup-state", "removed");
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
		spd_status_note("misc-backup-state", "kept");
		SPD_EV("op", "\"op\":\"%s\",\"target\":\"%s\",\"state\":\"failed\",\"why\":\"sha256sums\","
			"\"backup\":%s,\"backup_state\":\"kept\"", op, target, spd_ev_q(rel, qr, sizeof(qr)));
		return 1;
	}
	spd_status_note("misc-backup-sha256", hex);
	spd_status_note("misc-backup-state", "kept");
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
		rc = spd_set_active_slot(io, yes, a->which, 1, a->bcb);
		if (!rc && a->ending)
			rc = spd_end_session(io, a->ending);
	} else {
		rc = spd_do_reboot_bcb(io, yes, a->bcb);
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
