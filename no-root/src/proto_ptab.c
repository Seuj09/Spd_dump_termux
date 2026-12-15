#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#include "proto_priv.h"

#include <errno.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

void spd_slot_forget(struct spd *io)
{
	io->slot_known = 0;
	io->slot_bcb = -1;
	io->slot_abc_valid = 0;
}

void spd_slot_set(struct spd *io, int slot)
{
	io->slot = slot;
	io->slot_known = 1;
}

/* AOSP bootloader_control (spd_dump common.h:177-192, packed): slot_suffix[4],
 * magic, version, then nb_slot:3 | recovery_tries:3 | merge_status:3, then
 * slot_metadata slot_info[4] of 2 bytes each -- priority:4, tries_remaining:3,
 * successful_boot:1. ABC is those 32 bytes, already sliced at misc+0x800.
 * AB_COMPARE_SLOTS(slot_info[1], slot_info[0]) < 0 means slot b (common.c:2011):
 * higher priority wins, then the one that booted successfully, then the one with
 * more tries left. Returns 1/2, or 0 when the device is not A/B. */
int spd_slot_from_bytes(const uint8_t *abc, int have_uboot_a)
{
	int nb, p0, p1, ok0, ok1, t0, t1, d;

	nb = abc[9] & 7;
	if (nb != 2)
		return 0;
	p0 = abc[12] & 15; t0 = (abc[12] >> 4) & 7; ok0 = abc[12] >> 7;
	p1 = abc[14] & 15; t1 = (abc[14] >> 4) & 7; ok1 = abc[14] >> 7;
	if (p1 != p0) d = p0 - p1;
	else if (ok1 != ok0) d = ok0 - ok1;
	else d = t0 - t1;
	if (!have_uboot_a)
		return 0; /* spd_dump: no uboot_a means not really A/B */
	return d < 0 ? 2 : 1;
}

/* spd_dump partition_list() applies this while it walks the table it just read
 * (common.c:1046-1049 on the GPT path, 1131-1134 on the SPRD one): when
 * select_ab() came back 0, the first row whose name ends in "_a" means the
 * device is A/B after all and slot A is the one in use. Without it a table
 * naming boot_a/boot_b reads as "not A/B" and the dump stops preferring the
 * slot-A rows the way the reference's does. */
int spd_slot_from_table(const struct spd *io)
{
	int i;
	for (i = 0; i < io->nparts; i++) {
		size_t l = strlen(io->ptab[i].name);
		if (l > 2 && !strcmp(io->ptab[i].name + l - 2, "_a"))
			return 1;
	}
	return 0;
}

/* spd_dump select_ab() (common.c:1988): read the 32-byte bootloader_control at
 * misc+0x800 and ask the device which slot it is running. A refused READ_START,
 * a reply that is not a read, or an nb_slot that is not 2 all mean "not A/B";
 * so does a phone that kept no uboot_a, which the reference checks with a real
 * partition probe. Leaves io->slot_bcb set (the reference's `selected_ab`).
 *
 * This is the read the reference puts on the wire at the FDL2 stage, before the
 * table, so it is also where ours goes -- see fetch_ptab(). */
static int select_ab(struct spd *io)
{
	uint8_t req[8], abc[32];
	const uint8_t *p;
	unsigned plen = 0;
	int have_abc = 0, slot;

	spd_select_part(io, "misc", 0x820, BSL_CMD_READ_START);
	if (spd_wait_ack(io, 1)) {
		spd_read_end(io);
		io->slot_bcb = 0;
		return 0;
	}
	wr32le(req, 0x20);
	wr32le(req + 4, 0x800);
	spd_encode(io, BSL_CMD_READ_MIDST, req, 8);
	if (spd_send(io) < 0)
		spd_die("send failed while reading the active slot");
	{
		int got = spd_recv(io, io->usb.timeout_ms);
		if (got == 0)
			spd_die("timeout reached");
		if (got < 0)
			spd_die("device reset while reading the active slot");
	}
	if (spd_type(io) == BSL_REP_READ_FLASH) {
		p = spd_payload(io, &plen);
		/* The reference copies the reply into its bootloader_control without
		 * looking at the length. Ours needs the 20 bytes it reads -- short of
		 * those, "not A/B" is the only honest answer. */
		if (plen >= 20) {
			memset(abc, 0, sizeof(abc));
			memcpy(abc, p, plen < sizeof(abc) ? plen : sizeof(abc));
			have_abc = 1;
		}
	}
	spd_read_end(io);
	if (!have_abc) {
		io->slot_bcb = 0;
		return 0;
	}
	memcpy(io->slot_abc, abc, sizeof(abc));
	io->slot_abc_valid = 1;
	slot = spd_slot_from_bytes(abc, 1);
	/* common.c:2014: a device that cannot find uboot_a is not A/B, whatever the
	 * block says. check_partition() is the reference's own probe -- and the two
	 * frames it adds here are frames the reference sends too. */
	if (slot > 0 && spd_check_partition(io, "uboot_a", 0, slot) == 0)
		slot = 0;
	io->slot_bcb = slot;
	return slot;
}


