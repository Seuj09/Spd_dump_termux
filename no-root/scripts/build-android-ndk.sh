#!/usr/bin/env bash
# Deterministic offline Android NDK build of libspdhost.so (arm64-v8a + armeabi-v7a).
# Shared by GitHub Actions (apk-build) and F-Droid (metadata/io.github.seuj09.spdhost.yml)
# so both build pipelines produce byte-for-byte identical native cores.
#
# Required environment variables:
#   NDK_HOME          Path to Android NDK r26c (e.g. $ANDROID_HOME/ndk/26.2.11394342)
#   LIBUSB_SRC        Local path to pre-checked-out libusb@v1.0.27 (zero network calls)
#
# Optional environment variables:
#   OUT_JNILIBS       Output jniLibs directory (default: <repo>/android/app/src/main/jniLibs)
#   SPDHOST_VERSION   Version string (default: read from no-root/Makefile or 2.2.2)
#   SPDHOST_BUILD_SHA Git commit SHA (default: git -C <repo> rev-parse HEAD)
#   SPDHOST_BUILD_DIRTY Build dirty flag (default: 0 for F-Droid reproducible builds)
#   SOURCE_DATE_EPOCH Unix timestamp for deterministic builds
set -euo pipefail

die() {
	echo "build-android-ndk: $*" >&2
	exit 1
}

need() {
	command -v "$1" >/dev/null 2>&1 || die "missing required tool: $1"
}

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
NO_ROOT=$(cd "$SCRIPT_DIR/.." && pwd)
ROOT=$(cd "$NO_ROOT/.." && pwd)

[[ -n ${NDK_HOME:-} ]] || die "NDK_HOME is required (Android NDK r26c / 26.2.11394342)"
[[ -d $NDK_HOME ]] || die "NDK_HOME directory not found: $NDK_HOME"
[[ -n ${LIBUSB_SRC:-} ]] || die "LIBUSB_SRC is required (local path to pre-checked-out libusb@v1.0.27)"
[[ -d $LIBUSB_SRC ]] || die "LIBUSB_SRC directory not found: $LIBUSB_SRC"

need make
need autoconf
need automake
need libtoolize

TOOLCHAIN="$NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
[[ -d $TOOLCHAIN ]] || die "NDK LLVM toolchain not found: $TOOLCHAIN"
AR_BIN="$TOOLCHAIN/llvm-ar"
RANLIB_BIN="$TOOLCHAIN/llvm-ranlib"
[[ -x $AR_BIN ]] || die "missing $AR_BIN"
[[ -x $RANLIB_BIN ]] || die "missing $RANLIB_BIN"

OUT_JNILIBS=${OUT_JNILIBS:-$ROOT/android/app/src/main/jniLibs}
mkdir -p "$OUT_JNILIBS"
OUT_JNILIBS=$(cd "$OUT_JNILIBS" && pwd)

if [[ -z ${SPDHOST_VERSION:-} ]]; then
	SPDHOST_VERSION=$(awk -F'[:?]?=' '
		/^SPDHOST_VERSION[[:space:]]*\??=/ {
			gsub(/#.*/, "", $2)
			gsub(/^[[:space:]]+|[[:space:]]+$/, "", $2)
			if ($2 != "") { print $2; exit }
		}
	' "$NO_ROOT/Makefile" 2>/dev/null || true)
	SPDHOST_VERSION=${SPDHOST_VERSION:-2.2.2}
fi

SPDHOST_BUILD_SHA=${SPDHOST_BUILD_SHA:-$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo unknown)}
SPDHOST_BUILD_DIRTY=${SPDHOST_BUILD_DIRTY:-0}
SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-$(git -C "$ROOT" log -1 --format=%ct 2>/dev/null || echo 1700000000)}
JOBS=${JOBS:-$(nproc 2>/dev/null || echo 2)}

export SOURCE_DATE_EPOCH ZERO_AR_DATE=1 TZ=UTC LC_ALL=C

