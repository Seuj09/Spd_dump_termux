#!/usr/bin/env bash
# Cross-compile spdhost and spd_dump for 32-bit ARM Termux (armv7l / armv8l)
# on any Linux x86-64/arm64 build machine. Output is fully static (musl), so it
# runs on a phone with no libusb or libc installed and does not need to be
# built on the device.
#
# Usage:   scripts/cross-arm32.sh            # build into no-root/dist/arm32/
#          OUT=/some/dir scripts/cross-arm32.sh
#          SKIP_TESTS=1 scripts/cross-arm32.sh
#
# Needs: python3 + pip (for the `ziglang` package, used only as a C compiler
#        with bundled musl) OR a `zig` binary on PATH; git, make, autoconf,
#        automake, libtool. qemu-arm (qemu-user) is optional, for smoke tests.
#   Debian/Ubuntu: apt install git make autoconf automake libtool qemu-user
#                  pip install ziglang
#
# Why static musl and not the Android NDK / glibc:
#  - No Android SDK download needed, works offline once ziglang is installed.
#  - Termux runs commands inside an Android app process with a seccomp syscall
#    filter. musl's startup uses few syscalls; static glibc registers rseq and
#    robust lists and can be killed with SIGSYS on some Android versions.
#
# Why libusb is built here with -D__ANDROID__:
#  libusb's Linux backend can only assume /dev/bus/usb exists (it cannot list
#  /dev under SELinux) when compiled for Android. Without the define,
#  libusb_init() fails with LIBUSB_ERROR_OTHER ("could not find usbfs") on a
#  phone. A stub <android/log.h> is provided because only the logging code
#  includes it and system logging is not enabled here.
#
# arm32 baseline: ARMv7-A with NEON (generic+v7a-neon-d32). arm64: generic aarch64.
set -euo pipefail

LIBUSB_TAG=${LIBUSB_TAG:-v1.0.27}
LIBUSB_URL=${LIBUSB_URL:-https://github.com/libusb/libusb.git}
# ARCH=arm32 (default) or ARCH=arm64. scripts/cross-arm64.sh sets arm64.
ARCH=${ARCH:-arm32}

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)                  # no-root/
JOBS=${JOBS:-$(nproc 2>/dev/null || echo 2)}

die() { echo "cross-$ARCH: $*" >&2; exit 1; }

case $ARCH in
	arm32|armv7|arm)
		: "${TARGET:=arm-linux-musleabihf}"
		: "${MCPU:=-mcpu=generic+v7a-neon-d32}"
		: "${LIBUSB_HOST:=arm-linux-gnueabihf}"
		: "${OUT:=$root/dist/arm32}"
		: "${WORK:=$root/.cross-arm32}"
		file_bits="32-bit"
		file_arch="ARM"
		qemu_bin=qemu-arm
		pkg_root=spdhost-arm32
		zip_prefix=spdhost-arm32-static
		;;
	arm64|aarch64)
		: "${TARGET:=aarch64-linux-musl}"
		: "${MCPU:=-mcpu=generic}"
		: "${LIBUSB_HOST:=aarch64-linux-gnu}"
		: "${OUT:=$root/dist/arm64}"
		: "${WORK:=$root/.cross-arm64}"
		file_bits="64-bit"
		file_arch="aarch64"
		qemu_bin=qemu-aarch64
		pkg_root=spdhost-arm64
		zip_prefix=spdhost-arm64-static
		;;
	*)
		die "ARCH must be arm32 or arm64 (got $ARCH)"
		;;
esac
need() { command -v "$1" >/dev/null 2>&1 || die "missing tool: $1 ($2)"; }

need git "apt install git"
need make "apt install make"
need autoconf "apt install autoconf automake libtool"
need automake "apt install autoconf automake libtool"
need libtoolize "apt install libtool"

if command -v zig >/dev/null 2>&1; then
	ZIG=(zig)
elif python3 -m ziglang version >/dev/null 2>&1; then
	ZIG=(python3 -m ziglang)
else
	die "need zig: pip install ziglang   (or put a zig binary on PATH)"
fi
echo "compiler: $("${ZIG[@]}" version) target=$TARGET $MCPU"