/* The XML body spd_dump writes and reads back: one row per table entry, the
 * size in MiB, and the last row as 0xffffffff ("take the rest", which is what a
 * table ends with). `partition-list` writes this to the file the user names and
 * the automatic copy below writes the same bytes, so either one can be edited
 * and handed to `repartition`.
 *
 * MiB is not an assumption about the wire unit, it is the format: spd_dump
 * writes this file with a fixed `size >> 20` and reads it back with
 * `size << 20` (common.c scan_xml_partitions), writing the same number into
 * the device table unconverted. The wire unit is whatever fetch_ptab's divisor
 * found -- KiB on an eMMC whose rows are all >= 1 MiB -- so `>> ptab_shift`
 * here is NOT the same number: on a divisor-10 table it writes every row 1024x
 * too large, and feeding that back would claim a 5 GiB super was 5 TiB. The
 * divisor normalises the READ; the XML is MiB either way. */
static void xml_body(FILE *fo, const struct spd *io, unsigned count)
{
	unsigned i;

	fprintf(fo, "<Partitions>\n");
	for (i = 0; i < count; i++) {
		fprintf(fo, "    <Partition id=\"%s\" size=\"", io->ptab[i].name);
		if (i + 1 == count)
			fprintf(fo, "0x%x\"/>\n", ~0u);
		else
			fprintf(fo, "%llu\"/>\n", (unsigned long long)(io->ptab[i].size >> 20));
	}
	/* No trailing newline: the reference's own partition_list CLI writes the
	 * closing tag bare (spd_dump.c ~1047), and its repartition reads either.
	 * Byte-identical output is easier to assert. */
	fprintf(fo, "</Partitions>");
}

/* spd_dump leaves partition_<unixtime>.xml (spd_dump.c:191) wherever it runs,
 * on every session that reads the table, so a user always has the file a
 * repartition edit is made from. spdhost writes the same file into
 * io->part_xml_dir -- the menu points that at the dump folder, so it lands
 * beside the dumps instead of in whatever directory the tool was started in.
 *
 * One name per process, as the reference picks its name once at startup: a
 * session that reads the table twice (parts, then partition-list) rewrites its
 * own copy rather than leaving two files. A failure is a warning and nothing
 * more -- the file is a convenience, and losing it must not cost the dump or
 * the write the user actually asked for. */
static void part_xml_auto(struct spd *io, unsigned count)
{
	static char path[512];
	static int named, warned, mib_warned;
	FILE *fo;

	if (!io->part_xml_dir || !io->part_xml_dir[0])
		return;
	if (!named) {
		int n;

		named = 1;
		n = snprintf(path, sizeof(path), "%s/partition_%lld.xml",
			io->part_xml_dir, (long long)time(NULL));
		if (n < 0 || (size_t)n >= sizeof(path)) {
			fprintf(stderr, "auto partition xml: %s/partition_<time>.xml is too long;"
				" skipped (the session continues)\n", io->part_xml_dir);
			path[0] = 0;
			return;
		}
	}
	if (!path[0])
		return;
	if (mib_warned)
		return;
	if (spd_ptab_mib_unsafe(io, count, "auto partition xml")) {
		mib_warned = 1;
		fprintf(stderr, "auto partition xml: %s not written; an XML of this table would"
			" round the rows above (the session continues)\n", path);
		return;
	}
	fo = fopen(path, "w");
	if (!fo) {
		if (!warned++)
			fprintf(stderr, "auto partition xml: open %s: %s (the session continues)\n",
				path, strerror(errno));
		return;
	}
	xml_body(fo, io, count);
	{
		int fbad = ferror(fo);
		if (fclose(fo) != 0 || fbad) {
			if (!warned++)
				fprintf(stderr, "auto partition xml: write %s: %s (the session continues)\n",
					path, strerror(errno));
			remove(path);
			return;
		}
	}
	fprintf(stderr, "partition xml: %s (%u entries)\n", path, count);
	if (!io->ptab_from_xml && !io->ptab_backup[0])
		snprintf(io->ptab_backup, sizeof(io->ptab_backup), "%s", path);
}

/* The device's raw table packet, as "sprdpart.bin" in the dump folder (or the
 * cwd when none was named, which is where the reference's savepath points). A
 * failure is a warning: the XML and the in-memory table are what the command
 * the user asked for actually needs. */
