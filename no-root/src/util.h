#ifndef SPDHOST_UTIL_H
#define SPDHOST_UTIL_H

#include <stddef.h>
#include <stdint.h>
#include <time.h>

#ifndef SPDHOST_VERSION
#define SPDHOST_VERSION "2.0.0"
#endif

struct spd;

/* Monotonic clock in milliseconds (inline so standalone unit-test builds of
 * events.c, proto.c, and usb.c do not need to link util.c). */
static inline long long spd_mono_ms(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (long long)ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

/* 1 when S is exactly 64 lowercase hexadecimal digits (SHA-256). */
int spd_is_hex64(const char *s);

/* Exact index of NAME in io->ptab, or -1 if absent or no table. */
int spd_find_part(const struct spd *io, const char *name);

/* Byte length of regular file PATH via fseeko/ftello. 0 on success, -1 error. */
int spd_file_len(const char *path, uint64_t *out);

/* SHA-256 (lowercase 64-hex) and byte count of regular file PATH.
 * If BYTES is non-NULL it receives the total bytes hashed. 0 ok, -1 error. */
int spd_hash_file(const char *path, char hex[65], uint64_t *bytes);

/* Parse the last "0X" (else last "0x") hex address from a loadfdl filename.
 * 0 on success (*OUT set), -1 on error (human message written to ERR if given). */
int spd_parse_loadfdl_addr(const char *path, uint32_t *out, char *err, size_t errsz);

/* Parse the hex address from a custom_exec_no_verify_<hex> basename.
 * Returns the parsed 32-bit address, or 0 if not present. */
uint32_t spd_parse_loadexec_addr(const char *path);

#endif
