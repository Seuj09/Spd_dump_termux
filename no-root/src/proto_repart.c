#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#include "proto_priv.h"

#include <errno.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* CRC-16/ARC, the checksum spd_dump puts in a fixnv image before sending it. */
static uint16_t crc16_arc(const uint8_t *p, size_t n)
{
	uint16_t crc = 0;
	while (n--) {
		int b;
		crc ^= *p++;
		for (b = 0; b < 8; b++)
			crc = (crc & 1) ? (uint16_t)((crc >> 1) ^ 0xA001) : (uint16_t)(crc >> 1);
	}
	return crc;
}

/* Walk a fixnv blob the way spd_dump load_nv_partition does. On success MEM
 * is the body (after an optional 0x4e56 + 0x200 header) and *LEN is the
 * framed length, including the 8 bytes after 0xffff. */
static int nv_frame(uint8_t *mem, size_t flen, size_t *len_out)
{
	size_t len;
	if (flen >= 4 && rd32le(mem) == 0x4e56u) {
		if (flen < 0x200 + 4)
			return -1;
		mem += 0x200;
		flen -= 0x200;
	}
	len = 4;
	for (;;) {
		uint16_t id, n;
		uint32_t pad;
		if (flen - len < 4u)
			return -1;
		id = (uint16_t)(mem[len] | (mem[len + 1] << 8));
		n = (uint16_t)(mem[len + 2] | (mem[len + 3] << 8));
		(void)id;
		if (!n || flen - len - 4u < n)
			return -1;
		len += 4u + n;
		pad = (uint32_t)((4u - (len & 3u)) & 3u);
		if (flen - len < (size_t)pad + 2u)
			return -1;
		len += pad;
		if ((uint16_t)(mem[len] | (mem[len + 1] << 8)) == 0xffff) {
			if (flen - len < 8u)
				return -1;
			len += 8;
			break;
		}
	}
	*len_out = len;
	return 0;
}

int spd_nv_image_ok(const char *path)
{
	FILE *fi;
	uint8_t *mem;
	size_t flen, len;
	off_t sz;

	fi = fopen(path, "rb");
	if (!fi)
		return -1;
	if (fseeko(fi, 0, SEEK_END) != 0 || (sz = ftello(fi)) < 4 ||
		(unsigned long long)sz > (unsigned long long)SIZE_MAX ||
		fseeko(fi, 0, SEEK_SET) != 0) {
		fclose(fi);
		return -1;
	}
	flen = (size_t)sz;
	mem = malloc(flen);
	if (!mem || fread(mem, 1, flen, fi) != flen) {
		free(mem);
		fclose(fi);
		return -1;
	}
	fclose(fi);
	if (nv_frame(mem, flen, &len)) {
		free(mem);
		return -1;
	}
	free(mem);
	return 0;
}