[[ $WORK != *[[:space:]]* ]] || die "WORK path must not contain whitespace: $WORK"
mkdir -p "$WORK/bin" "$WORK/stub/android" "$OUT"
sysroot=$WORK/sysroot

# Compiler wrappers (libtool/autoconf need a single command word).
zig_str=$(printf '%q ' "${ZIG[@]}")
cat >"$WORK/bin/cc" <<EOF
#!/usr/bin/env bash
exec $zig_str cc -target $TARGET $MCPU "\$@"
EOF
cat >"$WORK/bin/ar" <<EOF
#!/usr/bin/env bash
exec $zig_str ar "\$@"
EOF
cat >"$WORK/bin/ranlib" <<EOF
#!/usr/bin/env bash
exec $zig_str ranlib "\$@"
EOF
chmod +x "$WORK/bin/"*
printf '/* stub: libusb includes this under __ANDROID__; only used with --enable-system-log */\n' \
	>"$WORK/stub/android/log.h"

export PATH="$WORK/bin:$PATH"
export CC=cc AR=ar RANLIB=ranlib

# --- static libusb ----------------------------------------------------------
libusb_stamp="$LIBUSB_TAG $TARGET $MCPU"
if [[ ! -f $sysroot/lib/libusb-1.0.a ]] || [[ $(cat "$sysroot/.libusb-stamp" 2>/dev/null || true) != "$libusb_stamp" ]]; then
	if [[ ! -d $WORK/libusb/.git ]]; then
		git clone --quiet --depth 1 --branch "$LIBUSB_TAG" "$LIBUSB_URL" "$WORK/libusb"
	fi
	(
		cd "$WORK/libusb"
		make distclean >/dev/null 2>&1 || true
		./autogen.sh --host="$LIBUSB_HOST" \
			--disable-udev --enable-static --disable-shared \
			--disable-examples-build --disable-tests-build \
			--prefix="$sysroot" \
			CFLAGS="-O2 -fPIC -D__ANDROID__ -D_GNU_SOURCE -I$WORK/stub" \
			>"$WORK/libusb-configure.log" 2>&1 || { tail -30 "$WORK/libusb-configure.log"; exit 1; }
		make -j"$JOBS" >"$WORK/libusb-make.log" 2>&1 || { tail -30 "$WORK/libusb-make.log"; exit 1; }
		make install >/dev/null 2>&1
	)
	printf '%s\n' "$libusb_stamp" >"$sysroot/.libusb-stamp"
fi
[[ -f $sysroot/lib/libusb-1.0.a ]] || die "libusb build failed (see $WORK/*.log)"
INC=(-I"$sysroot/include" -I"$sysroot/include/libusb-1.0")
LIB=(-L"$sysroot/lib" -lusb-1.0)

