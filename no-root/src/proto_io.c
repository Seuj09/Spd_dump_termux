#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#include "proto_priv.h"
#include "events.h"
#include "util.h"

#include <errno.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/* Live single-line TTY progress bar on stderr. Active ONLY when stderr is a
 * TTY AND --events is inactive (spd_ev_fd < 0), so pipes, CI, tests, and the
 * Android APK event stream are 100% untouched. Respects NO_COLOR. */
struct tty_bar {
	int active;
	int no_color;
	int shown;
	long long start_ms;
	long long last_ms;
	uint64_t total;
};

static void tty_bar_init(struct tty_bar *b, uint64_t total, int quiet, int dry)
{
	const char *nc;

	memset(b, 0, sizeof(*b));
	if (quiet || dry || spd_ev_fd >= 0 || total < 65536 || !isatty(STDERR_FILENO))
		return;
	nc = getenv("NO_COLOR");
	b->active = 1;
	b->no_color = (nc && nc[0]) ? 1 : 0;
	b->start_ms = spd_mono_ms();
	b->total = total;
}

static void tty_bar_render(struct tty_bar *b, uint64_t done, long long now)
{
	char bar[16 * 3 + 1];
	char eta_str[24];
	double unit_div, done_u, tot_u, elapsed_s, mbps = 0.0;
	const char *unit_name;
	unsigned pct, filled, k;
	size_t bo = 0;

	if (done > b->total)
		done = b->total;
	pct = b->total ? (unsigned)((done * 100ull) / b->total) : 100u;
	if (pct > 100u)
		pct = 100u;
	filled = (pct * 16u) / 100u;
	if (filled > 16u)
		filled = 16u;

	if (b->no_color) {
		for (k = 0; k < 16u; k++)
			bar[bo++] = k < filled ? '#' : '.';
	} else {
		for (k = 0; k < 16u; k++) {
			const char *g = k < filled ? "\xe2\x96\x88" : "\xe2\x96\x91";
			bar[bo++] = g[0];
			bar[bo++] = g[1];
			bar[bo++] = g[2];
		}
	}
	bar[bo] = 0;

	if (b->total >= (1ull << 30)) {
		unit_div = (double)(1ull << 30);
		unit_name = "GiB";
	} else if (b->total >= (1ull << 20)) {
		unit_div = (double)(1ull << 20);
		unit_name = "MiB";
	} else {
		unit_div = 1024.0;
		unit_name = "KiB";
	}
	done_u = (double)done / unit_div;
	tot_u = (double)b->total / unit_div;

	elapsed_s = (double)(now - b->start_ms) / 1000.0;
	if (elapsed_s >= 0.05 && done > 0)
		mbps = ((double)done / (1024.0 * 1024.0)) / elapsed_s;

	if (done >= b->total) {
		snprintf(eta_str, sizeof(eta_str), "0s");
	} else if (mbps > 0.001) {
		double bps = (double)done / elapsed_s;
		unsigned long long eta = (unsigned long long)(((double)(b->total - done) / bps) + 0.5);
		if (eta < 60ull)
			snprintf(eta_str, sizeof(eta_str), "%llus", eta);
		else if (eta < 3600ull)
			snprintf(eta_str, sizeof(eta_str), "%llum%02llus", eta / 60ull, eta % 60ull);
		else
			snprintf(eta_str, sizeof(eta_str), "%lluh%02llum", eta / 3600ull, (eta % 3600ull) / 60ull);
	} else {
		snprintf(eta_str, sizeof(eta_str), "--");
	}

	if (b->no_color) {
		fprintf(stderr, "\r[%s] %3u%% | %.1f/%.1f %s | %.1f MB/s | ETA %s   ",
			bar, pct, done_u, tot_u, unit_name, mbps, eta_str);
	} else {
		fprintf(stderr, "\r\033[36m[%s]\033[0m %3u%% \033[2m\xc2\xb7\033[0m %.1f/%.1f %s"
			" \033[2m\xc2\xb7\033[0m %.1f MB/s \033[2m\xc2\xb7\033[0m ETA %s\033[K",
			bar, pct, done_u, tot_u, unit_name, mbps, eta_str);
	}
	fflush(stderr);
}

static void tty_bar_update(struct tty_bar *b, uint64_t done)
{
	long long now;

	if (!b->active)
		return;
	now = spd_mono_ms();
	if (done < b->total && b->shown && (now - b->last_ms) < 100)
		return;
	b->last_ms = now;
	b->shown = 1;
	tty_bar_render(b, done, now);
}

static void tty_bar_clear(struct tty_bar *b)
{
	if (!b->active || !b->shown)
		return;
	if (b->no_color)
		fprintf(stderr, "\r%78s\r", "");
	else
		fprintf(stderr, "\r\033[K");
	fflush(stderr);
	b->shown = 0;
}

