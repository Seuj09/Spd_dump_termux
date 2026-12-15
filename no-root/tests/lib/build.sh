# shellcheck shell=bash
# Shared C build helper for no-root/tests/*.sh.
# Reads no-root/src/sources.mk so adding/splitting a .c module updates every
# test automatically. Set SPD_TEST_CFLAGS (e.g. "-fsanitize=address,undefined")
# to inject extra compiler/linker flags across mock builds.

spdhost_load_srcs() {
	local r=${1:?root dir required}
	local line in_srcs=0 tok
	SPDHOST_SRCS=()
	while IFS= read -r line; do
		line=${line%%#*}
		if [[ $line == SPDHOST_SRCS* ]]; then
			in_srcs=1
			line=${line#*=}
		elif (( in_srcs )) && [[ $line == *=* ]]; then
			in_srcs=0
		fi
		(( in_srcs )) || continue
		line=${line%\\}
		for tok in $line; do
			[[ $tok == src/*.c ]] && SPDHOST_SRCS+=("$r/$tok")
		done
	done < "$r/src/sources.mk"
	(( ${#SPDHOST_SRCS[@]} > 0 )) || { echo "lib-build: no SPDHOST_SRCS found in $r/src/sources.mk" >&2; return 1; }
}

build_spdhost_mock() {
	local out=${1:?output binary required}; shift
	local r=${root:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
	local cc=${CC:-gcc}
	local -a extra=()
	spdhost_load_srcs "$r" || return 1
	if [[ -n ${SPD_TEST_CFLAGS:-} ]]; then
		read -ra extra <<< "$SPD_TEST_CFLAGS"
	fi
	"$cc" -O2 -w -std=c11 -D_GNU_SOURCE -D_FILE_OFFSET_BITS=64 -I"$r/src" -I"$r/tests" \
		"${extra[@]}" "$@" "${SPDHOST_SRCS[@]}" "$r/tests/mock_fdl2.c" -o "$out"
}

build_spd_dump_mock() {
	local out=${1:?output binary required}; shift
	local r=${root:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
	local cc=${CC:-gcc}
	local -a extra=()
	make -C "$r/spd_dump" GITVER.h >/dev/null || return 1
	if [[ -n ${SPD_TEST_CFLAGS:-} ]]; then
		read -ra extra <<< "$SPD_TEST_CFLAGS"
	fi
	"$cc" -O1 -w -std=c99 -D_GNU_SOURCE -DUSE_LIBUSB=1 -D__ANDROID__ \
		-I"$r/spd_dump" -I"$r/tests" "${extra[@]}" "$@" \
		"$r/spd_dump/spd_dump.c" "$r/spd_dump/common.c" "$r/tests/mock_fdl2.c" \
		-lm -lpthread -o "$out"
}