# --- spdhost ----------------------------------------------------------------
echo "building spdhost"
# P0-2: `spdhost caps` reports this commit (build_sha); spd_dump below uses it too.
sha=$(git -C "$root" rev-parse HEAD 2>/dev/null || echo unknown)
# P0-3: build_dirty (1 = tracked files differ from HEAD), as the Makefile does.
if [[ $sha == unknown ]]; then dirty=unknown
elif git -C "$root" diff --quiet HEAD -- 2>/dev/null; then dirty=0
else dirty=1; fi
spdhost_srcs=()
in_srcs=0
while IFS= read -r _line; do
	_line=${_line%%#*}
	if [[ $_line == SPDHOST_SRCS* ]]; then
		in_srcs=1
		_line=${_line#*=}
	elif (( in_srcs )) && [[ $_line == *=* ]]; then
		in_srcs=0
	fi
	(( in_srcs )) || continue
	_line=${_line%\\}
	for _tok in $_line; do
		[[ $_tok == src/*.c ]] && spdhost_srcs+=("$root/$_tok")
	done
done < "$root/src/sources.mk"
(( ${#spdhost_srcs[@]} > 0 )) || die "no SPDHOST_SRCS found in $root/src/sources.mk"
cc -static -s -O2 -Wall -Wextra -Wshadow -Wformat=2 -Wundef -Werror=implicit-function-declaration \
	-std=c11 -D_FILE_OFFSET_BITS=64 -DSPDHOST_BUILD_SHA="\"$sha\"" \
	-DSPDHOST_BUILD_DIRTY="\"$dirty\"" "${INC[@]}" \
	-o "$OUT/spdhost" \
	"${spdhost_srcs[@]}" \
	"${LIB[@]}" -lpthread

# --- spd_dump (vendored TomKing tree) ---------------------------------------
echo "building spd_dump"
sd=$root/spd_dump
branch=$(git -C "$root" rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)
gv=$WORK/gitver; mkdir -p "$gv"
printf '#define GIT_VER "%s"\n#define GIT_SHA1 "%s"\n' "$branch" "$sha" >"$gv/GITVER.h"
cc -static -s -O2 -Wall -Wextra -Werror=implicit-function-declaration -std=c99 -pedantic -Wno-unused \
	-Wno-unused-parameter -D_GNU_SOURCE -D__ANDROID__ -DUSE_LIBUSB=1 -I"$gv" -I"$sd" "${INC[@]}" \
	-o "$OUT/spd_dump" "$sd/spd_dump.c" "$sd/common.c" "${LIB[@]}" -lm -lpthread

# --- checks -----------------------------------------------------------------
for b in spdhost spd_dump; do
	desc=$(file -b "$OUT/$b" 2>/dev/null || echo "")
	if [[ -n $desc && ( $desc != *"$file_bits"* || $desc != *"$file_arch"* || $desc != *"statically linked"* ) ]]; then
		die "$b is not a static $file_bits $file_arch executable: $desc"
	fi
done

if [[ -z ${SKIP_TESTS:-} ]] && command -v "$qemu_bin" >/dev/null 2>&1; then
	echo "smoke tests ($qemu_bin; no USB hardware involved)"
	fail=0
	t() { # name expected-substring cmd...
		local n=$1 want=$2; shift 2
		local o; o=$("$@" 2>&1 </dev/null || true)
		if [[ $o == *"$want"* ]]; then
			echo "  ok   $n"
		else
			printf '  FAIL %s: %s\n' "$n" "$o" | head -n 5 || true
			fail=1
		fi
	}
	t "spd_dump no fd"        "needs a USB file descriptor"   "$qemu_bin" "$OUT/spd_dump"
	t "spd_dump bad fd"       "bad --usb-fd"                  "$qemu_bin" "$OUT/spd_dump" --usb-fd abc
	t "spd_dump closed fd"    "not open in this process"      env TERMUX_USB_FD=99 "$qemu_bin" "$OUT/spd_dump"
	t "spd_dump non-char fd"  "is not a character device"     bash -c 'exec 5<"$1"; TERMUX_USB_FD=5 exec "$2" "$1"' _ "$OUT/spd_dump" "$qemu_bin"
	t "spd_dump libusb init"  "libusb_wrap_sys_device failed" bash -c 'exec 5</dev/null; TERMUX_USB_FD=5 exec "$@"' _ "$qemu_bin" "$OUT/spd_dump"
	t "spdhost self-test"     "self-test ok"                  "$qemu_bin" "$OUT/spdhost" --self-test
	t "spdhost help"          "Unisoc download-mode client"   "$qemu_bin" "$OUT/spdhost" --help
	t "spdhost closed fd"     "is not open"                   env TERMUX_USB_FD=99 "$qemu_bin" "$OUT/spdhost" ping
	t "spdhost non-usb fd"    "must be a live usbfs FD"       bash -c 'exec 5</dev/null; TERMUX_USB_FD=5 exec "$@"' _ "$qemu_bin" "$OUT/spdhost" ping
	(( fail == 0 )) || die "smoke tests failed"
fi

# --- package ----------------------------------------------------------------
pkg=$OUT/pkg
rm -rf "$pkg"; mkdir -p "$pkg/scripts/lib" "$pkg/docs" "$pkg/spd_dump/scripts"
cp "$OUT/spdhost" "$pkg/spdhost"
cp "$OUT/spd_dump" "$pkg/spd_dump/spd_dump"
# Ship runtime scripts only (exclude cross-*.sh, fdl-pack.sh, gen-fdl-index.sh).
cp "$root/scripts/menu.sh" "$root/scripts/spdhost-usb" "$root/scripts/usb-pick.sh" \
	"$root/scripts/usb-wrap.sh" "$root/scripts/install-termux.sh" "$pkg/scripts/"
cp "$root/scripts/lib/"*.sh "$pkg/scripts/lib/"
cp "$sd/scripts/spd_dump-usb" "$pkg/spd_dump/scripts/"
cp "$sd/TERMUX.md" "$sd/PIN.txt" "$pkg/spd_dump/" 2>/dev/null || true
"$root/scripts/gen-fdl-index.sh" --check "$root/fdl" >/dev/null
cp -r "$root/fdl" "$pkg/fdl"
cp -r "$root/misc" "$pkg/misc"   # BCB images for menu [5] wipe (package-relative lookup)
mkdir -p "$pkg/input"
cp "$root/input/"*.txt "$pkg/input/" 2>/dev/null || true
mkdir -p "$pkg/backup"
cp "$root/backup/"*.txt "$pkg/backup/" 2>/dev/null || true
cp "$root/docs/"*.md "$pkg/docs/"
cp "$root/README.md" "$root/LICENSE" "$root/FAQ.md" "$pkg/"
# Bundle the separate Native Root CLI wrappers (root/spdhost-root, root/menu-root.sh)
# alongside scripts/ so rooted Termux users get zero-chroot direct /dev/bus/usb support.
if [[ -f "$root/../root/spdhost-root" && -f "$root/../root/menu-root.sh" ]]; then
	mkdir -p "$pkg/root"
	cp "$root/../root/spdhost-root" "$root/../root/menu-root.sh" "$pkg/root/"
	cp "$root/../root/README.md" "$pkg/root/" 2>/dev/null || true
	chmod +x "$pkg/root/spdhost-root" "$pkg/root/menu-root.sh"
fi
chmod +x "$pkg/spdhost" "$pkg/spd_dump/spd_dump" \
	"$pkg/scripts/menu.sh" "$pkg/scripts/spdhost-usb" "$pkg/scripts/install-termux.sh" \
	"$pkg/spd_dump/scripts/spd_dump-usb"
short=$(printf '%s' "$sha" | cut -c1-7)
# README links FAQ.md and TUTORIAL.md, so both ship. The shipped TUTORIAL's
# TAG=/ZIP= lines are stamped with this build's RELEASE_TAG (when set by CI)
# and short sha, which a committed file cannot know for its own commit.
stamp_tutorial() {
	if [[ -n ${RELEASE_TAG:-} ]]; then
		local esc_tag=${RELEASE_TAG//\\/\\\\}
		esc_tag=${esc_tag//&/\\&}
		esc_tag=${esc_tag//|/\\|}
		sed -E -e "s|^TAG=.*$|TAG=${esc_tag}|" \
			-e "/^ZIP=/ s/-[0-9a-f]{7}(\.zip)?\$/-$short\1/" "$1"
	else
		sed -E -e "/^TAG=/ s/-[0-9a-f]{7}\$/-$short/" \
			-e "/^ZIP=/ s/-[0-9a-f]{7}(\.zip)?\$/-$short\1/" "$1"
	fi
}
stamp_tutorial "$root/TUTORIAL.md" >"$pkg/TUTORIAL.md"
zipname=$zip_prefix-$short.zip
( cd "$pkg" && python3 - "$OUT/$zipname" "$pkg_root" <<'PY'
import os, sys, zipfile
out, rootname = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for d, ds, fs in os.walk("."):
        ds.sort()
        for f in sorted(fs):
            p = os.path.join(d, f)
            info = zipfile.ZipInfo.from_file(p, arcname=os.path.join(rootname, p[2:]))
            info.compress_type = zipfile.ZIP_DEFLATED
            with open(p, "rb") as fh:
                z.writestr(info, fh.read())
PY
)
( cd "$OUT" && sha256sum spdhost spd_dump "$zipname" >SHA256SUMS )
echo
echo "done -> $OUT"
cat "$OUT/SHA256SUMS"
