#ifndef SPD_CLI_PRIV_H
#define SPD_CLI_PRIV_H

/* Internal declarations shared across main.c, gates.c, misc_ops.c,
 * part_ops.c, and plan_cli.c. */
#include "dumpcmd.h"
#include "ops.h"
#include "proto.h"

#include <stddef.h>
#include <stdint.h>

#define SPDHOST_PROTOCOL 1
#define SPD_MISC_BCB_LEN 2048u

struct spd_popts {
	int step, step_set, spd_dump_slot, keep_going;
	const char *part_xml_dir;
	const char *self_path;
};

/* main.c utilities */
uint64_t spd_parse_size(const char *str);
uint64_t spd_parse_size_ubi(const struct spd *io, const char *str);
void spd_need_fdl2(struct spd *io, const char *cmd);
void spd_need_fdl1(struct spd *io, const char *cmd);
const char *spd_cmd_alias(const char *s);
int spd_is_command(const char *s);
int spd_cmd_arity(int argc, char **argv, int j);
int spd_need(int argc, int i, int n, const char *what);
const char *spd_build_sha(void);
const char *spd_build_dirty(void);
void spd_ev_stage(const struct spd *io);

/* gates.c */
extern const char *spd_confirm_token;
extern int spd_dangerous_ok;
extern int spd_cur_argi;
extern int spd_g_argc;
extern char **spd_g_argv;
int spd_confirm_ask(int yes, const char *verb, const char *name);
void spd_confirm(int yes, const char *verb, const char *name);
void spd_confirm_dangerous(const char *what, const char *key);
void spd_authorize_write(int yes, const char *verb, const char *name,
	const uint8_t *buf, size_t len);

/* misc_ops.c */
extern int spd_dump_slot;
uint8_t *spd_load_small_file(const char *path, size_t *len, size_t cap);
int spd_have_part(struct spd *io, const char *name);
void spd_status_note(const char *key, const char *val);
void spd_status_misc_bytes(void);
int spd_end_session(struct spd *io, unsigned type);
void spd_build_bcb(uint8_t buf[SPD_MISC_BCB_LEN], int kind);
int spd_do_reboot_bcb(struct spd *io, int yes, int kind);
int spd_write_misc_image(struct spd *io, int yes, const char *path, int gate);
void spd_set_active_desc(char which, int bcb_kind, char *out, size_t cap);
int spd_set_active_slot(struct spd *io, int yes, char which, int gate, int bcb_kind);
int spd_misc_backup_expect(struct spd *io, const char *out, const char *want);
int spd_run_ops_misc(struct spd *io, const struct spd_ops_misc_args *a, int yes);

/* part_ops.c */
extern const char *spd_save_dir;
extern int spd_keep_charge_opt;
int spd_keep_charge_on(void);
const char *spd_exec_chip(uint32_t ea);
const char *spd_exec_chip_from_path(const char *path);
const char *spd_exec_chip_for(uint32_t ea, const char *path);
uint32_t spd_exec_chip_fdl1(const char *chip);
const char *spd_find_exec_file(const char *self_path, uint32_t addr);
const char *spd_find_exec_file_hint(const char *self_path, uint32_t addr, const char *chip_hint);
void spd_do_fdl(struct spd *io, int line, const char *path, uint32_t addr);
void spd_do_ping(struct spd *io, int line, int fdl);
int spd_erase_refused(const char *name);
int spd_do_write_part(struct spd *io, int yes, const char *name, const char *path);
const char *spd_frp_base(struct spd *io);
void spd_frp_base_refused(void);
int spd_frp_reset(struct spd *io, const char *out);
int spd_danger_erase(struct spd *io, const char *name);
int spd_run_write_plan(struct spd *io, int yes, const char *dir, int force_ab, int flash_each);

/* plan_cli.c */
extern int spd_plan_mode;
extern struct spd *spd_plan_io;
extern const char *spd_plan_self_path;
int spd_plan_command(int argc, char **argv, int first, const struct spd_popts *o);
int spd_plan_execute_start(const char *sha, int argc, char **argv, int first,
	const struct spd_popts *o);
void spd_plan_gate(int cls, const char *verb, const char *name,
	const uint8_t *buf, size_t len);
int spd_plan_readback(struct spd *io, const char *name, int slot, const char *path);

#endif
