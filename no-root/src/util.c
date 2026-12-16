#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#include "util.h"
#include "proto.h"
#include "sha256.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

int spd_is_hex64(const char *s)
{
	size_t k;

	if (!s)
		return 0;
	for (k = 0; s[k]; k++)
		if (!((s[k] >= '0' && s[k] <= '9') || (s[k] >= 'a' && s[k] <= 'f')))
			return 0;
	return k == 64;
}

int spd_find_part(const struct spd *io, const char *name)
{
	int i;

	if (!io || !io->ptab || !name)
		return -1;
	for (i = 0; i < io->nparts; i++)
		if (strcmp(io->ptab[i].name, name) == 0)
			return i;
	return -1;
}

int spd_file_len(const char *path, uint64_t *out)
{
	FILE *f;
	off_t n;

	if (!path || !out)
		return -1;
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

int spd_hash_file(const char *path, char hex[65], uint64_t *bytes)
{
	struct sha256_ctx c;
	uint8_t buf[65536];
	uint64_t total = 0;
	struct stat st;
	int fd;

	if (bytes)
		*bytes = 0;
	if (!path || !hex)
		return -1;
	fd = open(path, O_RDONLY | O_CLOEXEC);
	if (fd < 0)
		return -1;
	if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
		close(fd);
		errno = EINVAL;
		return -1;
	}
	sha256_init(&c);
	for (;;) {
		ssize_t r = read(fd, buf, sizeof(buf));
		if (r < 0 && errno == EINTR)
			continue;
		if (r < 0) {
			int e = errno;
			close(fd);
			errno = e;
			return -1;
		}
		if (r == 0)
			break;
		sha256_update(&c, buf, (size_t)r);
		total += (uint64_t)r;
	}
	close(fd);
	sha256_final_hex(&c, hex);
	if (bytes)
		*bytes = total;
	return 0;
}

int spd_parse_loadfdl_addr(const char *path, uint32_t *out, char *err, size_t errsz)
{
	const char *p, *last = NULL;
	unsigned long a;

	if (!path || !out)
		return -1;
	for (p = path; (p = strstr(p, "0X")) != NULL; p += 2)
		last = p;
	if (!last)
		for (p = path; (p = strstr(p, "0x")) != NULL; p += 2)
			last = p;
	if (!last) {
		if (err && errsz)
			snprintf(err, errsz, "loadfdl: \"0x\" not found in name of %s", path);
		return -1;
	}
	errno = 0;
	a = strtoul(last, NULL, 16);
	if (errno == ERANGE || a > 0xffffffffUL) {
		if (err && errsz)
			snprintf(err, errsz, "loadfdl: address in %s does not fit in 32 bits", last);
		return -1;
	}
	*out = (uint32_t)a;
	return 0;
}

uint32_t spd_parse_loadexec_addr(const char *path)
{
	const char *base;
	char straddr[9] = { 0 };

	if (!path)
		return 0;
	base = strrchr(path, '/');
	base = base ? base + 1 : path;
	if (sscanf(base, "custom_exec_no_verify_%8[0-9a-fA-F]", straddr) == 1)
		return (uint32_t)strtoul(straddr, NULL, 16);
	return 0;
}
