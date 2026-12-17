#ifndef SPD_PROTO_PRIV_H
#define SPD_PROTO_PRIV_H

/* Internal protocol constants and cross-module helpers shared across
 * proto.c, proto_io.c, proto_repart.c, and proto_ptab.c. */
#include "proto.h"

#include <stddef.h>
#include <stdint.h>

#define BSL_CMD_CONNECT 0x00
#define BSL_CMD_START_DATA 0x01
#define BSL_CMD_MIDST_DATA 0x02
#define BSL_CMD_END_DATA 0x03
#define BSL_CMD_EXEC_DATA 0x04
#define BSL_CMD_NORMAL_RESET 0x05
#define BSL_CMD_READ_FLASH 0x06
#define BSL_CMD_ERASE_FLASH 0x0a
#define BSL_CMD_READ_FLASH_INFO 0x0d
#define BSL_CMD_DISABLE_TRANSCODE 0x21
#define BSL_CMD_ENABLE_RAW_DATA 0x28
#define BSL_CMD_REPARTITION 0x0b
#define BSL_CMD_KEEP_CHARGE 0x13
#define BSL_CMD_READ_START 0x10
#define BSL_CMD_READ_MIDST 0x11
#define BSL_CMD_READ_END 0x12
#define BSL_CMD_POWER_OFF 0x17
#define BSL_CMD_READ_CHIP_UID 0x1a
#define BSL_CMD_READ_PARTITION 0x2d
#define BSL_CMD_MIDST_RAW_START 0x31
#define BSL_CMD_MIDST_RAW_START2 0x33
#define BSL_CMD_CHECK_BAUD 0x7e

#define BSL_REP_ACK 0x80
#define BSL_REP_VER 0x81
#define BSL_REP_VERIFY_ERROR 0x8b
#define BSL_REP_READ_FLASH 0x93
#define BSL_REP_INCOMPATIBLE_PARTITION 0x96
#define BSL_REP_READ_FLASH_INFO 0x9b
#define BSL_REP_READ_CHIP_UID 0xab
#define BSL_REP_READ_PARTITION 0xba
#define BSL_REP_UNSUPPORTED_COMMAND 0xfe
#define BSL_REP_LOG 0xff

static inline void wr16be(uint8_t *p, unsigned v)
{
	p[0] = (uint8_t)(v >> 8);
	p[1] = (uint8_t)v;
}

static inline void wr32be(uint8_t *p, uint32_t v)
{
	p[0] = (uint8_t)(v >> 24);
	p[1] = (uint8_t)(v >> 16);
	p[2] = (uint8_t)(v >> 8);
	p[3] = (uint8_t)v;
}

static inline void wr32le(uint8_t *p, uint32_t v)
{
	p[0] = (uint8_t)v;
	p[1] = (uint8_t)(v >> 8);
	p[2] = (uint8_t)(v >> 16);
	p[3] = (uint8_t)(v >> 24);
}

static inline uint32_t rd32be(const uint8_t *p)
{
	return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) |
		((uint32_t)p[2] << 8) | (uint32_t)p[3];
}

static inline unsigned rd16be(const uint8_t *p)
{
	return ((unsigned)p[0] << 8) | p[1];
}

static inline uint32_t rd32le(const uint8_t *p)
{
	return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
		((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static inline uint64_t rd64le(const uint8_t *p)
{
	return (uint64_t)rd32le(p) | ((uint64_t)rd32le(p + 4) << 32);
}

/* proto.c */
void spd_die(const char *msg);
int spd_recv_once(struct spd *io, int timeout_ms);
int spd_wait_ack(struct spd *io, int quiet);
int spd_wait_ack_timeout(struct spd *io, int timeout_ms, int quiet);

/* proto_io.c */
int spd_put_name(uint8_t *dst, size_t nchars, const char *name);
void spd_select_part(struct spd *io, const char *name, uint64_t size, unsigned cmd);
int spd_read_part_q(struct spd *io, const char *name, uint64_t offset, uint64_t size,
	const char *out_path, uint8_t *mem, int quiet);
void spd_read_end(struct spd *io);

#endif