static void tty_bar_finish(struct tty_bar *b, uint64_t done, int ok)
{
	if (!b->active || !b->shown)
		return;
	if (ok && done >= b->total) {
		tty_bar_render(b, b->total, spd_mono_ms());
		fputc('\n', stderr);
		fflush(stderr);
		b->shown = 0;
	} else {
		tty_bar_clear(b);
	}
}

int spd_put_name(uint8_t *dst, size_t nchars, const char *name)
{
	size_t i;
	memset(dst, 0, nchars * 2);
	for (i = 0; name[i]; i++) {
		if (i + 1 >= nchars)
			return -1;
		dst[i * 2] = (uint8_t)name[i];
	}
	return 0;
}

/* Partition commands carry a 36-wchar UTF-16LE name and a little-endian size.
 * The address-style loader download uses big-endian instead. */
void spd_select_part(struct spd *io, const char *name, uint64_t size, unsigned cmd)
{
	uint8_t pkt[36 * 2 + 16];
	int mode64 = size > 0xffffffffu;
	int n;

	memset(pkt, 0, sizeof(pkt));
	if (spd_put_name(pkt, 36, name))
		spd_die("partition name too long");
	wr32le(pkt + 72, (uint32_t)size);
	if (mode64)
		wr32le(pkt + 76, (uint32_t)(size >> 32));
	n = 72 + (mode64 ? 16 : 4);
	spd_encode(io, cmd, pkt, (size_t)n);
}

/* QUIET silences the one-line summary. spd_dump's partition_list() wraps its
 * GPT probe in `io->verbose = 0` (common.c:1073-1076) because that read is not
 * the command the user asked for, and on a device whose table is an SPRD packet
 * it always comes back short -- which would otherwise print a failure on every
 * single session. */
int spd_read_part_q(struct spd *io, const char *name, uint64_t offset, uint64_t size,
	const char *out_path, uint8_t *mem, int quiet)
{
	FILE *fo = NULL;
	uint64_t done = 0, ev_last = 0;
	int mode64;
	int step = io->step;
	int bad = 0;
	struct tty_bar bar;

	if (offset > UINT64_MAX - size) {
		fprintf(stderr, "read range wraps\n");
		return -1;
	}
	mode64 = (offset + size) > 0xffffffffu;
	/* Like spd_dump dump_partition(): a NACKed READ_START is closed with
	 * READ_END and reported, so a batch can go on with the next partition. */
	spd_select_part(io, name, offset + size, BSL_CMD_READ_START);
	if (spd_check_ok(io)) {
		if (!quiet)
			fprintf(stderr, "read %s: READ_START refused (no such partition or size too big)\n", name);
		spd_encode(io, BSL_CMD_READ_END, NULL, 0);
		spd_check_ok(io);
		return -1;
	}
	if (out_path)
		fo = fopen(out_path, "wb");
	if (out_path && !fo) {
		fprintf(stderr, "open %s: %s\n", out_path, strerror(errno));
		spd_encode(io, BSL_CMD_READ_END, NULL, 0);
		spd_check_ok(io);
		return -1;
	}

	tty_bar_init(&bar, size, quiet, io->dry);
	while (done < size) {
		uint8_t req[12];
		if (spd_interrupted) {
			tty_bar_clear(&bar);
			if (fo)
				fclose(fo);
			fprintf(stderr, "interrupted; stopped read at %llu of %llu bytes (%s left as-is)\n",
				(unsigned long long)done, (unsigned long long)size,
				out_path ? out_path : "memory");
			spd_encode(io, BSL_CMD_READ_END, NULL, 0);
			(void)spd_wait_ack(io, 1);
			return -1;
		}
		uint64_t left = size - done;
		uint64_t pos = offset + done;
		uint32_t n = left > (uint64_t)step ? (uint32_t)step : (uint32_t)left;
		unsigned t, plen = 0;
		const uint8_t *p;

		wr32le(req, n);
		wr32le(req + 4, (uint32_t)pos);
		wr32le(req + 8, (uint32_t)(pos >> 32));
		spd_encode(io, BSL_CMD_READ_MIDST, req, mode64 ? 12 : 8);
		if (spd_send(io) < 0) {
			tty_bar_clear(&bar);
			spd_die("send failed during read");
		}
		{
			int got = spd_recv(io, io->usb.timeout_ms);
			if (got == 0) {
				tty_bar_clear(&bar);
				spd_die("timeout during read");
			}
			if (got < 0) {
				tty_bar_clear(&bar);
				spd_die("device reset during read; this read was not resumed");
			}
		}
		t = spd_type(io);
		if (t != BSL_REP_READ_FLASH) {
			/* spd_dump: "unexpected response", break, then READ_END. */
			tty_bar_clear(&bar);
			fprintf(stderr, "read %s: response 0x%04x at offset %llu\n", name, t,
				(unsigned long long)pos);
			bad = 1;
			break;
		}
		p = spd_payload(io, &plen);
		if (plen > n) {
			tty_bar_clear(&bar);
			spd_die("device returned more than requested");
		}
		if (fo && fwrite(p, 1, plen, fo) != plen) {
			tty_bar_clear(&bar);
			spd_die("write failed");
		}
		if (mem)
			memcpy(mem + done, p, plen);
		done += plen;
		if (!quiet) {
			SPD_EV_PROGRESS("read", name, done, size, &ev_last);
			tty_bar_update(&bar, done);
		}
		if (plen != n)
			break;
	}
	tty_bar_finish(&bar, done, !bad && done == size);
	if (fo && fclose(fo) != 0) {
		fprintf(stderr, "close %s: %s\n", out_path, strerror(errno));
		bad = 1;
	}
	spd_encode(io, BSL_CMD_READ_END, NULL, 0);
	if (spd_check_ok(io)) {
		fprintf(stderr, "read %s: READ_END not acked\n", name);
		bad = 1;
	}
	if (!quiet)
		fprintf(stderr, "read %s: %llu of %llu bytes -> %s%s\n", name, (unsigned long long)done,
			(unsigned long long)size, out_path ? out_path : "memory",
			(bad || done != size) ? " (INCOMPLETE)" : "");
	return (!bad && done == size) ? 0 : -1;
}