static void save_raw_ptab(const struct spd *io, const uint8_t *p, unsigned count)
{
	char path[1200];
	FILE *fo;
	int n;

	n = snprintf(path, sizeof(path), "%s/sprdpart.bin",
		io->part_xml_dir && io->part_xml_dir[0] ? io->part_xml_dir : ".");
	if (n <= 0 || (size_t)n >= sizeof(path)) {
		fprintf(stderr, "partition-list: sprdpart.bin path is too long; skipped\n");
		return;
	}
	fo = fopen(path, "wb");
	if (!fo) {
		fprintf(stderr, "partition-list: create %s: %s (the session continues)\n",
			path, strerror(errno));
		return;
	}
	{
		size_t want = (size_t)count * 0x4c;
		int wbad = fwrite(p, 1, want, fo) != want;
		if (fclose(fo) != 0 || wbad) {
			fprintf(stderr, "partition-list: create %s failed (the session continues)\n", path);
			remove(path);
			return;
		}
	}
	fprintf(stderr, "partition-list: sprd partition list packet saved to %s\n", path);
}

/* ---------------------------------------------------------------- *
 * The standard-GPT half of spd_dump partition_list() (common.c:1075-1078
 * and gpt_info, common.c:976-1061).
 *
 * Before it asks for the SPRD packet, the reference reads the first 32 KiB of
 * the `user_partition` partition and looks for an EFI header in it. A phone
 * whose storage was laid out with a generic GPT -- one that was reflashed with
 * a standard table, or whose vendor kept the Google layout -- answers here and
 * has no SPRD packet at all, so this is the only way its table is ever read.
 * A phone with an SPRD table (the usual case) refuses the read, pgpt.bin is
 * removed, and the packet read below runs exactly as it did before.
 */

#define GPT_PROBE_BYTES (32u * 1024u)  /* spd_dump: 32*1024 at step 4096 */
#define GPT_PROBE_STEP 4096u
#define GPT_SECTOR_SIZE 512u           /* common.c:973 */
#define GPT_MAX_SECTORS 32u            /* common.c:974 */
#define GPT_ENTRY_BYTES 128u           /* sizeof(efi_entry), packed */
#define GPT_ENTRY_CAP 4096u            /* allocation guard; see below */

static void part_dir_path(const struct spd *io, const char *name, char *out, size_t cap)
{
	int n = snprintf(out, cap, "%s/%s",
		io->part_xml_dir && io->part_xml_dir[0] ? io->part_xml_dir : ".", name);
	if (n <= 0 || (size_t)n >= cap)
		out[0] = 0;
}

/* The `user_partition` read and the GPT parse. 0 = the table came from a
 * standard GPT (io->ptab filled, io->nparts set, pgpt.bin kept, the XML
 * written), -1 = fall back to the SPRD packet (pgpt.bin removed if it was
 * made). Everything it does on -1 is what the reference does on gpt_failed. */
