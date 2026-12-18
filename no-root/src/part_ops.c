#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64

#include "cli_priv.h"
#include "events.h"
#include "plan.h"
#include "sha256.h"
#include "util.h"
#include "writecmd.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>


/* The chip an exec stub address belongs to by default, or NULL.
 * Note: ums512 and ums312 share 0x3ee8/0x3f48; callers with a stub or loader
 * path should use spd_exec_chip_for() / spd_exec_chip_from_path(). */
const char *spd_exec_chip(uint32_t ea)
{
	if ((ea & 0xffff0000u) == 0x65010000u)
		return "ums9230";
	if (ea == 0x3ee8 || ea == 0x3f48)
		return "ums512";
	if (ea == 0x4ee8 || ea == 0x4f48)
		return "sc9863a";
	return NULL;
}

const char *spd_exec_chip_from_path(const char *path)
{
	static const char *const socs[] = { "ums9230", "ums512", "ums312", "sc9863a" };
	const char *p;
	size_t k;

	if (!path)
		return NULL;
	p = strstr(path, "/fdl/");
	if (p)
		p += 5;
	else if (!strncmp(path, "fdl/", 4))
		p = path + 4;
	else
		return NULL;
	for (k = 0; k < sizeof(socs) / sizeof(socs[0]); k++) {
		size_t n = strlen(socs[k]);
		if (!strncmp(p, socs[k], n) && p[n] == '/')
			return socs[k];
	}
	return NULL;
}

const char *spd_exec_chip_for(uint32_t ea, const char *path)
{
	const char *by_path = spd_exec_chip_from_path(path);
	if (by_path)
		return by_path;
	return spd_exec_chip(ea);
}

/* FDL1's load address for a shipped chip, or 0 if unknown. */
uint32_t spd_exec_chip_fdl1(const char *chip)
{
	if (!chip)
		return 0;
	if (!strcmp(chip, "ums9230"))
		return 0x65000800u;
	if (!strcmp(chip, "ums512") || !strcmp(chip, "ums312"))
		return 0x5500u;
	if (!strcmp(chip, "sc9863a"))
		return 0x5000u;
	return 0;
}

static void fdl2_finish(struct spd *io)
{
	if (spd_exec(io, 15000, 1))
		exit(1);
	io->fdl_stage = 2;
	fprintf(stderr, "FDL2 is running\n");
	spd_flash_info(io);
	if (io->storage == SPD_STORAGE_NAND)
		fprintf(stderr, "Storage is nand\n");
	else
		spd_parts_ensure(io);
}

void spd_do_fdl(struct spd *io, int line, const char *path, uint32_t addr)
{
	if (io->fdl_stage == 0 && io->exec_addr) {
		const char *chip = spd_exec_chip_for(io->exec_addr, io->exec_file);
		uint32_t want = spd_exec_chip_fdl1(chip);
		if (chip && want && addr != want) {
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
			if (spd_check_baud(io, 1, 4))
				exit(1);
			if (spd_connect(io))
				exit(1);
			io->linked = 1;
		}
		if (io->sprd4) {
			/* H1: SPRD4 one-loader device (spd_dump.c:451, 657-699):
			 * BootROM carries FDL1 internally; skip uploading FDL1 bytes
			 * and execute directly via BSL_CMD_EXEC_DATA. */
			fprintf(stderr, "SPRD4: skipping FDL1 upload, executing built-in loader\n");
			if (spd_exec(io, io->usb.timeout_ms > 3000 ? io->usb.timeout_ms : 3000, 0))
				exit(1);
		} else if (io->exec_addr && io->exec_v2) {
			if (spd_send_loader_appended(io, path, addr, io->exec_file, io->exec_addr))
				exit(1);
		} else {
			if (spd_send_loader(io, path, addr))
				exit(1);
			if (io->exec_addr) {
				if (spd_send_exec_file(io, io->exec_file, io->exec_addr))
					exit(1);
			} else if (spd_exec(io, io->usb.timeout_ms > 3000 ? io->usb.timeout_ms : 3000, 0)) {
				exit(1);
			}
		}
		io->flags &= ~SPD_F_CRC16;
		if (spd_check_baud_loader(io))
			exit(1);
		if (spd_connect(io))
			exit(1);
		if (spd_keep_charge_on() && !spd_keep_charge(io))
			fprintf(stderr, "KEEP_CHARGE FDL1\n");
		io->fdl_stage = 1;
		io->linked = 1;
		fprintf(stderr, "FDL1 is running\n");
		if (io->sprd4) {
			/* H1: SPRD4 carries FDL2 internally (spd_dump.c:451, 721, 782):
			 * skip uploading FDL2 bytes and advance cleanly via BSL_CMD_EXEC_DATA. */
			fprintf(stderr, "SPRD4: skipping FDL2 upload, executing built-in loader\n");
			fdl2_finish(io);
		}
	} else if (io->fdl_stage == 1) {
		if (io->sprd4) {
			fprintf(stderr, "SPRD4: skipping FDL2 upload, executing built-in loader\n");
		} else if (spd_send_loader(io, path, addr)) {
			exit(1);
		}
		fdl2_finish(io);
	} else if (io->sprd4) {
		/* Already at FDL2 via SPRD4 one-loader; skip redundant fdl cleanly (spd_dump.c:643). */
		fprintf(stderr, "FDL2 is already running (SPRD4); skipping extra fdl\n");
	} else {
		fprintf(stderr, "only two fdl stages are supported in one run\n");
		exit(1);
	}
}