int spd_read_part(struct spd *io, const char *name, uint64_t offset, uint64_t size, const char *out_path)
{
	return spd_read_part_q(io, name, offset, size, out_path, NULL, 0);
}

int spd_read_part_mem(struct spd *io, const char *name, uint64_t offset, uint64_t size, uint8_t *mem)
{
	return spd_read_part_q(io, name, offset, size, NULL, mem, 0);
}

/* ------------------------------------------------------------------ *
 * check_partition(): the one command that asks the DEVICE how big a
 * partition is instead of reading the table (spd_dump common.c:1471).
 * The table is what the phone booted with; the device is what the phone
 * has now, which is the whole point for a row the XML wrote as
 * 0xffffffff ("take the rest") -- super after a repartition.
 *
 * Three answers, tried in this order, exactly as the reference does:
 *   1. find_partition_size_new(): read "<NAME>_size" (0x80 bytes at 0)
 *      and parse the loader's own text ("size:...: 0x...", or lk's
 *      "partition ... total size: 0x..."). Only on A/B, because that is
 *      the only layout the reference keeps such rows for.
 *   2. a probe: READ_START of 8 bytes, MIDST 8 at 0; a READ_FLASH reply
 *      means the partition is there.
 *   3. a binary search for the size: ask for 0xffffffff and let the
 *      loader's refusal say "too big", then halve down. The reference's
 *      own loop, with its two branches -- a loader that refuses the
 *      0xffffffff START outright is NAND (its bounds are 10 and 20, and
 *      the result loses one 1 KiB block per round).
 *
 * AB is the active slot, >0 on A/B. NEED_SIZE asks for the size (step 3);
 * without it the answer is just 1/0 ("the partition exists").
 */
void spd_read_end(struct spd *io)
{
	spd_encode(io, BSL_CMD_READ_END, NULL, 0);
	spd_wait_ack(io, 1);
}

static uint64_t part_size_from_device(struct spd *io, const char *name)
{
	char tmp[80], text[512];
	uint8_t req[8];
	unsigned plen = 0;
	const uint8_t *p;
	unsigned long long off = 0;
	int got;

	if (strlen(name) + 5 >= 36 || snprintf(tmp, sizeof(tmp), "%s_size", name) >= (int)sizeof(tmp))
		return 0;
	spd_select_part(io, tmp, 0x80, BSL_CMD_READ_START);
	if (spd_wait_ack(io, 1)) {
		spd_read_end(io);
		return 0;
	}
	wr32le(req, 0x80);
	wr32le(req + 4, 0);
	spd_encode(io, BSL_CMD_READ_MIDST, req, 8);
	if (spd_send(io) < 0)
		spd_die("send failed while asking for a partition size");
	got = spd_recv(io, io->usb.timeout_ms);
	if (got == 0)
		spd_die("timeout reached");
	if (got < 0)
		spd_die("device reset while asking for a partition size");
	if (spd_type(io) == BSL_REP_READ_FLASH) {
		p = spd_payload(io, &plen);
		if (plen >= sizeof(text))
			plen = sizeof(text) - 1;
		memcpy(text, p, plen);
		text[plen] = 0;
		if (sscanf(text, "size:%*[^:]: 0x%llx", &off) != 1)
			sscanf(text, "partition %*s total size: 0x%llx", &off);
	}
	spd_read_end(io);
	return (uint64_t)off;
}

/* READ_START of 8 bytes + MIDST 8 at 0: 1 when the partition answered. */
static int part_probe(struct spd *io, const char *name)
{
	uint8_t req[8];
	int ret;

	spd_select_part(io, name, 0x8, BSL_CMD_READ_START);
	if (spd_wait_ack(io, 1)) {
		spd_read_end(io);
		return 0;
	}
	wr32le(req, 0x8);
	wr32le(req + 4, 0);
	spd_encode(io, BSL_CMD_READ_MIDST, req, 8);
	if (spd_send(io) < 0)
		spd_die("send failed while probing a partition");
	ret = spd_recv(io, io->usb.timeout_ms);
	if (ret == 0)
		spd_die("timeout reached");
	if (ret < 0)
		spd_die("device reset while probing a partition");
	ret = spd_type(io) == BSL_REP_READ_FLASH ? 1 : 0;
	spd_read_end(io);
	return ret;
}