static int gpt_probe(struct spd *io)
{
	char path[1200];
	uint8_t sec[GPT_SECTOR_SIZE];
	uint64_t entry_lba, real_sector;
	int sector_index = -1, nent, entsz, n, i, storage;
	FILE *fi;

	part_dir_path(io, "pgpt.bin", path, sizeof(path));
	if (!path[0]) {
		fprintf(stderr, "partition-list: pgpt.bin path is too long; skipped\n");
		return -1;
	}
	io->step = (int)GPT_PROBE_STEP;
	if (spd_read_part_q(io, "user_partition", 0, GPT_PROBE_BYTES, path, NULL, 1) != 0) {
		remove(path);
		return -1;
	}
	/* spd_dump: `if (32 * 1024 == size) gpt_failed = gpt_info(...)`. A short
	 * read is not a table, and the file it left is not useful either. */
	fi = fopen(path, "rb");
	if (!fi) {
		fprintf(stderr, "partition-list: open %s: %s\n", path, strerror(errno));
		return -1;
	}
	for (i = 0; i < (int)GPT_MAX_SECTORS; i++) {
		if (fread(sec, 1, sizeof(sec), fi) != sizeof(sec))
			break;
		if (!memcmp(sec, "EFI PART", 8)) {
			sector_index = i;
			break;
		}
	}
	if (sector_index < 0) {
		fclose(fi);
		remove(path); /* gpt_failed: the reference removes pgpt.bin too */
		return -1;
	}
	/* common.c:1007: the header at LBA 1 means 512-byte sectors and eMMC; found
	 * anywhere else (a 4 KiB-sector disk puts it at index 8) means UFS. */
	real_sector = (uint64_t)GPT_SECTOR_SIZE * (uint64_t)sector_index;
	storage = (sector_index == 1) ? SPD_STORAGE_EMMC : SPD_STORAGE_UFS;
	if (real_sector == 0) {
		/* A header at offset 0: the reference divides by it and reads the
		 * garbage at offset 0 as the entry array. Nothing sane to do with it. */
		fprintf(stderr, "partition-list: GPT header at sector 0; not a usable table\n");
		fclose(fi);
		remove(path);
		return -1;
	}
	entry_lba = rd64le(sec + 72);
	nent = (int)rd32le(sec + 80);
	entsz = (int)rd32le(sec + 84);
	if (nent <= 0 || entsz != (int)GPT_ENTRY_BYTES) {
		fprintf(stderr, "partition-list: GPT says %d entries of %d bytes; not a usable table\n",
			nent, entsz);
		fclose(fi);
		remove(path);
		return -1;
	}
	if ((uint32_t)nent > GPT_ENTRY_CAP)
		nent = (int)GPT_ENTRY_CAP;
	/* The reference allocates nent * sizeof(efi_entry) and reads that much,
	 * then walks whatever the short read left behind. Ours reads only what the
	 * 32 KiB probe actually holds -- the entry array cannot be longer than the
	 * buffer it was dumped into. */
	{
		uint64_t off = entry_lba > GPT_PROBE_BYTES / real_sector ? GPT_PROBE_BYTES : entry_lba * real_sector;
		uint64_t avail = off < GPT_PROBE_BYTES ? GPT_PROBE_BYTES - off : 0;
		uint64_t fits = avail / GPT_ENTRY_BYTES;
		if ((uint64_t)nent > fits) {
			fprintf(stderr, "partition-list: GPT entry array is %llu bytes past the %u-byte probe;"
				" reading %llu entries\n", (unsigned long long)((uint64_t)nent * GPT_ENTRY_BYTES),
				GPT_PROBE_BYTES, (unsigned long long)fits);
			nent = (int)fits;
		}
		if (nent <= 0) {
			fclose(fi);
			remove(path);
			return -1;
		}
		if (fseeko(fi, (off_t)off, SEEK_SET) != 0) {
			fprintf(stderr, "partition-list: seek %s: %s\n", path, strerror(errno));
			fclose(fi);
			remove(path);
			return -1;
		}
	}
	{
		uint8_t *rec = calloc((size_t)nent, GPT_ENTRY_BYTES);
		if (!rec)
			spd_die("out of memory");
		if (fread(rec, GPT_ENTRY_BYTES, (size_t)nent, fi) != (size_t)nent) {
			fprintf(stderr, "partition-list: short read of the GPT entry array\n");
			free(rec);
			fclose(fi);
			remove(path);
			return -1;
		}
		/* spd_dump stops at the first entry whose LBA range is empty and calls
		 * that the count (common.c:1029-1033); a full table with no empty entry
		 * leaves its n at 0, which reads as "no table". Ours takes all nent
		 * then, which is the only reading that keeps the rows. */
		n = nent;
		for (i = 0; i < nent; i++) {
			const uint8_t *e = rec + (size_t)i * GPT_ENTRY_BYTES;
			if (rd64le(e + 32) == 0 && rd64le(e + 40) == 0) {
				n = i;
				break;
			}
		}
		free(io->ptab);
		io->ptab = calloc(n ? (size_t)n : 1, sizeof(*io->ptab));
		if (!io->ptab)
			spd_die("out of memory");
		io->nparts = n;
		for (i = 0; i < n; i++) {
			/* sizeof(efi_entry) == 128: type GUID 0..15, unique GUID 16..31,
			 * starting_lba 32, ending_lba 40, attributes 48, then the
			 * partition_name as 36 UTF-16LE wchars at 56 (72 bytes, to the end
			 * of the record). gpt_info() reads it through
			 * `entry.partition_name` (common.c:1037); reading it from 0 -- the
			 * type GUID, which a real table always fills with a nonzero GUID --
			 * gave every row an empty or mojibake name. */
			const uint8_t *e = rec + (size_t)i * GPT_ENTRY_BYTES;
			uint64_t start = rd64le(e + 32), end = rd64le(e + 40);
			unsigned k;
			for (k = 0; k < 35 && e[56 + k * 2]; k++)
				io->ptab[i].name[k] = (char)e[56 + k * 2];
			io->ptab[i].name[k] = 0;
			if (end >= start && (end - start) < UINT64_MAX / real_sector)
				io->ptab[i].size = (end - start + 1) * real_sector;
			else
				io->ptab[i].size = 0;
		}
		free(rec);
	}
	fclose(fi);
	io->storage = storage;
	/* Sizes here are bytes already, and the XML is MiB whichever path wrote it
	 * (xml_body fixes the shift at 20), so the read shift is 20 for the same
	 * reason the repartition echo's is. */
	io->ptab_shift = 20;
	io->ptab_unit_bad = 0;
	io->ptab_unit_fixed = 0;
	fprintf(stderr, "parts: %d entries from the standard GPT (%llu-byte sectors)\n",
		io->nparts, (unsigned long long)real_sector);
	fprintf(stderr, "Storage is %s\n", storage == SPD_STORAGE_EMMC ? "emmc" : "ufs");
	/* The reference's partition_list: gpt_info succeeded, but a count of 0
	 * makes it drop the table and refuse to read the packet either. */
	if (io->nparts == 0)
		return 1;
	fprintf(stderr, "partition-list: standard gpt table saved to %s\n", path);
	fprintf(stderr, "partition-list: skip saving sprd partition list packet\n");
	part_xml_auto(io, (unsigned)io->nparts);
	return 0;
}