void spd_do_ping(struct spd *io, int line, int fdl)
{
	io->flags |= SPD_F_TRANSCODE;
	if (fdl)
		io->flags &= ~SPD_F_CRC16;
	else
		io->flags |= SPD_F_CRC16;
	/* BootROM line-state is skipped for `ping --fdl` (device is already past BROM). */
	if (!fdl && line) {
		if (spd_usb_line_state(&io->usb))
			exit(1);
		spd_brom_after_line_state(io);
	}
	if (fdl) {
		if (spd_check_baud_loader(io))
			exit(1);
	} else if (spd_check_baud(io, 1, 4)) {
		exit(1);
	}
	if (spd_connect(io))
		exit(1);
	io->linked = 1;
	if (fdl)
		io->fdl_stage = 1;
}


/* Android bootloader_message: first 0x800 bytes of misc. A/B metadata @0x800. */


int spd_erase_refused(const char *name)
{
	if (!strcmp(name, "persist") || !strcmp(name, "persist_a") || !strcmp(name, "persist_b") ||
		!strcmp(name, "misc") || !strcmp(name, "misc_a") || !strcmp(name, "misc_b") ||
		!strcmp(name, "all") || !strcmp(name, "erase_all") ||
		!strcmp(name, "splloader") || !strcmp(name, "splloader_bak")) {
		fprintf(stderr,
			"erase-part: refusing '%s' (no persist, misc, splloader, or erase-all)\n",
			name);
		return 1;
	}
	return 0;
}

/* `path [DIR]`: where a command that names its own output file puts it.
 * NULL means the current directory, which is what spd_dump's empty savepath
 * means. Read by wof / wov / firstmode. */
const char *spd_save_dir;

/* `spd_keep_charge [0|1]`: spd_dump's own default is 1 (spd_dump.c:155), and the
 * command exists there to turn it off. Sentinel-initialised so the environment
 * can still override the default, the way the other transport knobs work. */
int spd_keep_charge_opt = -1;

int spd_keep_charge_on(void)
{
	if (spd_keep_charge_opt >= 0)
		return spd_keep_charge_opt;
	{
		const char *v = getenv("SPDHOST_NO_KEEP_CHARGE");
		return !(v && v[0] && strcmp(v, "0") != 0);
	}
}


/* write-part NAME FILE, and the tail of wof / wov / firstmode, which build the
 * same kind of image file and then flash it. Every write confirm is here, so
 * no path into a partition can skip the one write-part takes. */
int spd_do_write_part(struct spd *io, int yes, const char *name, const char *path)
{
	int part_slot = io->nparts > 0 ? spd_active_slot(io) : 0;
	char resolved[40];
	uint64_t psz = 0;
	const char *target = name;
	if (io->nparts > 0 && spd_lookup_part(io, name, part_slot, resolved, sizeof(resolved), &psz) == 0)
		target = resolved;
	if (strcmp(target, "misc") == 0) {
		if (strcmp(name, "misc") != 0)
			fprintf(stderr, "write-part: '%s' resolves to misc; routing through the misc backup/verify path\n",
				name);
		return spd_write_misc_image(io, yes, path, 1);
	}
	spd_authorize_write(yes, "write", name, NULL, 0);
	if (spd_write_named(io, name, path, part_slot))
		return -1;
	return spd_plan_readback(io, name, part_slot, path);
}