int spd_write_nv(struct spd *io, const char *name, const char *path)
{
	FILE *fi;
	uint8_t *mem, *body, pkt[80];
	size_t flen, len, off;
	uint16_t crc;
	uint32_t cs;
	int step = 4096; /* spd_dump load_nv_partition ignores blk_size and uses 4096 */
	off_t sz;

	fi = fopen(path, "rb");
	if (!fi) {
		fprintf(stderr, "open %s: %s\n", path, strerror(errno));
		return -1;
	}
	if (fseeko(fi, 0, SEEK_END) != 0 || (sz = ftello(fi)) < 4 ||
		(unsigned long long)sz > (unsigned long long)SIZE_MAX ||
		fseeko(fi, 0, SEEK_SET) != 0) {
		fprintf(stderr, "write nv %s: %s is not an NV image\n", name, path);
		fclose(fi);
		return -1;
	}
	flen = (size_t)sz;
	mem = malloc(flen);
	if (!mem || fread(mem, 1, flen, fi) != flen) {
		fprintf(stderr, "write nv %s: short read\n", name);
		free(mem);
		fclose(fi);
		return -1;
	}
	if (SPD_SRC_CHECK(path, mem, flen, "the NV write")) {
		free(mem);
		fclose(fi);
		return -1;
	}
	fclose(fi);
	if (nv_frame(mem, flen, &len)) {
		fprintf(stderr,
			"write nv %s: not an NV image (spd_dump skips a broken fixnv1 file); nothing sent\n",
			name);
		free(mem);
		return -1;
	}
	body = (rd32le(mem) == 0x4e56u) ? mem + 0x200 : mem;
	crc = crc16_arc(body + 2, len - 2);
	body[0] = (uint8_t)(crc >> 8);
	body[1] = (uint8_t)crc;
	cs = 0;
	for (off = 0; off < len; off++)
		cs += body[off];
	fprintf(stderr, "write nv %s: framed %zu bytes, checksum 0x%x\n", name, len, cs);
	memset(pkt, 0, sizeof(pkt));
	if (spd_put_name(pkt, 36, name))
		spd_die("partition name too long");
	wr32le(pkt + 72, (uint32_t)len);
	wr32le(pkt + 76, cs);
	spd_encode(io, BSL_CMD_START_DATA, pkt, sizeof(pkt));
	if (spd_check_ok(io)) {
		free(mem);
		return -1;
	}
	for (off = 0; off < len; ) {
		size_t n = len - off;
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; stopped NV write at %zu of %zu bytes\n", off, len);
			free(mem);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_wait_ack(io, 1);
			return -1;
		}
		if (n > (size_t)step)
			n = (size_t)step;
		spd_encode(io, BSL_CMD_MIDST_DATA, body + off, n);
		if (spd_send(io) < 0)
			spd_die("send failed during write");
		{
			int got = spd_recv(io, io->usb.timeout_ms > 15000 ? io->usb.timeout_ms : 15000);
			if (got == 0)
				spd_die("timeout during write");
			if (got < 0)
				spd_die("device reset during write; this write was not resumed");
		}
		if (spd_type(io) != BSL_REP_ACK) {
			/* spd_dump's load_nv_partition breaks and still sends
			 * END_DATA after a non-ACK; returning here without it
			 * left the loader mid-transfer for the next command. */
			fprintf(stderr, "write nv response 0x%04x at offset %zu\n", spd_type(io), off);
			free(mem);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_check_ok(io);
			return -1;
		}
		off += n;
	}
	free(mem);
	spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
	if (spd_check_ok(io))
		return -1;
	return 0;
}

/* One <Partition id="NAME" size="NUM"/> record. NUM is decimal or 0x hex
 * (spd_dump's own partition_list writer emits 0xffffffff for the last row). */
static int xml_one(const char *tag, char *name, size_t namecap, uint32_t *size)
{
	const char *id, *ide, *sz, *sze;
	char *end;
	unsigned long long v;
	size_t n;
	if (strncmp(tag, "Partition", 9) != 0)
		return -1;
	id = strstr(tag, "id=\"");
	sz = strstr(tag, "size=\"");
	if (!id || !sz)
		return -1;
	id += 4;
	ide = strchr(id, '"');
	sz += 6;
	sze = strchr(sz, '"');
	if (!ide || !sze || ide == id)
		return -1;
	n = (size_t)(ide - id);
	if (n >= namecap || n > 35)
		return -1;
	memcpy(name, id, n);
	name[n] = 0;
	errno = 0;
	v = strtoull(sz, &end, 0);
	if (end == sz || end != sze || errno || v > 0xffffffffull)
		return -1;
	*size = (uint32_t)v;
	return 0;
}

/* The one reader of a partition list XML: the file spd_dump's repartition
 * takes and the one its read_parts takes are the same document, so both go
 * through here and cannot drift apart on what a record means. WHAT names the
 * caller in the messages. */