/* Ask the device for its partition table and rebuild io->ptab from it.
 * 0 = ok, -1 = refused or malformed. The one place the fetch lives: `parts`
 * prints it as text and `partition-list` writes it as the XML `repartition`
 * reads back.
 *
 * The device is asked ONCE per session, as in the reference: every caller there
 * is guarded by `if (gpt_failed == 1)` (spd_dump.c:755, 954, 1034, 1603) and a
 * successful read clears it, so a second `parts` or `partition-list` re-prints
 * the table already in io->ptab instead of putting a second READ_PARTITION on
 * the wire. A refusal latches the same way (gpt_failed = -1), which is why
 * io->ptab_state is a tri-state rather than a flag. */
static int fetch_ptab(struct spd *io)
{
	unsigned t, plen = 0, i;
	const uint8_t *p;
	int gpt;

	if (io->ptab_state != 1)
		return io->ptab_state < 0 ? -1 : 0;
	/* spd_dump partition_list() (common.c:1071-1078), in its own order: the
	 * active slot is asked of the DEVICE once per session, then the GPT probe,
	 * and only then the SPRD packet. `if (selected_ab < 0)` is the reference's
	 * own latch -- a second table read in one session sends neither the misc
	 * read nor the uboot_a probe again. */
	if (io->slot_bcb < 0)
		spd_slot_set(io, select_ab(io));
	{
		int step = io->step;
		gpt = gpt_probe(io);
		io->step = step;
	}
	if (gpt == 0) {
		/* A standard GPT answered. There is no SPRD packet to save, and the
		 * XML is already written -- both as the reference does it. */
		if (io->slot_bcb == 0)
			spd_slot_set(io, spd_slot_from_table(io));
		io->ptab_state = 0;
		return 0;
	}
	if (gpt > 0) {
		/* gpt_info() parsed a table with no rows at all: the reference calls
		 * that "no table" (partition_list returns NULL) rather than falling
		 * back to the packet. */
		fprintf(stderr, "partition table: the standard GPT has no entries\n");
		io->ptab_state = -1;
		return -1;
	}
	spd_encode(io, BSL_CMD_READ_PARTITION, NULL, 0);
	if (spd_send(io) < 0)
		spd_die("send failed");
	{
		int got = spd_recv(io, io->usb.timeout_ms);
		if (got == 0)
			spd_die("timeout waiting for partition table");
		if (got < 0)
			spd_die("device reset while reading the partition table");
	}
	t = spd_type(io);
	if (t != BSL_REP_READ_PARTITION) {
		fprintf(stderr, "partition response 0x%04x\n", t);
		io->ptab_state = -1; /* common.c:1088 gpt_failed = -1 */
		return -1;
	}
	p = spd_payload(io, &plen);
	if (plen % 0x4c) {
		fprintf(stderr, "partition table length %u is not a multiple of 0x4c\n", plen);
		io->ptab_state = -1; /* common.c:1095 gpt_failed = -1 */
		return -1;
	}
	/* spd_dump partition_list() (common.c ~1109-1124): divisor starts at 10
	 * and drops while any entry >> divisor is 0; bytes = units << (20 -
	 * divisor). spd_dump would loop forever on a 0-size entry; skip those. */
	uint8_t *raw_copy = NULL;
	if (plen > 0) {
		raw_copy = malloc(plen);
		if (!raw_copy)
			spd_die("out of memory");
		memcpy(raw_copy, p, plen);
		p = raw_copy;
	}
	{
		int divisor = 10;
		unsigned n = plen / 0x4c;
		free(io->ptab);
		io->ptab = calloc(n ? n : 1, sizeof(*io->ptab));
		if (!io->ptab)
			spd_die("out of memory");
		io->nparts = (int)n;
		/* A new table is a new answer for "is this table A/B", so the effective
		 * slot is recomputed below -- but the device's own answer (slot_bcb,
		 * the reference's selected_ab) is not re-asked, exactly as the
		 * reference does not re-ask it. */
		io->slot_known = 0;
		for (i = 0; i < n; i++) {
			uint32_t u = rd32le(p + i * 0x4c + 0x48);
			while (u && divisor > 0 && !(u >> divisor))
				divisor--;
		}
		/* spd_dump partition_list() reads the storage type out of the same
		 * heuristic it sizes the table with: divisor 10 means the rows are
		 * MiB and the device is eMMC, anything else is UFS (common.c:1116,
		 * and common.c:1007 on the GPT path). It is what load_partition_unify
		 * and w_force look at, so it is recorded even though the sizes here
		 * do not need it. */
		io->storage = (divisor == 10) ? SPD_STORAGE_EMMC : SPD_STORAGE_UFS;
		io->ptab_shift = 20 - divisor;
		io->ptab_unit_bad = 0;
		io->ptab_unit_fixed = 0;
		for (i = 0; i < n; i++) {
			const uint8_t *rec = p + i * 0x4c;
			unsigned k;
			for (k = 0; k < 35 && rec[k * 2]; k++)
				io->ptab[i].name[k] = (char)rec[k * 2];
			io->ptab[i].name[k] = 0;
			io->ptab[i].size = (uint64_t)rd32le(rec + 0x48) << io->ptab_shift;
		}
		fprintf(stderr, "parts: %u entries, units << %d = bytes (spd_dump divisor %d)\n",
			n, io->ptab_shift, divisor);
		fprintf(stderr, "Storage is %s\n",
			divisor == 10 ? "emmc" : "ufs");
		/* L1: divisor 10 is the only case where the unit is known (KiB rows,
		 * eMMC). Anything lower is spd_dump's guess: one row under 1 MiB is
		 * enough to drop it, and every size in the table is then doubled
		 * (or more). Say so, and ask the device for one real size. */
		if (divisor != 10 && n > 0) {
			unsigned k, pick = 0;
			int saved_storage = io->storage;
			uint64_t probed;
			/* check_partition's search starts at 2 MiB and only grows from
			 * there, so it can size a row of 2 MiB or more: probe the first
			 * such row, else whatever row has a size. */
			for (k = 0; k < n; k++)
				if (io->ptab[k].size >= (2ull << 20))
					break;
			pick = k;
			if (pick >= n)
				for (pick = 0; pick + 1 < n && !io->ptab[pick].size; pick++)
					;
			fprintf(stderr,
				"WARNING: partition sizes use spd_dump divisor %d, not 10: this is UFS or the "
				"size heuristic guessed (a row under 1 MiB lowers it); sizes may be off by 2^%d\n",
				divisor, 10 - divisor);
			probed = spd_check_partition(io, io->ptab[pick].name, 1, 0);
			io->storage = saved_storage;
			/* R1: remember a failed check. The rows are whole MiB after the
			 * scaling, so the H1 rounding guard alone would pass a table
			 * whose every row is doubled; spd_ptab_mib_unsafe reads this. */
			io->ptab_unit_bad = 1;
			if (!probed)
				fprintf(stderr, "check: the device did not answer a size probe for %s;"
					" the table's unit is unverified, so this session will not send"
					" the table back or save it as XML\n",
					io->ptab[pick].name);
			else if (probed == io->ptab[pick].size) {
				io->ptab_unit_bad = 0;
				fprintf(stderr, "check: %s is %llu bytes on the device too; the table's unit is right\n",
					io->ptab[pick].name, (unsigned long long)probed);
			} else {
				/* G1: the probe disagrees. When it is exactly the row's
				 * raw unit at another shift between KiB (10) and MiB (20)
				 * -- a UFS FDL2 that reports MiB rows comes out << 19 by
				 * the divisor heuristic -- the unit is that shift: every
				 * row is re-scaled, so dumps are not half size. The table
				 * stays "unit bad" for anything that would send it back. */
				uint64_t raw = io->ptab[pick].size >> io->ptab_shift;
				int s, fixed = -1;
				for (s = 10; s <= 20 && raw; s++)
					if (s != io->ptab_shift && (raw << s) == probed) {
						fixed = s;
						break;
					}
				fprintf(stderr,
					"WARNING: %s is %llu bytes by the table but the device answers %llu; "
					"treat this table's sizes as suspect. This session will not send the"
					" table back or save it as XML.\n",
					io->ptab[pick].name, (unsigned long long)io->ptab[pick].size,
					(unsigned long long)probed);
				if (fixed >= 0) {
					unsigned r;
					for (r = 0; r < n; r++)
						io->ptab[r].size = (io->ptab[r].size >> io->ptab_shift) << fixed;
					fprintf(stderr, "check: %s's answer is the table's own number << %d, not << %d;"
						" every row's size is corrected to units << %d = bytes"
						" (the table itself is still not sent back)\n",
						io->ptab[pick].name, fixed, io->ptab_shift, fixed);
					io->ptab_shift = fixed;
					io->ptab_unit_fixed = 1;
				} else
					fprintf(stderr, "check: the device's answer is not the table's number at any"
						" unit; sizes stay UNVERIFIED and `dump` sizes each partition by"
						" asking the device\n");
			}
		}
	}
	/* common.c:1143 gpt_failed = 0: the session has its table now, so nothing
	 * asks the device again. */
	io->ptab_state = 0;
	/* spd_dump partition_list() (common.c:1131-1134): a device that answered
	 * "not A/B" but whose table names an _a row is A/B after all, and slot A is
	 * the one in use. The table read is where the reference applies it, so this
	 * is where ours does too. */
	if (io->slot_bcb == 0)
		spd_slot_set(io, spd_slot_from_table(io));
	/* Every read of the table leaves the XML behind, not just an explicit
	 * `partition-list`: that is what the reference does, and it is the only
	 * reason a user can edit a layout without asking for the dump first. */
	part_xml_auto(io, (unsigned)io->nparts);
	/* spd_dump partition_list() also drops the device's own packet as
	 * "sprdpart.bin" whenever the table came from the device rather than from
	 * a standard GPT ("sprd partition list packet saved to sprdpart.bin"). It
	 * is what a repair flow flashes back to restore a table, so it is worth
	 * the same place the XML goes -- and the cwd, as the reference's savepath
	 * starts at ".", when no dump folder was named. */
	save_raw_ptab(io, raw_copy ? raw_copy : p, (unsigned)io->nparts);
	free(raw_copy);
	return 0;
}