uint64_t spd_check_partition(struct spd *io, const char *name, int need_size, int ab)
{
	return spd_check_partition_ex(io, name, need_size, ab, NULL);
}

/* C8: same as spd_check_partition; *exact (when given) is set to 1 when the
 * answer is the loader's own `<name>_size` reply (A/B only), 0 when it came
 * from the binary search, whose floor is ~1 MiB. */
uint64_t spd_check_partition_ex(struct spd *io, const char *name, int need_size, int ab,
	int *exact)
{
	uint64_t offset = 0;
	char name_tmp[40];
	int i, end = 20, incrementing = 1;
	int ret;

	if (ab > 0 && !strcmp(name, "uboot"))
		return 0;
	if (strstr(name, "fixnv")) {
		size_t l = strlen(name);
		if (ab > 0 && (l < 2 || (strcmp(name + l - 2, "_a") && strcmp(name + l - 2, "_b"))))
			return 0;
		snprintf(name_tmp, sizeof(name_tmp), "%s", name);
		{ char *d = strrchr(name_tmp, '1'); if (d) *d = '2'; }
		name = name_tmp;
	} else if (strstr(name, "runtimenv")) {
		size_t l = strlen(name);
		if (l >= 2 && (!strcmp(name + l - 2, "_a") || !strcmp(name + l - 2, "_b")))
			return 0;
		snprintf(name_tmp, sizeof(name_tmp), "%s", name);
		{ char *d = strrchr(name_tmp, '1'); if (d) *d = '2'; }
		name = name_tmp;
	}

	if (exact)
		*exact = 0;
	if (ab > 0) {
		offset = part_size_from_device(io, name);
		if (offset) {
			if (exact && need_size)
				*exact = 1;
			return need_size ? offset : 1;
		}
	}
	ret = part_probe(io, name);
	if (!ret)
		return 0;
	if (!need_size)
		return 1;

	spd_select_part(io, name, 0xffffffffu, BSL_CMD_READ_START);
	if (spd_wait_ack(io, 1)) {
		/* The loader refused 0xffffffff: NAND, whose bounds start at 10. */
		end = 10;
		spd_read_end(io);
		for (i = 21; i >= end;) {
			uint64_t n64;
			if (spd_interrupted)
				return 0;
			if (i >= 42)
				break;
			n64 = offset + (1ull << i) - (1ull << end);
			spd_select_part(io, name, n64, BSL_CMD_READ_START);
			if (spd_send(io) < 0)
				spd_die("send failed while sizing a partition");
			ret = spd_recv(io, io->usb.timeout_ms);
			if (ret == 0)
				spd_die("timeout reached");
			if (ret < 0)
				spd_die("device reset while sizing a partition");
			ret = spd_type(io);
			if (incrementing) {
				if (ret != BSL_REP_ACK) {
					offset += 1ull << (i - 1);
					i -= 2;
					incrementing = 0;
				} else {
					i++;
				}
			} else {
				if (ret == BSL_REP_ACK)
					offset += 1ull << i;
				i--;
			}
			spd_read_end(io);
		}
		if (spd_interrupted)
			return 0;
		offset = offset >= (1ull << end) ? offset - (1ull << end) : 0;
	} else {
		for (i = 21; i >= end;) {
			uint8_t data[12];
			uint64_t n64;
			if (spd_interrupted) {
				spd_read_end(io);
				return 0;
			}
			if (i >= 42)
				break;
			n64 = offset + (1ull << i) - (1ull << end);
			wr32le(data, 4);
			wr32le(data + 4, (uint32_t)n64);
			wr32le(data + 8, (uint32_t)(n64 >> 32));
			spd_encode(io, BSL_CMD_READ_MIDST, data, 12);
			if (spd_send(io) < 0)
				spd_die("send failed while sizing a partition");
			ret = spd_recv(io, io->usb.timeout_ms);
			if (ret == 0)
				spd_die("timeout reached");
			if (ret < 0)
				spd_die("device reset while sizing a partition");
			ret = spd_type(io);
			if (incrementing) {
				if (ret != BSL_REP_READ_FLASH) {
					offset += 1ull << (i - 1);
					i -= 2;
					incrementing = 0;
				} else {
					i++;
				}
			} else {
				if (ret == BSL_REP_READ_FLASH)
					offset += 1ull << i;
				i--;
			}
		}
		if (spd_interrupted) {
			spd_read_end(io);
			return 0;
		}
	}
	if (end == 10) {
		/* A loader that refuses 0xffffffff outright is NAND (spd_dump
		 * common.c:1582, Da_Info.dwStorageType = 101). Nothing else in
		 * this call depends on it, but w_force and load_partition_unify's
		 * _bak copy do, and they can run later in the same session. */
		io->storage = SPD_STORAGE_NAND;
		if (io->verbose)
			fprintf(stderr, "Storage is nand\n");
	}
	fprintf(stderr, "partition_size_pc: %s, 0x%llx\n", name, (unsigned long long)offset);
	if (end != 10)
		spd_read_end(io);
	return offset;
}