static int same_file_size(const char *path, uint64_t expect)
{
	uint64_t n = 0;
	if (spd_file_len(path, &n))
		return -1;
	return n == expect ? 0 : -1;
}

/* G10/N3/C7: the partition that holds FRP. SPDHOST_FRP_PART (frp or persist,
 * from `getprop ro.frp.pst`) always wins. A table with only one of the two
 * uses that one. A table with BOTH and no SPDHOST_FRP_PART gives NULL: which
 * one holds FRP is phone-specific (persist also holds DRM keys/calibration on
 * phones whose FRP lives in frp), so the caller refuses and asks instead of
 * guessing. */
const char *spd_frp_base(struct spd *io)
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

void spd_frp_base_refused(void)
{
	const char *env = getenv("SPDHOST_FRP_PART");
	if (env && env[0])
		fprintf(stderr, "frp-reset: ignoring SPDHOST_FRP_PART=%s (use frp or persist)\n", env);
	fprintf(stderr, "frp-reset: this table has both frp and persist; set SPDHOST_FRP_PART"
		" to the one `getprop ro.frp.pst` names (frp or persist). Nothing read or erased.\n");
}

/* Backup the FRP partition (frp, else persist), then erase it. A short or
 * failed read leaves the partition. */
int spd_frp_reset(struct spd *io, const char *out)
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
	base = spd_frp_base(io);
	if (!base) {
		spd_frp_base_refused();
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
		int exact = 0;
		uint64_t probed = spd_check_partition_ex(io, resolved, 1, slot, &exact);
		if (probed && !exact && probed < (2ull << 20))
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

int spd_danger_erase(struct spd *io, const char *name)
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
	listed = spd_find_part(io, name) >= 0;
	if (persist && !listed) {
		fprintf(stderr, "danger-erase: %s is not in the live table; nothing sent\n", name);
		return -1;
	}
	if (spl && io->nparts > 0 && !listed)
		fprintf(stderr, "danger-erase: %s is not in the live table; erasing that name anyway\n", name);
	fprintf(stderr, "DANGEROUS erase: %s\n", name);
	return spd_erase_part(io, name);
}

int spd_run_write_plan(struct spd *io, int yes, const char *dir, int force_ab, int flash_each)
{
	struct spd_op *ops;
	int n = 0, k;
	spd_confirm(yes, flash_each ? "write each named image from" : "write all partitions from", dir);
	ops = spd_plan_writes(io, dir, force_ab, flash_each, &n);
	if (!ops)
		return -1;
	for (k = 0; k < n; k++) {
		if (ops[k].kind == SPD_OP_WRITE && !strcmp(ops[k].name, "misc")) {
			if (spd_write_misc_image(io, yes, ops[k].path, 0)) {
				free(ops);
				return -1;
			}
		} else if (ops[k].kind == SPD_OP_WRITE) {
			int part_slot = ops[k].slot == 'a' ? 1 : ops[k].slot == 'b' ? 2 : 0;
			if (spd_write_named(io, ops[k].name, ops[k].path, part_slot) ||
				spd_plan_readback(io, ops[k].name, part_slot, ops[k].path)) {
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
			if (spd_set_active_slot(io, yes, ops[k].slot, 0, -1)) {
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
const char *spd_find_exec_file_hint(const char *self_path, uint32_t addr, const char *chip_hint)
{
	static char out[1024];
	char name[64], dir[512];
	const char *slash, *chip = chip_hint ? chip_hint : spd_exec_chip(addr);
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
		snprintf(out, sizeof(out), "%.900s/fdl/%s/%s", dir, chip, name);
		if (access(out, R_OK) == 0)
			return out;
		snprintf(out, sizeof(out), "%.900s/../fdl/%s/%s", dir, chip, name);
		if (access(out, R_OK) == 0)
			return out;
	}
	snprintf(out, sizeof(out), "fdl/%s/%s", chip, name);
	if (access(out, R_OK) == 0)
		return out;
	return NULL;
}

const char *spd_find_exec_file(const char *self_path, uint32_t addr)
{
	return spd_find_exec_file_hint(self_path, addr, NULL);
}
