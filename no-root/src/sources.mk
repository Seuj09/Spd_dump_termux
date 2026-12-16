# Single source of truth for spdhost C sources and headers.
# Included by no-root/Makefile and parsed by no-root/scripts/cross-arm32.sh
# and no-root/tests/lib-build.sh.
SPDHOST_SRCS = \
	src/main.c \
	src/gates.c \
	src/misc_ops.c \
	src/part_ops.c \
	src/plan_cli.c \
	src/usb.c \
	src/usb_list.c \
	src/proto.c \
	src/proto_io.c \
	src/proto_repart.c \
	src/proto_ptab.c \
	src/dumpcmd.c \
	src/writecmd.c \
	src/sha256.c \
	src/dhtb.c \
	src/pac.c \
	src/events.c \
	src/plan.c \
	src/loaders.c \
	src/ops.c \
	src/util.c

SPDHOST_HDRS = \
	src/cli_priv.h \
	src/usb.h \
	src/usb_list.h \
	src/proto.h \
	src/proto_priv.h \
	src/dumpcmd.h \
	src/writecmd.h \
	src/sha256.h \
	src/dhtb.h \
	src/pac.h \
	src/events.h \
	src/plan.h \
	src/loaders.h \
	src/ops.h \
	src/util.h
