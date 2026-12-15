# Termux / Android host build of TomKing spd_dump (libusb path).
# Pin + Termux FD patches: see PIN.txt and TERMUX.md.
LIBUSB = 1
CFLAGS ?= -O2 -Wall -Wextra -std=c99 -pedantic -Wno-unused
override CPPFLAGS += -DUSE_LIBUSB=$(LIBUSB)
STRIP ?= -s
LIBS = -lm
APPNAME = spd_dump
PIN_SHA1 = f2fc779210d9e4b5ca1904c79a49cc5e114b58f3
PIN_REF = pin/f2fc779+termux-usb

ifeq ($(LIBUSB), 1)
LIBS += -lusb-1.0 -lpthread
endif

.PHONY: all clean FORCE
all: $(APPNAME)

clean:
	$(RM) GITVER.h GITVER.h.tmp $(APPNAME)

# Prefer real git when this tree is inside Spd_dump_termux; else pin labels.
# Rewritten atomically only when the content changes, so make -j and incremental
# builds stay race-free and fresh.
GITVER.h: FORCE
	@if git rev-parse HEAD >/dev/null 2>&1; then \
		printf '#define GIT_VER "%s"\n#define GIT_SHA1 "%s"\n' \
			"$$(git rev-parse --abbrev-ref HEAD)" "$$(git rev-parse HEAD)" > GITVER.h.tmp; \
	else \
		printf '#define GIT_VER "$(PIN_REF)"\n#define GIT_SHA1 "$(PIN_SHA1)"\n' > GITVER.h.tmp; \
	fi
	@cmp -s GITVER.h.tmp GITVER.h 2>/dev/null && rm -f GITVER.h.tmp || mv -f GITVER.h.tmp GITVER.h

$(APPNAME): $(APPNAME).c common.c common.h spd_cmd.h GITVER.h
	$(CC) $(STRIP) $(CFLAGS) $(CPPFLAGS) $(LDFLAGS) -o $@ $(APPNAME).c common.c $(LIBS)
