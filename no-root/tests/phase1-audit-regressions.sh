#!/usr/bin/env bash
# Regression tests for Phase 1 deep-audit fixes in spdhost (loaders, plan,
# proto, dumpcmd, writecmd, main, events, sha256) with ASan+UBSan when available.
# Usage (from no-root/): tests/phase1-audit-regressions.sh
set -uo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d); [[ -n ${KEEP:-} ]] || trap 'rm -rf "$tmp"' EXIT
cd "$tmp" || exit 1
pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }

san_flags=()
if [[ ${SPD_TEST_ASAN:-1} != 0 ]]; then
	if gcc -fsanitize=address,undefined -x c - -o "$tmp/san_probe" <<<'int main(void){return 0;}' 2>/dev/null; then
		san_flags=(-fsanitize=address,undefined -fno-omit-frame-pointer)
	fi
fi

# shellcheck source=/dev/null
source "$root/tests/lib/build.sh"
build_spdhost_mock "$tmp/sh" -O1 -g "${san_flags[@]}" || exit 1

sh_bin="$tmp/sh"
export ASAN_OPTIONS="${ASAN_OPTIONS:-detect_leaks=0}"
export UBSAN_OPTIONS="${UBSAN_OPTIONS:-print_stacktrace=1:halt_on_error=1}"

STUB="$root/fdl/ums9230/custom_exec_no_verify_65015f08.bin"
FDL1="$root/fdl/ums9230/infinix/fdl1-dl.bin"
FDL2="$root/fdl/ums9230/infinix/fdl2-dl.bin"
LOAD=(exec_addr 0x65015f08 "$STUB" fdl "$FDL1" 0x65000800 fdl "$FDL2" 0x9efffe00)

# ---- 1. loaders.c: whitespace-only lines in fdl/index do not crash or deref uninit tok[0] ----
mkdir -p "$tmp/fdl_ws/ums9230/infinix"
cp "$FDL1" "$FDL2" "$tmp/fdl_ws/ums9230/infinix/"
{
	printf '   \t  \n'
	cat "$root/fdl/index"
	printf '   \t  \n'
} > "$tmp/fdl_ws/index"
out=$("$sh_bin" --dry-run loaders check --index "$tmp/fdl_ws/index" --exec 0 \
	"$tmp/fdl_ws/ums9230/infinix/fdl1-dl.bin" 0x65000800 \
	"$tmp/fdl_ws/ums9230/infinix/fdl2-dl.bin" 0x9efffe00 2>&1); rc=$?
check "loaders check accepts whitespace-only lines in fdl/index (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -qx 'verdict=ok' <<<\"\$1\"" _ "$out"

# ---- 2. main.c: parse_size rejects negative strings ----
out=$("$sh_bin" --dry-run -- "${LOAD[@]}" read-part boot -1 512 "$tmp/out.bin" 2>&1); rc=$?
check "parse_size rejects negative offset -1 (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'bad size: -1' <<<\"\$1\"" _ "$out"

# ---- 3. main.c: wov rejects non-numeric value instead of flashing 0 ----
printf '%s\n' 'misc 1024' 'boot_a 4096' 'boot_b 4096' 'uboot_a 1024' 'uboot_b 1024' > "$tmp/pt"
out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt" "$sh_bin" --usb-fd 7 --yes \
	"${LOAD[@]}" parts "$tmp/pt.out" wov boot_a 0 notanumber 2>&1); rc=$?
check "wov rejects non-numeric value 'notanumber' (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'is not a 32-bit number' <<<\"\$1\"" _ "$out"

# ---- 4. writecmd.c: wov/wof rejects numeric ID resolving to fixnv/misc ----
printf '%s\n' 'misc 1024' 'l_fixnv1 1024' 'boot_a 4096' 'uboot_a 1024' > "$tmp/pt_nv"
out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt_nv" "$sh_bin" --usb-fd 7 --yes \
	"${LOAD[@]}" parts "$tmp/pt_nv.out" wov 2 0 1 2>&1); rc=$?