/* ------------------------------------------------------------------ *
 * read_flash / read_mem / erase_flash: the three commands spd_dump
 * builds on BSL_CMD_READ_FLASH (0x06) and BSL_CMD_ERASE_FLASH (0x0a).
 * Unlike read_part these name no partition -- they take a raw address,
 * which is what makes them useful for the areas the table does not
 * describe (a boot chain's spare blocks, a partition's header, RAM
 * after a loader was sent to it).
 *
 * The 12-byte body is big-endian and identical in both directions:
 *   read_flash addr offset size FILE -> {addr, n, offset}
 *   read_mem   addr size FILE        -> {addr, n, 0}      (spd_dump dump_mem)
 * and the reply is BSL_REP_READ_FLASH (0x93) whose frame length is the
 * byte count, exactly the reply read_part already reads. */
static int raw_read_core(struct spd *io, uint32_t addr, uint32_t offset, uint64_t size,
	const char *out_path, const char *what, int mem_mode)
{
	FILE *fo;
	uint64_t done = 0;
	int step = io->step;
	int bad = 0;
	struct tty_bar bar;

	fo = fopen(out_path, "wb");
	if (!fo) {
		fprintf(stderr, "open %s: %s\n", out_path, strerror(errno));
		return -1;
	}
	tty_bar_init(&bar, size, 0, io->dry);
	while (done < size) {
		uint8_t req[12];
		uint64_t left = size - done;
		uint32_t n = left > (uint64_t)step ? (uint32_t)step : (uint32_t)left;
		unsigned t, plen = 0;
		const uint8_t *p;
		int got;

		if (spd_interrupted) {
			tty_bar_clear(&bar);
			fclose(fo);
			fprintf(stderr, "interrupted; stopped %s at %llu of %llu bytes (%s left as-is)\n",
				what, (unsigned long long)done, (unsigned long long)size, out_path);
			return -1;
		}
		/* dump_flash sends a fixed address and a moving offset; dump_mem
		 * sends the moving address and a zero offset (spd_dump.c
		 * dump_mem: WRITE32_BE(data, offset), WRITE32_BE(data + 2, 0)).
		 * The loader reads from field1 + field3 either way, so the two
		 * are the same request -- but the frames are what a phone sees,
		 * and only one of the two spellings is the reference's. */
		wr32be(req, mem_mode ? addr + (uint32_t)done : addr);
		wr32be(req + 4, n);
		wr32be(req + 8, mem_mode ? 0 : offset + (uint32_t)done);
		spd_encode(io, BSL_CMD_READ_FLASH, req, 12);
		if (spd_send(io) < 0) {
			tty_bar_clear(&bar);
			spd_die("send failed during read");
		}
		got = spd_recv(io, io->usb.timeout_ms);
		if (got == 0) {
			tty_bar_clear(&bar);
			spd_die("timeout during read");
		}
		if (got < 0) {
			tty_bar_clear(&bar);
			spd_die("device reset during read; this read was not resumed");
		}
		t = spd_type(io);
		if (t != BSL_REP_READ_FLASH) {
			/* spd_dump prints "unexpected response" and breaks. */
			tty_bar_clear(&bar);
			fprintf(stderr, "%s: response 0x%04x at 0x%08x+%llu\n", what, t, addr,
				(unsigned long long)(offset + done));
			bad = 1;
			break;
		}
		p = spd_payload(io, &plen);
		if (plen > n) {
			tty_bar_clear(&bar);
			spd_die("device returned more than requested");
		}
		if (fwrite(p, 1, plen, fo) != plen) {
			tty_bar_clear(&bar);
			spd_die("write failed");
		}
		done += plen;
		tty_bar_update(&bar, done);
		if (plen != n)
			break; /* short read: the device has no more to give here */
	}
	tty_bar_finish(&bar, done, !bad && done == size);
	if (fclose(fo) != 0) {
		fprintf(stderr, "close %s: %s\n", out_path, strerror(errno));
		bad = 1;
	}
	fprintf(stderr, "%s: 0x%08x+%llu -> %s: %llu of %llu bytes%s\n", what, addr,
		(unsigned long long)offset, out_path, (unsigned long long)done,
		(unsigned long long)size, (bad || done != size) ? " (INCOMPLETE)" : "");
	return (!bad && done == size) ? 0 : -1;
}

/* spd_dump refuses these with `if ((addr | size | offset | (addr + offset +
 * size)) >> 32)` -- the opcode's fields are 32-bit. Spelled out rather than
 * copied so the sum cannot wrap its way past the test. */