int spd_parts_ensure(struct spd *io)
{
	if (io->nparts > 0)
		return 0;
	if (fetch_ptab(io) || io->nparts <= 0) {
		fprintf(stderr, "partition table: the device did not give one; "
			"commands that name a partition have nothing to resolve against\n");
		return -1;
	}
	return 0;
}

/* The table as the XML `repartition` accepts: one <Partitions> list, the size
 * column in the table's own unit, and the last row 0xffffffff. That last row is
 * why a dumped table can be fed straight back -- the device reads ~0 as "take
 * the rest" -- and the size column is why the round trip is exact.
 *
 * The size column is the WIRE unit, not a byte count: spd_dump's repartition
 * writes the XML value straight into the table without converting it
 * (common.c scan_xml_partitions: WRITE32_LE(buf + 0x48, size)), so a row the
 * user enlarged to 10000 arrives as 10000. On a phone whose rows are MiB -- a
 * 5 GiB super is 5120 -- that is the number the XML has to carry.
 *
 * The divisor fetch_ptab read the table with normalises the READ: bytes =
 * units << (20 - divisor), whichever unit the device reported. The XML is the
 * normalised one -- spd_dump writes a fixed `size >> 20` here and its own
 * reader turns the number back into bytes with `size << 20`, so MiB is the
 * format and not a property of the phone. Echoing the read shift instead (which
 * is 10, not 20, on a table whose rows are all >= 1 MiB) would write every row
 * a thousand times too large. A row the device reports as 0 is written as 0,
 * as it read. */