check "wov refuses numeric ID 2 resolving to l_fixnv1 (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'blacklisted' <<<\"\$1\"" _ "$out"

out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt_nv" "$sh_bin" --usb-fd 7 --yes \
	"${LOAD[@]}" parts "$tmp/pt_nv.out" wov 1 0 1 2>&1); rc=$?
check "wov refuses numeric ID 1 resolving to misc (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'blacklisted' <<<\"\$1\"" _ "$out"

# ---- 5. writecmd.c: wov rejects offset + len > partition size ----
out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt_nv" "$sh_bin" --usb-fd 7 --yes \
	"${LOAD[@]}" parts "$tmp/pt_nv.out" wov boot_a 4194302 1 2>&1); rc=$?
check "wov refuses offset + 4 > partition size (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'past the end' <<<\"\$1\"" _ "$out"

# ---- 6. main.c + plan.c: malformed non-hex nonce in pending plan rejected before staging ----
mkdir -p "$tmp/state/pending" "$tmp/victim"
chmod 700 "$tmp/state" "$tmp/state/pending"
printf 'keepme\n' > "$tmp/victim/file.txt"
fake_sha="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
cat > "$tmp/state/pending/${fake_sha}.plan" <<EOF
spdhost-plan 1
nonce=../../../../../../../../../../aa
issued-at=1700000000
expires-at=2999999999
end
EOF
out=$(SPDHOST_STATE_DIR="$tmp/state" "$sh_bin" --confirm-plan "$fake_sha" \
	parts "$tmp/p.txt" erase-part boot 2>&1); rc=$?
check "malformed non-hex nonce rejected (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'malformed' <<<\"\$1\" && [ -f '$tmp/victim/file.txt' ]" _ "$out"

# ---- 7. dumpcmd.c: preset_resign includes splloader even when splloader is in table ----
printf '%s\n' 'splloader 256' 'misc 1024' 'uboot_a 1024' 'uboot_b 1024' 'boot_a 4096' 'boot_b 4096' 'vbmeta 1024' > "$tmp/pt_spl"
mkdir -p "$tmp/dump_spl"
out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt_spl" "$sh_bin" --usb-fd 7 \
	"${LOAD[@]}" parts "$tmp/dump_spl/pt.txt" dump preset_resign "$tmp/dump_spl" 2>&1); rc=$?
check "preset_resign dumps splloader even when splloader is a table row (rc $rc)" \
	test "$rc" = 0 -a -s "$tmp/dump_spl/splloader.img"

# ---- 8. proto.c: fetch_ptab saves uncorrupted sprdpart.bin on UFS (divisor != 10) ----
# One small row (<1024) forces divisor < 10 -> triggers spd_check_partition probe.
printf '%s\n' 'small 512' 'misc 1024' 'boot_a 4096' 'uboot_a 1024' > "$tmp/pt_ufs"
mkdir -p "$tmp/ufs_out"
out=$(exec 7</dev/null; MOCK_PTABLE="$tmp/pt_ufs" "$sh_bin" --usb-fd 7 --part-xml="$tmp/ufs_out" \
	"${LOAD[@]}" parts "$tmp/ufs_out/pt.txt" 2>&1); rc=$?
first_name=$(python3 -c 'import sys; d=open(sys.argv[1],"rb").read(76); print(d[:10].decode("utf-16le"))' "$tmp/ufs_out/sprdpart.bin" 2>/dev/null || echo "BAD")
check "fetch_ptab saves uncorrupted sprdpart.bin when divisor != 10 (rc $rc, entry0=$first_name)" \
	test "$rc" = 0 -a "$first_name" = "small"

# ---- 9. main.c: self-test clean under ASan/UBSan ----
out=$("$sh_bin" --self-test 2>&1); rc=$?
check "spdhost --self-test passes under ASan/UBSan (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -q 'self-test ok' <<<\"\$1\"" _ "$out"

echo "phase1-audit-regressions: $pass passed, $fail failed"
exit $((fail > 0))