static int over32(uint64_t a, uint64_t b, uint64_t c, const char *what)
{
	if (a > 0xffffffffu || b > 0xffffffffu || c > 0xffffffffu || a + b + c > 0xffffffffu) {
		fprintf(stderr, "%s: 32-bit limit reached (0x%llx 0x%llx 0x%llx)\n", what,
			(unsigned long long)a, (unsigned long long)b, (unsigned long long)c);
		return 1;
	}
	return 0;
}

int spd_dump_flash(struct spd *io, uint64_t addr, uint64_t offset, uint64_t size, const char *out_path)
{
	if (over32(addr, offset, size, "read_flash"))
		return -1;
	return raw_read_core(io, (uint32_t)addr, (uint32_t)offset, size, out_path, "read_flash", 0);
}

int spd_dump_mem(struct spd *io, uint64_t addr, uint64_t size, const char *out_path)
{
	if (over32(addr, size, 0, "read_mem"))
		return -1;
	return raw_read_core(io, (uint32_t)addr, 0, size, out_path, "read_mem", 1);
}

/* BSL_CMD_ERASE_FLASH: 8 big-endian bytes, address then size. spd_dump
 * ERR_EXITs on the 32-bit overflow and otherwise prints "Erase Flash Done"
 * when the loader acks. Returns 0 on ACK. */
int spd_erase_flash(struct spd *io, uint64_t addr, uint64_t size)
{
	uint8_t req[8];

	if (over32(addr, size, 0, "erase_flash"))
		return -1;
	wr32be(req, (uint32_t)addr);
	wr32be(req + 4, (uint32_t)size);
	spd_encode(io, BSL_CMD_ERASE_FLASH, req, 8);
	if (spd_check_ok(io)) {
		fprintf(stderr, "erase_flash: the loader refused 0x%08x+0x%llx\n", (uint32_t)addr,
			(unsigned long long)size);
		return -1;
	}
	fprintf(stderr, "erase_flash: 0x%08x+0x%llx done\n", (uint32_t)addr, (unsigned long long)size);
	return 0;
}

/* A misc write can rewrite the slot bytes, so the cached answer goes. Every
 * path into a partition ends at a write primitive that calls this. */
static void part_written(struct spd *io, const char *name)
{
	if (!strcmp(name, "misc"))
		spd_slot_forget(io);
}

static int send_with_timeout(struct spd *io, int ms)
{
	int saved = io->usb.timeout_ms;
	int rc;
	if (ms > saved)
		io->usb.timeout_ms = ms;
	rc = spd_send(io);
	io->usb.timeout_ms = saved;
	return rc;
}

const struct spd_src_hooks *spd_src_hooks;