int spd_part_xml(struct spd *io, const char *out_path)
{
	unsigned count;
	FILE *fo;

	if (fetch_ptab(io))
		return -1;
	count = (unsigned)io->nparts;
	if (count < 1) {
		fprintf(stderr, "partition-list: the device reported an empty table\n");
		return -1;
	}
	if (spd_ptab_mib_unsafe(io, count, "partition-list")) {
		fprintf(stderr, "partition-list: refused; no XML written. Feeding a rounded XML back"
			" to `repartition` would resize those rows.\n");
		return -1;
	}
	fo = (!out_path || !strcmp(out_path, "-")) ? stdout : fopen(out_path, "w");
	if (!fo) {
		fprintf(stderr, "open %s: %s\n", out_path, strerror(errno));
		return -1;
	}
	xml_body(fo, io, count);
	if (fo != stdout) {
		/* Same as the parts table file: a short write must not leave a file
		 * the next repartition reads as the real table. */
		int fbad = ferror(fo);
		if (fclose(fo) != 0 || fbad) {
			fprintf(stderr, "write %s: %s\n", out_path, strerror(errno));
			remove(out_path);
			return -1;
		}
	} else if (ferror(fo) || fflush(fo) != 0) {
		fprintf(stderr, "partition-list: write failed: %s\n", strerror(errno));
		return -1;
	}
	fprintf(stderr, "partition-list: %u entries written as the repartition XML format\n", count);
	if (fo != stdout && !io->ptab_from_xml && !io->ptab_backup[0])
		snprintf(io->ptab_backup, sizeof(io->ptab_backup), "%s", out_path);
	return 0;
}

