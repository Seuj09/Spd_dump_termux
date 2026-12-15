#!/usr/bin/env bash
# Surgical regression tests for vendored no-root/spd_dump/ (Termux FD handling,
# CLI parsing, ASan/UBSan safety, and protocol fixes on mock_fdl2).
# Usage (from no-root/): tests/spd-dump-unit.sh
set -uo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d); [[ -n ${KEEP:-} ]] || trap 'rm -rf "$tmp"' EXIT
cd "$tmp" || exit 1
pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }

make -C "$root/spd_dump" GITVER.h >/dev/null || exit 1

san_flags=()
if [[ ${SPD_TEST_ASAN:-1} != 0 ]]; then
	if gcc -fsanitize=address,undefined -x c - -o "$tmp/san_probe" <<<'int main(void){return 0;}' 2>/dev/null; then
		san_flags=(-fsanitize=address,undefined -fno-omit-frame-pointer)
	fi
fi

gcc -O1 -g "${san_flags[@]}" -std=c99 -D_GNU_SOURCE -DUSE_LIBUSB=1 -D__ANDROID__ \
	-I"$root/spd_dump" -I"$root/tests" \
	"$root/spd_dump/spd_dump.c" "$root/spd_dump/common.c" "$root/tests/mock_fdl2.c" \
	-lm -lpthread -o "$tmp/sd" || exit 1

# Separate build against real libusb (when available) only for CLI/FD-rejection checks
# that exit before libusb_wrap_sys_device succeeds.
sd="$tmp/sd"
# Fast ASan/UBSan checks on ERR_EXIT error paths (which intentionally exit(1) without freeing).
export ASAN_OPTIONS="${ASAN_OPTIONS:-detect_leaks=0}"
export UBSAN_OPTIONS="${UBSAN_OPTIONS:-print_stacktrace=1:halt_on_error=1}"

# ---- 1. --help exits 0 cleanly (no leak, no thread-join error) ----
out=$("$sd" --help 2>&1); rc=$?
check "help exits 0 with no thread-join error (rc $rc)" \
	bash -c "[ $rc = 0 ] && ! grep -q 'Failed to join thread' <<<\"\$1\" && grep -q -- '--usb-fd' <<<\"\$1\"" _ "$out"

# ---- 2. Missing FD refused with usage hint ----
out=$(env -u TERMUX_USB_FD -u SPD_USB_FD "$sd" 2>&1); rc=$?
check "no FD refused with usage hint (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'needs a USB file descriptor' <<<\"\$1\"" _ "$out"

# ---- 3. Invalid --usb-fd values refused cleanly ----
for badfd in 0 1 2 -1 abc 7abc 99999999999 " 7" "+7"; do
	out=$("$sd" --usb-fd "$badfd" 2>&1); rc=$?
	check "bad --usb-fd '$badfd' refused (rc $rc)" \
		bash -c "[ $rc != 0 ] && grep -q 'bad --usb-fd' <<<\"\$1\"" _ "$out"
done

# ---- 4. Regression: --usb-fd --wait 30 does NOT steal '30' as FD ----
out=$("$sd" --usb-fd --wait 30 2>&1); rc=$?
check "--usb-fd --wait 30 does not steal 30 (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'bad --usb-fd value: --wait' <<<\"\$1\"" _ "$out"

# ---- 5. Closed FD and non-char regular file FD rejected ----
out=$(TERMUX_USB_FD=99 "$sd" 2>&1); rc=$?
check "closed FD 99 rejected (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'is not open in this process' <<<\"\$1\"" _ "$out"

printf 'hello' > "$tmp/regfile"
out=$(bash -c 'exec 7<"$1"; TERMUX_USB_FD=7 "$2"' _ "$tmp/regfile" "$sd" 2>&1); rc=$?
check "regular-file FD rejected as non-char (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'not a character device' <<<\"\$1\"" _ "$out"

# ---- 6. Legacy trailing-FD form still accepted ----
printf '%s\n' 'misc 1024' 'uboot_a 1024' 'uboot_b 1024' 'boot_a 4096' 'boot_b 4096' 'vbmeta 1024' 'vbmeta_bak 1024' > "$tmp/pt"
out=$(bash -c 'exec 7</dev/null; MOCK_PTABLE="$1" MOCK_LOG="$2" "$3" --usb-fd fdl "$4" 0x65000800 fdl "$5" 0x9efffe00 exec reset 7' \
	_ "$tmp/pt" "$tmp/legacy.seq" "$sd" \
	"$root/fdl/ums9230/infinix/fdl1-dl.bin" "$root/fdl/ums9230/infinix/fdl2-dl.bin" 2>&1); rc=$?