int spd_write_part(struct spd *io, const char *name, const char *path)
{
	FILE *fi;
	uint64_t len, off = 0, ev_last = 0;
	int step = io->step;
	int chunk_ms = io->usb.timeout_ms > 15000 ? io->usb.timeout_ms : 15000;
	int src = -1; /* P0-4: confirm-plan source handle */
	struct tty_bar bar;

	if (spd_src_hooks) {
		fi = spd_src_hooks->open(path, &src);
		if (!fi)
			return -1;
	} else {
		fi = fopen(path, "rb");
	}
	if (!fi) {
		fprintf(stderr, "open %s: %s\n", path, strerror(errno));
		return -1;
	}
	if (fseeko(fi, 0, SEEK_END) != 0)
		spd_die("fseek");
	{
		off_t nsz = ftello(fi);
		/* A failed ftello is -1. Casting that to uint64_t would start a huge write. */
		if (nsz < 0)
			spd_die("ftell");
		len = (uint64_t)nsz;
	}
	if (fseeko(fi, 0, SEEK_SET) != 0)
		spd_die("fseek");
	/* spd_dump waits 100s per chunk when the file is an Android sparse image.
	 * The container is still sent as raw bytes. Other writes stay at 15s. */
	{
		int sparse = 0;
		if (len >= 4) {
			uint8_t mag[4];
			if (fread(mag, 1, 4, fi) != 4)
				spd_die("short read");
			sparse = mag[0] == 0x3a && mag[1] == 0xff && mag[2] == 0x26 && mag[3] == 0xed;
			if (fseeko(fi, 0, SEEK_SET) != 0)
				spd_die("fseek");
		}
		if (sparse) {
			chunk_ms = io->usb.timeout_ms > 100000 ? io->usb.timeout_ms : 100000;
			fprintf(stderr, "write %s: sparse image, waiting up to %d ms per chunk\n",
				name, chunk_ms);
		}
	}
	fprintf(stderr, "write %s: %llu bytes from %s\n", name, (unsigned long long)len, path);

	part_written(io, name);
	spd_select_part(io, name, len, BSL_CMD_START_DATA);
	if (spd_wait_ack_timeout(io, chunk_ms, 0)) {
		/* spd_dump's load_partition closes the file and returns on a
		 * refused START -- no END_DATA, since the loader never entered
		 * the transfer. Returning instead of exiting lets the caller
		 * report this partition and stop cleanly. */
		fclose(fi);
		return -1;
	}
	tty_bar_init(&bar, len, 0, io->dry);
	if (io->rawdata_mode > 0 && io->da_rawdata > 0 && !io->sprd4) {
		size_t raw_step = io->da_flush_size ? ((size_t)io->da_flush_size << 10) : (size_t)step;
		uint8_t *rawbuf;
		int use_raw = 1;

		if (raw_step == 0 || raw_step > (16u << 20))
			raw_step = 0xf800;
		if (io->rawdata_mode >= 2) {
			spd_encode(io, BSL_CMD_MIDST_RAW_START2, NULL, 0);
			if (spd_check_ok(io)) {
				io->rawdata_mode = 0;
				use_raw = 0;
			}
		}
		if (use_raw) {
			rawbuf = malloc(raw_step);
			if (!rawbuf)
				spd_die("out of memory");
			for (off = 0; off < len; ) {
				uint64_t left = len - off;
				size_t n = left > (uint64_t)raw_step ? raw_step : (size_t)left;
				if (spd_interrupted) {
					tty_bar_clear(&bar);
					free(rawbuf);
					fclose(fi);
					fprintf(stderr, "interrupted; stopped write at %llu of %llu bytes into '%s'"
						" (partition is now incomplete)\n",
						(unsigned long long)off, (unsigned long long)len, name);
					spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
					(void)spd_wait_ack_timeout(io, chunk_ms, 1);
					return -1;
				}
				if (io->rawdata_mode == 1) {
					uint8_t hdr[12];
					wr32le(hdr, (uint32_t)off);
					wr32le(hdr + 4, (uint32_t)(off >> 32));
					wr32le(hdr + 8, (uint32_t)n);
					spd_encode(io, BSL_CMD_MIDST_RAW_START, hdr, 12);
					if (spd_check_ok(io)) {
						free(rawbuf);
						if (off == 0) {
							io->rawdata_mode = 0;
							goto fallback_write;
						}
						tty_bar_clear(&bar);
						fclose(fi);
						spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
						(void)spd_wait_ack_timeout(io, chunk_ms, 1);
						return -1;
					}
				}
				if (fread(rawbuf, 1, n, fi) != n) {
					tty_bar_clear(&bar);
					spd_die("short read");
				}
				if (src >= 0)
					spd_src_hooks->update(src, rawbuf, n);
				io->enc_len = 0;
				if (io->dry) {
					printf("DRY RAW_DATA len=%zu\n", n);
					fflush(stdout);
					io->last_type = BSL_CMD_MIDST_DATA;
				} else {
					int saved_to = io->usb.timeout_ms;
					int src_rc;
					if (chunk_ms > saved_to)
						io->usb.timeout_ms = chunk_ms;
					src_rc = spd_usb_bulk_send(&io->usb, rawbuf, (int)n);
					io->usb.timeout_ms = saved_to;
					if (src_rc < 0) {
						tty_bar_clear(&bar);
						free(rawbuf);
						spd_die("send failed during rawdata write");
					}
				}
				{
					int got = spd_recv_once(io, chunk_ms);
					if (got == 0) {
						tty_bar_clear(&bar);
						free(rawbuf);
						spd_die("timeout during write");
					}
					if (got < 0) {
						tty_bar_clear(&bar);
						free(rawbuf);
						spd_die("device reset during write; this write was not resumed");
					}
				}
				if (spd_type(io) != BSL_REP_ACK) {
					tty_bar_clear(&bar);
					fprintf(stderr, "write response 0x%04x at offset %llu\n",
						spd_type(io), (unsigned long long)off);
					free(rawbuf);
					fclose(fi);
					spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
					(void)spd_wait_ack_timeout(io, chunk_ms, 1);
					return -1;
				}
				off += n;
				SPD_EV_PROGRESS("write", name, off, len, &ev_last);
				tty_bar_update(&bar, off);
			}
			free(rawbuf);
			goto write_end_data;
		}
	}
fallback_write:
	for (off = 0; off < len; ) {
		uint64_t left = len - off;
		size_t n = left > (uint64_t)step ? (size_t)step : (size_t)left;
		if (spd_interrupted) {
			tty_bar_clear(&bar);
			fclose(fi);
			fprintf(stderr, "interrupted; stopped write at %llu of %llu bytes into '%s'"
				" (partition is now incomplete)\n",
				(unsigned long long)off, (unsigned long long)len, name);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_wait_ack_timeout(io, chunk_ms, 1);
			return -1;
		}
		if (fread(io->temp, 1, n, fi) != n) {
			tty_bar_clear(&bar);
			spd_die("short read");
		}
		if (src >= 0)
			spd_src_hooks->update(src, io->temp, n);
		spd_encode(io, BSL_CMD_MIDST_DATA, io->temp, n);
		if (send_with_timeout(io, chunk_ms) < 0) {
			tty_bar_clear(&bar);
			spd_die("send failed during write");
		}
		{
			int got = spd_recv(io, chunk_ms);
			if (got == 0) {
				tty_bar_clear(&bar);
				spd_die("timeout during write");
			}
			if (got < 0) {
				tty_bar_clear(&bar);
				spd_die("device reset during write; this write was not resumed");
			}
		}
		if (spd_type(io) != BSL_REP_ACK) {
			/* Break like spd_dump's load_partition, still send END_DATA, then fail. */
			tty_bar_clear(&bar);
			fprintf(stderr, "write response 0x%04x at offset %llu\n",
				spd_type(io), (unsigned long long)off);
			fclose(fi);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_wait_ack_timeout(io, chunk_ms, 1);
			return -1;
		}
		off += n;
		SPD_EV_PROGRESS("write", name, off, len, &ev_last);
		tty_bar_update(&bar, off);
	}
write_end_data:
	tty_bar_finish(&bar, off, off == len);
	fclose(fi);
	spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
	/* END_DATA still goes out (the loader is not left mid-transfer),
	 * but a run whose bytes were not the planned image stops here. */
	if (src >= 0 && spd_src_hooks->final(src, name)) {
		(void)spd_wait_ack_timeout(io, chunk_ms, 1);
		return -1;
	}
	if (spd_wait_ack_timeout(io, chunk_ms, 0)) {
		return -1;
	}
	return 0;
}