int spd_ptab_sizes_verified(const struct spd *io)
{
	return !io->ptab_unit_bad || io->ptab_unit_fixed;
}

/* G1: the shift the `parts` columns are printed at. It is the table's own
 * shift, lowered only as far as every non-empty row needs to stay exact: a
 * standard GPT is bytes (shift 20 is only how its XML is written), so a row
 * under 1 MiB or not a whole MiB printed `size >> 20` as 0 or rounded, and the
 * menu then dropped it from `all`. A wire table's rows are raw << shift, so its
 * shift never moves. */
static int parts_exact_at(const struct spd *io, int s)
{
	int i;
	for (i = 0; i < io->nparts; i++)
		if (io->ptab[i].size & ((1ull << s) - 1))
			return 0;
	return 1;
}

static int parts_print_shift(const struct spd *io)
{
	int s = io->ptab_shift;
	if (parts_exact_at(io, s))
		return s;
	/* Lowered: KiB first, which is what an eMMC table is read in, then
	 * whatever finer unit keeps every row exact (bytes at worst). */
	for (s = s > 10 ? 10 : s - 1; s > 0; s--)
		if (parts_exact_at(io, s))
			break;
	return s;
}

int spd_list_parts(struct spd *io, const char *out_path)
{
	FILE *fo = NULL;
	unsigned i, count;
	int pshift;

	if (fetch_ptab(io))
		return -1;
	count = (unsigned)io->nparts;
	pshift = parts_print_shift(io);
	if (out_path && strcmp(out_path, "-") != 0) {
		fo = fopen(out_path, "w");
		if (!fo) {
			fprintf(stderr, "open %s: %s\n", out_path, strerror(errno));
			return -1;
		}
		/* G1: the unit travels with the file, so the menu does not re-derive
		 * it with spd_dump's divisor loop (which halves every row of a GPT
		 * whose smallest row is 2 MiB, and cannot know what the probe said).
		 * A `#` line: readers that take "name units" rows skip it, since its
		 * second word is not a number. verified 0 = the unit is a guess the
		 * device did not confirm; `dump` then sizes each row by the device. */
		fprintf(fo, "# spdhost-parts shift %d verified %d%s\n", pshift,
			spd_ptab_sizes_verified(io),
			io->ptab_unit_fixed ? " corrected 1" : "");
	}
	/* The index printed here is the index spd_lookup_part() accepts, which is
	 * spd_dump's scheme: the first table entry is 1 -> ptab[0] (and 0, which
	 * has no table row, is splloader). Printing the raw 0-based loop index
	 * made every displayed index off by one, so feeding one back into
	 * read-part/write-part targeted the wrong partition.
	 *
	 * Both columns are RAW table units, as the README documents them
	 * ("index name units") and as the menu parses them: it applies the shift
	 * itself (parts_units_to_bytes) and writes partition_bytes.txt from this
	 * file. Printing bytes here made the menu shift twice, so every dump came
	 * out at unit << 2*shift and every size check failed. */
	/* Printed from io->ptab, not from the packet the device sent: a second
	 * `parts` in the same session is answered from the table already in hand
	 * (fetch_ptab's latch), and after a `repartition` the in-memory table is
	 * the new layout -- the same one spd_dump prints, because it prints from
	 * io->ptable (spd_dump.c:1041-1042) and not from a saved packet. The raw
	 * packet is only valid for the read that produced it; io->ptab also holds
	 * a standard-GPT table, for which there is no packet at all. */
	for (i = 0; i < count; i++) {
		/* The column is the table's own unit, which is what the menu and the
		 * README say it is: bytes >> ptab_shift. On a wire read that is the
		 * raw 0x4c-record dword (size = dword << shift), so this prints the
		 * same number it always did; after a repartition, where the shift is
		 * 20, it is the XML's MiB. */
		uint64_t sz = io->ptab[i].size >> pshift;
		printf("%u %s %" PRIu64 "\n", i + 1, io->ptab[i].name, sz);
		if (fo)
			fprintf(fo, "%s %" PRIu64 "\n", io->ptab[i].name, sz);
	}
	if (fo) {
		/* Buffered writes report their failure at fclose. A table file cut
		 * short by a full disk would otherwise sit where the next session
		 * reads it as the real table and sizes every partition from it, so
		 * a failed write leaves no file at all. */
		int fbad = ferror(fo);
		if (fclose(fo) != 0 || fbad) {
			fprintf(stderr, "write %s: %s\n", out_path, strerror(errno));
			remove(out_path);
			return -1;
		}
	}
	return 0;
}