SPDHOST_SRCS=()
in_srcs=0
while IFS= read -r _line || [[ -n $_line ]]; do
	_line=${_line%%#*}
	if [[ $_line == SPDHOST_SRCS* ]]; then
		in_srcs=1
		_line=${_line#*=}
	elif (( in_srcs )) && [[ $_line == *=* ]]; then
		in_srcs=0
	fi
	(( in_srcs )) || continue
	_line=${_line%\\}
	IFS=$' \t' read -r -a _toks <<< "$_line"
	for _tok in "${_toks[@]}"; do
		[[ $_tok == src/*.c ]] && SPDHOST_SRCS+=("$NO_ROOT/$_tok")
	done
done < "$NO_ROOT/src/sources.mk"
(( ${#SPDHOST_SRCS[@]} > 0 )) || die "no SPDHOST_SRCS found in $NO_ROOT/src/sources.mk"

READELF=""
if [[ -x $TOOLCHAIN/llvm-readelf ]]; then
	READELF="$TOOLCHAIN/llvm-readelf"
elif command -v readelf >/dev/null 2>&1; then
	READELF=$(command -v readelf)
fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

for spec in \
	"arm64-v8a:aarch64-linux-android24-clang:aarch64-linux-android:AArch64" \
	"armeabi-v7a:armv7a-linux-androideabi24-clang:arm-linux-androideabi:ARM"; do
	IFS=':' read -r ABI CC_BIN HOST ELF_ARCH <<< "$spec"
	CC="$TOOLCHAIN/$CC_BIN"
	[[ -x $CC ]] || die "missing NDK compiler: $CC"

	SYSROOT="$WORK/sysroot-$ABI"
	LIBUSB_BUILD="$WORK/libusb-$ABI"
	mkdir -p "$LIBUSB_BUILD" "$OUT_JNILIBS/$ABI"
	cp -a "$LIBUSB_SRC/." "$LIBUSB_BUILD/"

	echo "build-android-ndk: [$ABI] building static libusb..."
	(
		cd "$LIBUSB_BUILD"
		ZERO_AR_DATE=1 \
		CC="$CC" \
		AR="$AR_BIN" \
		RANLIB="$RANLIB_BIN" \
		CFLAGS="-O2 -fPIC -D__ANDROID__ -D_GNU_SOURCE -ffile-prefix-map=$WORK=." \
		./autogen.sh \
			--host="$HOST" \
			--disable-udev \
			--enable-static \
			--disable-shared \
			--disable-examples-build \
			--disable-tests-build \
			--prefix="$SYSROOT"
		make -j"$JOBS"
		make install
	)
	[[ -f $SYSROOT/lib/libusb-1.0.a ]] || die "[$ABI] static libusb-1.0.a not produced"

	OUT_BIN="$OUT_JNILIBS/$ABI/libspdhost.so"
	echo "build-android-ndk: [$ABI] compiling PIE libspdhost.so (v$SPDHOST_VERSION sha=${SPDHOST_BUILD_SHA:0:7} dirty=$SPDHOST_BUILD_DIRTY)..."
	"$CC" -fPIE -pie -s -O2 -Wall -Wextra -Werror=implicit-function-declaration \
		-std=c11 -D_FILE_OFFSET_BITS=64 \
		-ffile-prefix-map="$ROOT=." -ffile-prefix-map="$WORK=." \
		-Wl,--build-id=none \
		-DSPDHOST_VERSION="\"$SPDHOST_VERSION\"" \
		-DSPDHOST_BUILD_SHA="\"$SPDHOST_BUILD_SHA\"" \
		-DSPDHOST_BUILD_DIRTY="\"$SPDHOST_BUILD_DIRTY\"" \
		-pthread -I"$SYSROOT/include" -I"$SYSROOT/include/libusb-1.0" \
		"${SPDHOST_SRCS[@]}" "$SYSROOT/lib/libusb-1.0.a" \
		-o "$OUT_BIN"

	if [[ -n $READELF ]]; then
		hdr=$("$READELF" -h "$OUT_BIN")
		grep -Eq '^[[:space:]]*Type:[[:space:]]+DYN([[:space:]]|$)' <<< "$hdr" \
			|| die "[$ABI] $OUT_BIN is not an ELF PIE (DYN)"
		grep -Eq "^[[:space:]]*Machine:[[:space:]]+${ELF_ARCH}([[:space:]]|$)" <<< "$hdr" \
			|| die "[$ABI] $OUT_BIN ELF machine is not $ELF_ARCH"
		phdr=$("$READELF" -l "$OUT_BIN")
		grep -Eq '^[[:space:]]*INTERP[[:space:]]' <<< "$phdr" \
			|| die "[$ABI] $OUT_BIN is missing PT_INTERP (not a PIE executable)"
		dyn=$("$READELF" -d "$OUT_BIN")
		mapfile -t needed < <(sed -nE 's/.*\(NEEDED\).*\[([^]]+)\].*/\1/p' <<< "$dyn")
		(( ${#needed[@]} > 0 )) || die "[$ABI] $OUT_BIN has no NEEDED entries"
		for lib in "${needed[@]}"; do
			case $lib in
				libc.so|libdl.so|libm.so) ;;
				*) die "[$ABI] $OUT_BIN has forbidden NEEDED library: $lib" ;;
			esac
		done
		echo "build-android-ndk: [$ABI] ELF check ok (PIE $ELF_ARCH; NEEDED: ${needed[*]})"
	fi
done

echo "build-android-ndk: done -> $OUT_JNILIBS"
