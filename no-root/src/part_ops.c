#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64

#include "cli_priv.h"
#include "events.h"
#include "plan.h"
#include "sha256.h"
#include "writecmd.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>


/* The chip an exec stub address belongs to (the release package's stubs, by
 * address), or NULL for an address this tree does not ship a stub for. */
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

/* M4: FDL1's load address for that chip. A stub built for one BootROM run
 * behind another chip's FDL1 address jumps into the wrong memory map. */
uint32_t spd_exec_chip_fdl1(const char *chip)
{
	if (!chip)
		return 0;
	if (!strcmp(chip, "ums9230"))
		return 0x65000800u;
	if (!strcmp(chip, "ums512"))
		return 0x5500u;
	return 0x5000u; /* sc9863a */
}

void spd_do_fdl(struct spd *io, int line, const char *path, uint32_t addr)
{
	if (io->fdl_stage == 0 && io->exec_addr) {
		const char *chip = spd_exec_chip(io->exec_addr);
		uint32_t want = spd_exec_chip_fdl1(chip);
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
		if (spd_keep_charge_on() && !spd_keep_charge(io))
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

void spd_do_ping(struct spd *io, int line, int fdl)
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


int spd_erase_refused(const char *name)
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
int spd_file_size(const char *path, uint64_t *out)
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
	int part_slot;
	if (strcmp(name, "misc") == 0)
		return spd_write_misc_image(io, yes, path, 1);
	spd_authorize_write(yes, "write", name, NULL, 0);
	part_slot = io->nparts > 0 ? spd_active_slot(io) : 0;
	if (spd_write_named(io, name, path, part_slot))
		return -1;
	return spd_plan_readback(io, name, part_slot, path);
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
const char *spd_find_exec_file(const char *self_path, uint32_t addr)
{
	static char out[1024];
	char name[64], dir[512];
	const char *slash, *chip = spd_exec_chip(addr);
	/* L6: only the folder of the chip the address belongs to -- fdl/<chip>/,
	 * package-relative, then from the working directory. A stray
	 * custom_exec_no_verify_*.bin in the working directory or under another
	 * chip is not looked at; an address this tree ships no stub for has no
	 * default at all (name the FILE). */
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