int spd_xml_partitions(const char *path, const char *what, struct spd_xml_part **out)
{
	FILE *fi;
	char *src, *p, *end;
	off_t sz;
	int n = 0, cap;
	struct spd_xml_part *list;

	*out = NULL;
	fi = fopen(path, "rb");
	if (!fi) {
		fprintf(stderr, "%s: open %s: %s\n", what, path, strerror(errno));
		return -1;
	}
	if (fseeko(fi, 0, SEEK_END) != 0 || (sz = ftello(fi)) <= 0 || sz > 1024 * 1024 ||
		fseeko(fi, 0, SEEK_SET) != 0) {
		fprintf(stderr, "%s: %s is empty or over 1 MiB\n", what, path);
		fclose(fi);
		return -1;
	}
	src = malloc((size_t)sz + 1);
	if (!src || fread(src, 1, (size_t)sz, fi) != (size_t)sz) {
		fprintf(stderr, "%s: short read\n", what);
		free(src);
		fclose(fi);
		return -1;
	}
	/* P0-4: the table repartition sends is a planned image. */
	if (!strncmp(what, "repartition", 11) && SPD_SRC_CHECK(path, src, (size_t)sz, what)) {
		free(src);
		fclose(fi);
		return -1;
	}
	fclose(fi);
	if (memchr(src, 0, (size_t)sz)) {
		fprintf(stderr, "%s: XML contains a zero byte\n", what);
		free(src);
		return -1;
	}
	src[sz] = 0;
	p = strstr(src, "<Partitions>");
	end = p ? strstr(p, "</Partitions>") : NULL;
	if (!p || !end || strstr(end + 1, "<Partitions>")) {
		fprintf(stderr, "%s: need one <Partitions> list\n", what);
		free(src);
		return -1;
	}
	/* The frame limit, so a list this long is refused here rather than by
	 * spd_repartition_xml after the entries have been built. */
	cap = 0xffff / 0x4c;
	list = calloc((size_t)cap, sizeof(*list));
	if (!list) {
		free(src);
		return -1;
	}
	p += strlen("<Partitions>");
	while (p < end) {
		char *lt, *gt;
		while (p < end && (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r'))
			p++;
		if (p >= end)
			break;
		if (*p != '<') {
			fprintf(stderr, "%s: unexpected text in <Partitions>\n", what);
			goto bad;
		}
		if (!strncmp(p, "<!--", 4)) {
			char *c = strstr(p + 4, "-->");
			if (!c || c >= end) {
				fprintf(stderr, "%s: unclosed comment\n", what);
				goto bad;
			}
			p = c + 3;
			continue;
		}
		lt = p + 1;
		gt = strchr(lt, '>');
		if (!gt || gt >= end) {
			fprintf(stderr, "%s: unclosed tag\n", what);
			goto bad;
		}
		*gt = 0;
		if (n >= cap) {
			fprintf(stderr, "%s: more than %d partitions (frame limit)\n", what, cap);
			goto bad;
		}
		if (xml_one(lt, list[n].name, sizeof(list[n].name), &list[n].size)) {
			fprintf(stderr, "%s: bad Partition tag near '%s'\n", what, lt);
			goto bad;
		}
		n++;
		p = gt + 1;
	}
	free(src);
	if (n < 1) {
		fprintf(stderr, "%s: no Partition entries\n", what);
		free(list);
		return -1;
	}
	*out = list;
	return n;
bad:
	free(src);
	free(list);
	return -1;
}

static void repart_cell(char *out, size_t cap, const char *name, uint64_t mib, int rest, uint64_t start)
{
	if (rest)
		snprintf(out, cap, "%s rest @%llu", name, (unsigned long long)start);
	else
		snprintf(out, cap, "%s %llu @%llu", name, (unsigned long long)mib,
			(unsigned long long)start);
}

/* R2: every check a repartition XML has to pass before it is sent, against
 * the table this session read. VERBOSE prints the diff; errors always print.
 * Returns 0 = may be sent, -1 = refused (nothing sent). */
static int repart_check(struct spd *io, const struct spd_xml_part *list, int n, int verbose, int *moved_out)
{
	int i, j, moved = 0, first_moved = -1, nold;
	uint64_t cap_mib = 0, used_mib = 0, ostart = 0, nstart = 0;
	int cap_known = 1;

	if (moved_out)
		*moved_out = 0;
	/* H1: a 0 before the last row is a partition of nothing, and every one
	 * after it moves down. 0xffffffff is "take the rest", so before the last row
	 * it would leave nothing for the rows after it, and the capacity check below
	 * cannot catch it when the live last row has no size. */
	for (i = 0; i + 1 < n; i++) {
		if (list[i].size == 0 || list[i].size == 0xffffffffu) {
			fprintf(stderr, "repartition: row %d %s has size %s; only the last row may be 0"
				" or 0xffffffff. Refused; nothing was sent.\n", i + 1, list[i].name,
				list[i].size ? "0xffffffff" : "0");
			return -1;
		}
	}
	for (i = 0; i < n; i++)
		for (j = i + 1; j < n; j++)
			if (!strcmp(list[i].name, list[j].name)) {
				fprintf(stderr, "repartition: rows %d and %d are both named '%s'; a table"
					" cannot carry one name twice. Refused; nothing was sent.\n",
					i + 1, j + 1, list[i].name);
				return -1;
			}
	if (io->nparts <= 0 || !io->ptab) {
		fprintf(stderr, "repartition: this session has no live partition table to compare"
			" the XML with (the device did not give one). Refused; nothing was sent.\n");
		return -1;
	}
	if (io->ptab_unit_bad) {
		fprintf(stderr, "repartition: the live table's unit is unverified (see the size probe"
			" above), so its sizes cannot be compared or backed up. Refused; nothing was sent.\n");
		return -1;
	}
	if (!io->ptab_backup[0]) {
		fprintf(stderr, "repartition: no backup of the current table was written in this"
			" session (the automatic partition_<time>.xml was skipped or no folder was"
			" named: --part-xml DIR or SPDHOST_PART_XML_DIR). Without it a wrong layout"
			" cannot be put back. Refused; nothing was sent.\n");
		return -1;
	}
	/* Capacity: the live rows, last row included, are what the storage holds.
	 * A last row the device reports as 0 or ~0 has no size, so the total is
	 * not known then. */
	nold = io->nparts;
	for (i = 0; i < nold; i++) {
		uint64_t b = io->ptab[i].size;
		if (i + 1 == nold && (b == 0 || b >= (0xffffffffull << 10)))
			cap_known = 0;
		cap_mib += b >> 20;
	}
	for (i = 0; i < n; i++) {
		if (i + 1 == n && (list[i].size == 0 || list[i].size == 0xffffffffu))
			break; /* "take the rest" */
		used_mib += list[i].size;
	}
	if (cap_known && (used_mib > cap_mib ||
		(used_mib == cap_mib && (list[n - 1].size == 0 || list[n - 1].size == 0xffffffffu)))) {
		fprintf(stderr, "repartition: the XML needs %llu MiB%s, but the live table adds up"
			" to %llu MiB (last row %s included). A byte count typed where MiB belongs"
			" does this. Refused; nothing was sent.\n", (unsigned long long)used_mib,
			(list[n - 1].size == 0 || list[n - 1].size == 0xffffffffu) ?
				" before its last row, which would get nothing" : "",
			(unsigned long long)cap_mib, io->ptab[nold - 1].name);
		return -1;
	}
	if (verbose) {
		fprintf(stderr, "repartition: the XML against the live table (MiB, @start in MiB from the first row):\n");
		fprintf(stderr, "  %-4s %-36s %-36s %s\n", "row", "live", "xml", "");
	}
	for (i = 0; i < (n > nold ? n : nold); i++) {
		char a[80] = "-", b[80] = "-";
		const char *what;
		uint64_t omib = 0, nmib = 0;
		int orest = 0, nrest = 0, changed;
		if (i < nold) {
			omib = io->ptab[i].size >> 20;
			orest = (i + 1 == nold);
			repart_cell(a, sizeof(a), io->ptab[i].name, omib, 0, ostart);
		}
		if (i < n) {
			nmib = list[i].size;
			nrest = (i + 1 == n) && (nmib == 0 || nmib == 0xffffffffu);
			repart_cell(b, sizeof(b), list[i].name, nmib, nrest, nstart);
		}
		if (i >= n)
			what = "REMOVED";
		else if (i >= nold)
			what = "ADDED";
		else if (strcmp(io->ptab[i].name, list[i].name))
			what = "NAME CHANGED";
		else if (!(orest && nrest) && omib != nmib)
			what = (ostart != nstart) ? "MOVED, SIZE CHANGED" : "SIZE CHANGED";
		else if (ostart != nstart)
			what = "MOVED";
		else
			what = "same";
		changed = strcmp(what, "same") != 0;
		/* Rows before the last of either table are the ones whose change moves
		 * a partition that holds data; the last row is "the rest". */
		if (changed && (i + 1 < n || i + 1 < nold)) {
			moved++;
			if (first_moved < 0)
				first_moved = i;
		}
		if (verbose)
			fprintf(stderr, "  %-4d %-36s %-36s %s\n", i + 1, a, b, what);
		ostart += omib;
		nstart += nmib;
	}
	if (verbose) {
		if (moved)
			fprintf(stderr, "repartition: WARNING %d row(s) before the last differ from the live"
				" table, starting at row %d; every partition after that row moves, and any"
				" data in a moved row (prodnv, miscdata, l_fixnv*, persist: IMEI and"
				" calibration) is lost or misread.\n", moved, first_moved + 1);
		else
			fprintf(stderr, "repartition: every row before the last matches the live table.\n");
		if (cap_known)
			fprintf(stderr, "repartition: %llu of %llu MiB used before the last row.\n",
				(unsigned long long)used_mib, (unsigned long long)cap_mib);
		else
			fprintf(stderr, "repartition: the live last row has no size, so the total capacity"
				" is unknown and was not checked.\n");
		fprintf(stderr, "repartition: backup of the current table: %s\n", io->ptab_backup);
	}
	if (moved_out)
		*moved_out = moved;
	return 0;
}

int spd_repartition_preview(struct spd *io, const char *path, int *moved)
{
	struct spd_xml_part *list = NULL;
	int n, rc;

	n = spd_xml_partitions(path, "repartition", &list);
	if (n < 0)
		return -1;
	rc = repart_check(io, list, n, 1, moved);
	free(list);
	return rc;
}

int spd_repartition_xml(struct spd *io, const char *path)
{
	uint8_t *buf, *w, *sent;
	struct spd_xml_part *list = NULL;
	int n, i;

	n = spd_xml_partitions(path, "repartition", &list);
	if (n < 0)
		return -1;
	/* The same checks spd_repartition_preview printed, again here so that no
	 * caller can send a table that skipped them. */
	if (repart_check(io, list, n, 0, NULL)) {
		free(list);
		return -1;
	}
	buf = calloc((size_t)n, 0x4c);
	if (!buf) {
		free(list);
		return -1;
	}
	w = buf;
	for (i = 0; i < n; i++) {
		int k;
		memset(w, 0, 0x4c);
		for (k = 0; list[i].name[k]; k++)
			w[k * 2] = (uint8_t)list[i].name[k];
		wr32le(w + 0x48, list[i].size);
		fprintf(stderr, "repartition: [%d] %s size=%u\n", i + 1, list[i].name, list[i].size);
		w += 0x4c;
	}
	free(list);
	sent = buf;
	spd_encode(io, BSL_CMD_REPARTITION, sent, (size_t)n * 0x4c);
	if (spd_check_ok(io)) {
		fprintf(stderr, "repartition: device refused the table; partition layout unchanged by this ack\n");
		free(buf);
		return -1;
	}
	/* spd_dump scan_xml_partitions() rewrites io->ptable from the XML, so a
	 * command after the repartition in the same session -- a `write-part
	 * <name> FILE` for the partition just enlarged, which is the reason to
	 * repartition at all -- resolves against the NEW layout. Without this the
	 * next write answered "not in the live partition table" for an added
	 * partition, and refused a file the enlarged partition now holds.
	 * The XML's size is MiB and ptab holds bytes, as spd_dump's size << 20. */
	free(io->ptab);
	io->ptab = calloc((size_t)n, sizeof(*io->ptab));
	if (!io->ptab)
		spd_die("out of memory");
	io->nparts = n;
	for (i = 0; i < n; i++) {
		const uint8_t *rec = sent + (size_t)i * 0x4c;
		unsigned k;
		for (k = 0; k < 36 && rec[k * 2]; k++)
			io->ptab[i].name[k] = (char)rec[k * 2];
		io->ptab[i].name[k] = 0;
		io->ptab[i].size = (uint64_t)rd32le(rec + 0x48) << 20;
	}
	/* The XML is MiB and so is the shift that turns it back into bytes, so an
	 * echo of this table later (spd_repartition_echo, for a force write) uses
	 * the same unit the XML did. fetch_ptab sets it from the wire instead. */
	io->ptab_shift = 20;
	io->ptab_unit_bad = 0; /* the XML's rows are MiB by format, not a guess */
	io->ptab_unit_fixed = 0;
	io->ptab_from_xml = 1;
	/* The session has a table (the one just sent), so the latch is "asked and
	 * answered": spd_dump's gpt_failed is already 0 here and scan_xml_partitions
	 * rewrites io->ptable in place, so a later partition_list prints the new
	 * layout rather than re-reading one the phone has not applied yet. */
	io->ptab_state = 0;
	spd_slot_forget(io);
	free(buf);
	fprintf(stderr, "repartition: sent %d entries; this session now resolves names and sizes against the new layout, and `parts` prints that same layout until the phone restarts.\n", n);
	return 0;
}

/* H1: the device table, the force echo and the XML all carry MiB, so a row
 * that is not a whole number of MiB goes back to the device rounded DOWN
 * (`size >> 20`, the same as spd_dump's load_partition_force and
 * partition_list) -- and a row under 1 MiB goes back as 0. If the FDL applies
 * that table, every partition after it moves. The last row is sent as ~0
 * ("take the rest"), so only the rows before it matter. Returns the number of
 * offending rows (each one named on stderr under WHAT) and 0 when every row
 * converts exactly. */
int spd_ptab_mib_unsafe(const struct spd *io, unsigned count, const char *what)
{
	unsigned i;
	int bad = 0;

	/* R1: a table whose unit was guessed and not confirmed by the device has
	 * rows that are whole MiB only because they were scaled; refuse it. */
	if (io->ptab_unit_bad) {
		fprintf(stderr, "%s: table unit unverified: the partition sizes were read with a"
			" guessed unit (spd_dump divisor != 10) and the device's size probe did not"
			" confirm it, so every row may be off by a power of two. Sending or saving"
			" this table could resize every partition.\n", what);
		return 1;
	}
	for (i = 0; i + 1 < count; i++) {
		uint64_t sz = io->ptab[i].size;
		if (sz != 0 && (sz & 0xfffffu) == 0)
			continue;
		if (!bad)
			fprintf(stderr, "%s: the table carries sizes in whole MiB, and these rows are not;"
				" sending or saving them would round them down and move every partition"
				" after them:\n", what);
		fprintf(stderr, "  row %u %s: %llu bytes (%s)\n", i + 1, io->ptab[i].name,
			(unsigned long long)sz, sz == 0 ? "0" : "not a multiple of 1 MiB");
		bad++;
	}
	return bad;
}

/* Send the live table back to the device, with row IDX renamed to NEWNAME
 * (IDX < 0 = send it unchanged). spd_dump load_partition_force() (common.c
 * ~1302) does exactly this twice around a write: rename the target to
 * "w_force", write to that name, send the original table again. The loader
 * refuses a direct write to a name it knows -- its own list of partition
 * names and sizes -- and a name it has never heard of is not checked.
 *
 * The unit is MiB, the same one the XML carries and the same one spd_dump's
 * load_partition_force writes (`size >> 20`) -- this table goes back to the
 * DEVICE, and the device reads the repartition payload in the unit
 * scan_xml_partitions writes into it, which is the XML's MiB unchanged. io->ptab
 * holds bytes whichever unit the read used, so the conversion here is the fixed
 * >> 20 and not the read shift.
 * 0 = accepted, -1 = refused by the device, -2 = refused here before anything
 * was sent (a row that is not a whole MiB, H1). io->ptab is left alone. */
int spd_repartition_echo(struct spd *io, int idx, const char *newname)
{
	uint8_t *buf, *w;
	int i;

	if (io->nparts < 1 || !io->ptab)
		return -1;
	if (idx >= io->nparts) {
		fprintf(stderr, "repartition: row %d is past the %d-entry table\n", idx + 1, io->nparts);
		return -1;
	}
	if (spd_ptab_mib_unsafe(io, (unsigned)io->nparts, "repartition (force write)")) {
		fprintf(stderr, "repartition: refused; nothing was sent. A force write echoes the whole"
			" table back to the phone, and this table cannot be echoed without changing it.\n");
		return -2;
	}
	buf = calloc((size_t)io->nparts, 0x4c);
	if (!buf)
		spd_die("out of memory");
	w = buf;
	for (i = 0; i < io->nparts; i++) {
		const char *nm = (i == idx) ? newname : io->ptab[i].name;
		unsigned k;
		if (strlen(nm) > 35) {
			fprintf(stderr, "repartition: name '%s' does not fit a table entry\n", nm);
			free(buf);
			return -1;
		}
		for (k = 0; nm[k]; k++)
			w[k * 2] = (uint8_t)nm[k];
		/* The last row is ~0, "take the rest", exactly as the XML path and
		 * spd_dump's partition_list write it. A real byte size there would
		 * cut the last partition to that value. */
		if (i + 1 == io->nparts)
			wr32le(w + 0x48, ~0u);
		else
			wr32le(w + 0x48, (uint32_t)(io->ptab[i].size >> 20));
		w += 0x4c;
	}
	spd_encode(io, BSL_CMD_REPARTITION, buf, (size_t)io->nparts * 0x4c);
	free(buf);
	return spd_check_ok(io) ? -1 : 0;
}