check "legacy trailing-FD form accepted (rc $rc)" test "$rc" = 0

sd_mock() {
	local dir=$1; shift
	mkdir -p "$dir"
	(
		cd "$dir" || exit 1
		exec 7</dev/null
		MOCK_PTABLE="$tmp/pt" MOCK_LOG="$dir/seq" "$sd" --usb-fd 7 "$@" </dev/null
	) >"$dir/log" 2>&1
}

# ---- 7. Regression: reboot-recovery as first arg is NOT eaten by strstr("-r") ----
mkdir -p "$tmp/rec"
(
	cd "$tmp/rec" || exit 1
	exec 7</dev/null
	MOCK_PTABLE="$tmp/pt" MOCK_LOG="$tmp/rec/seq" "$sd" --usb-fd 7 reboot-recovery </dev/null
) >"$tmp/rec/log" 2>&1; rc=$?
check "reboot-recovery as first arg is not eaten by -r option (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -q 'FDL NOT READY' '$tmp/rec/log'"

# ---- 8. Regression: missing-arg commands do not OOB-read str2[2] under ASan ----
for cmd in fdl loadfdl r e w w_force wof wov; do
	sd_mock "$tmp/miss-$cmd" fdl "$root/fdl/ums9230/infinix/fdl1-dl.bin" 0x65000800 \
		fdl "$root/fdl/ums9230/infinix/fdl2-dl.bin" 0x9efffe00 exec "$cmd" reset
	rc=$?
	check "missing args for '$cmd' exits cleanly under ASan/UBSan (rc $rc)" test "$rc" = 0
done

# ---- 9. Regression: encode_msg overlap (load_partition via temp_buf) + READ32_LE shift under ASan/UBSan ----
printf 'BOOTDATA' > "$tmp/boot.img"
sd_mock "$tmp/write1" fdl "$root/fdl/ums9230/infinix/fdl1-dl.bin" 0x65000800 \
	fdl "$root/fdl/ums9230/infinix/fdl2-dl.bin" 0x9efffe00 exec skip_confirm 1 \
	partition_list "$tmp/write1/p.xml" w boot "$tmp/boot.img" reset
rc=$?
check "partition_list + write_part clean under ASan/UBSan (no memcpy overlap/shift UB) (rc $rc)" test "$rc" = 0

# ---- 10. Regression: nonexistent partition in get_partition_info does not OOB-read ptable ----
sd_mock "$tmp/noexist" fdl "$root/fdl/ums9230/infinix/fdl1-dl.bin" 0x65000800 \
	fdl "$root/fdl/ums9230/infinix/fdl2-dl.bin" 0x9efffe00 exec \
	partition_list "$tmp/noexist/p.xml" r no_such_part reset
rc=$?
check "nonexistent partition rejected cleanly without OOB read (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -q 'part not exist' '$tmp/noexist/log'"

# ---- 11. Regression: load_partition_unify does NOT corrupt byte 0x7B of non-vbmeta _bak image ----
printf '%s\n' 'misc 1024' 'uboot 1024' 'uboot_bak 1024' > "$tmp/pt_nonab"
python3 - "$tmp/uboot.img" <<'PY'
import sys
b = bytearray(4096)
b[0x7b] = 0x5a
with open(sys.argv[1], "wb") as f:
    f.write(b)
PY
mkdir -p "$tmp/unify"
(
	cd "$tmp/unify"
	exec 7</dev/null
	MOCK_PTABLE="$tmp/pt_nonab" MOCK_LOG="$tmp/unify/seq" "$sd" --usb-fd 7 \
		fdl "$root/fdl/ums9230/infinix/fdl1-dl.bin" 0x65000800 \
		fdl "$root/fdl/ums9230/infinix/fdl2-dl.bin" 0x9efffe00 exec skip_confirm 1 \
		partition_list "$tmp/unify/p.xml" w uboot "$tmp/uboot.img" reset </dev/null
) >"$tmp/unify/log" 2>&1; rc=$?
byte7b=$(python3 -c 'import sys; d=open(sys.argv[1],"rb").read(); print(hex(d[0x7b]))' "$tmp/uboot.img")
check "load_partition_unify keeps byte 0x7B intact on non-vbmeta image (rc $rc, byte=$byte7b)" \
	test "$rc" = 0 -a "$byte7b" = "0x5a"

echo "spd-dump-unit: $pass passed, $fail failed"
exit $((fail > 0))
