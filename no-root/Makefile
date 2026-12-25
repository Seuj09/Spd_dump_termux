# Native build. Termux arm32 (armv7l/armv8l) and arm64 (aarch64) use the
# same sources. Do not copy the binary from one architecture to the other.
CC ?= cc
CFLAGS ?= -O2 -Wall -Wextra -std=c11 -D_FILE_OFFSET_BITS=64
CFLAGS += -Werror=implicit-function-declaration
CPPFLAGS += $(shell pkg-config --cflags libusb-1.0 2>/dev/null)
LDLIBS += $(shell pkg-config --libs libusb-1.0 2>/dev/null || echo -lusb-1.0)

include src/sources.mk
SRCS = $(SPDHOST_SRCS)
HDRS = $(SPDHOST_HDRS)
BIN = spdhost
PREFIX ?= /usr/local
SPDHOST_VERSION ?= 2.2.2
ARCH := $(shell uname -m)
# P0-2: `spdhost caps` reports the commit it was built from. The stamp file
# is rewritten only when HEAD (or build_dirty) changes, so a new commit relinks the binary and
# an unchanged tree does not. Outside git it says "unknown".
BUILD_SHA := $(shell git rev-parse HEAD 2>/dev/null || echo unknown)
# P0-3: build_dirty=1 when tracked files differ from HEAD (staged or not;
# untracked files do not count). "unknown" when the sha is unknown.
BUILD_DIRTY := $(if $(filter unknown,$(BUILD_SHA)),unknown,$(shell git diff --quiet HEAD -- 2>/dev/null && echo 0 || echo 1))
SHA_STAMP = .build-sha

.PHONY: all clean install cross-arm32 cross-arm64 cross FORCE
all: $(BIN)

$(SHA_STAMP): FORCE
	@[ "$$(cat $@ 2>/dev/null)" = "$(BUILD_SHA) $(BUILD_DIRTY)" ] || echo "$(BUILD_SHA) $(BUILD_DIRTY)" > $@

$(BIN): $(SRCS) $(HDRS) $(SHA_STAMP)
	@echo "spdhost: compiling for $(ARCH)"
	$(CC) $(CFLAGS) $(CPPFLAGS) -DSPDHOST_VERSION='"$(SPDHOST_VERSION)"' \
		-DSPDHOST_BUILD_SHA='"$(BUILD_SHA)"' \
		-DSPDHOST_BUILD_DIRTY='"$(BUILD_DIRTY)"' -o $@ $(SRCS) $(LDLIBS)

clean:
	rm -f $(BIN) $(SHA_STAMP)

install: $(BIN)
	install -d "$(DESTDIR)$(PREFIX)/bin" \
		"$(DESTDIR)$(PREFIX)/share/spdhost/scripts/lib" \
		"$(DESTDIR)$(PREFIX)/share/doc/spdhost"
	install -m 0755 $(BIN) "$(DESTDIR)$(PREFIX)/bin/spdhost"
	install -m 0755 scripts/spdhost-usb "$(DESTDIR)$(PREFIX)/bin/spdhost-usb"
	install -m 0755 scripts/menu.sh scripts/usb-pick.sh scripts/usb-wrap.sh \
		"$(DESTDIR)$(PREFIX)/share/spdhost/scripts/"
	install -m 0644 scripts/lib/*.sh "$(DESTDIR)$(PREFIX)/share/spdhost/scripts/lib/"
	install -m 0644 LICENSE ../NOTICE "$(DESTDIR)$(PREFIX)/share/doc/spdhost/"

# Static ARM builds of spdhost + spd_dump from a PC (no phone, no NDK).
# See scripts/cross-arm32.sh. arm64 is the same script with ARCH=arm64.
# Output: dist/arm32/, dist/arm64/, and dist/spdhost-arm32-arm64-static-<sha>.zip
cross-arm32:
	scripts/cross-arm32.sh
cross-arm64:
	scripts/cross-arm64.sh
cross:
	scripts/cross-both.sh