int spd_write_part_buf(struct spd *io, const char *name, const uint8_t *buf, size_t len)
{
	uint64_t off = 0, ev_last = 0;
	int step = io->step;
	int chunk_ms = io->usb.timeout_ms > 15000 ? io->usb.timeout_ms : 15000;
	struct tty_bar bar;

	if (!buf) {
		fprintf(stderr, "write-part-buf: null buffer\n");
		return -1;
	}
	if (len >= 4 && buf[0] == 0x3a && buf[1] == 0xff && buf[2] == 0x26 && buf[3] == 0xed) {
		chunk_ms = io->usb.timeout_ms > 100000 ? io->usb.timeout_ms : 100000;
		fprintf(stderr, "write %s: sparse image, waiting up to %d ms per chunk\n",
			name, chunk_ms);
	}
	fprintf(stderr, "write %s: %zu bytes from buffer\n", name, len);

	part_written(io, name);
	spd_select_part(io, name, (uint64_t)len, BSL_CMD_START_DATA);
	if (spd_wait_ack_timeout(io, chunk_ms, 0)) {
		/* As in spd_write_part: the reference returns without END_DATA
		 * when the loader refuses the START. */
		return -1;
	}
	tty_bar_init(&bar, (uint64_t)len, 0, io->dry);
	for (off = 0; off < (uint64_t)len; ) {
		uint64_t left = (uint64_t)len - off;
		size_t n = left > (uint64_t)step ? (size_t)step : (size_t)left;
		if (spd_interrupted) {
			tty_bar_clear(&bar);
			fprintf(stderr, "interrupted; stopped write at %llu of %llu bytes into '%s'"
				" (partition is now incomplete)\n",
				(unsigned long long)off, (unsigned long long)len, name);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_wait_ack_timeout(io, chunk_ms, 1);
			return -1;
		}
		spd_encode(io, BSL_CMD_MIDST_DATA, buf + off, n);
		if (send_with_timeout(io, chunk_ms) < 0) {
			tty_bar_clear(&bar);
			spd_die("send failed during write");
		}
		{
			int got = spd_recv(io, chunk_ms);
			if (got == 0) {
				tty_bar_clear(&bar);
				spd_die("timeout during write");
			}
			if (got < 0) {
				tty_bar_clear(&bar);
				spd_die("device reset during write; this write was not resumed");
			}
		}
		if (spd_type(io) != BSL_REP_ACK) {
			tty_bar_clear(&bar);
			fprintf(stderr, "write response 0x%04x at offset %llu\n",
				spd_type(io), (unsigned long long)off);
			spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
			(void)spd_wait_ack_timeout(io, chunk_ms, 1);
			return -1;
		}
		off += n;
		SPD_EV_PROGRESS("write", name, off, (uint64_t)len, &ev_last);
		tty_bar_update(&bar, off);
	}
	tty_bar_finish(&bar, off, off == (uint64_t)len);
	spd_encode(io, BSL_CMD_END_DATA, NULL, 0);
	if (spd_wait_ack_timeout(io, chunk_ms, 0)) {
		return -1;
	}
	return 0;
}

int spd_erase_part(struct spd *io, const char *name)
{
	int erase_ms = io->usb.timeout_ms > 15000 ? io->usb.timeout_ms : 15000;
	spd_select_part(io, name, 0, BSL_CMD_ERASE_FLASH);
	if (spd_wait_ack_timeout(io, erase_ms, 0))
		return -1;
	/* An erased misc no longer holds the bootloader_control block, so the
	 * cached slot answer is not the device's any more. */
	if (!strcmp(name, "misc"))
		spd_slot_forget(io);
	fprintf(stderr, "erased %s\n", name);
	return 0;
}
