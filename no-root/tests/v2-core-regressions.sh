#!/usr/bin/env bash
# Regression suite for spdhost CLI v2.0.0 core fixes, protocol features,
# ums312 stub disambiguation, --stage/SPRD4, NAND no-table, rawdata, --kick/--kickto.
# Runs under ASan+UBSan when supported by the host compiler.
# Usage (from no-root/): tests/v2-core-regressions.sh
set -uo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
cleanup() {
	chmod -R u+w "$tmp" 2>/dev/null || true
	rm -rf "$tmp"
}
[[ -n ${KEEP:-} ]] || trap cleanup EXIT
cd "$tmp" || exit 1

pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }

san_flags=()
if [[ -n ${SPD_TEST_CFLAGS:-} ]]; then
	# shellcheck disable=SC2206
	san_flags=($SPD_TEST_CFLAGS)
elif [[ ${SPD_TEST_ASAN:-1} != 0 ]]; then
	if "${CC:-cc}" -fsanitize=address,undefined -x c - -o "$tmp/san_probe" <<<'int main(void){return 0;}' 2>/dev/null; then
		san_flags=(-O1 -g -fsanitize=address,undefined -fno-omit-frame-pointer)
	else
		san_flags=(-O1 -g)
	fi
else
	san_flags=(-O1 -g)
fi

# shellcheck source=/dev/null
source "$root/tests/lib/build.sh"
build_spdhost_mock "$tmp/sh" "${san_flags[@]}" || exit 1
sh_bin="$tmp/sh"

export ASAN_OPTIONS="${ASAN_OPTIONS:-detect_leaks=0}"
export UBSAN_OPTIONS="${UBSAN_OPTIONS:-print_stacktrace=1:halt_on_error=1}"

STUB="$root/fdl/ums9230/custom_exec_no_verify_65015f08.bin"
FDL1="$root/fdl/ums9230/infinix/fdl1-dl.bin"
FDL2="$root/fdl/ums9230/infinix/fdl2-dl.bin"
LOAD=(exec_addr 0x65015f08 "$STUB" fdl "$FDL1" 0x65000800 fdl "$FDL2" 0x9efffe00)

run_mock() {
	local log=$1; shift
	MOCK_LOG="$log" "$sh_bin" --usb-fd 7 "$@" 7</dev/null </dev/null
}

echo "== 1. v2.2.2 identity =="
ver=$("$sh_bin" --version 2>&1); rc=$?
check "--version prints 'spdhost 2.2.2' (rc $rc)" bash -c '[ "$1" = 0 ] && [ "$2" = "spdhost 2.2.2" ]' _ "$rc" "$ver"
caps=$("$sh_bin" caps 2>&1); rc=$?
check "caps emits version=2.2.2 (rc $rc)" bash -c '[ "$1" = 0 ] && grep -qx "version=2.2.2" <<<"$2"' _ "$rc" "$caps"
"$sh_bin" --dry-run --events "$tmp/ev.jsonl" ping >/dev/null 2>&1; rc=$?
check "--events start event emits version=2.2.2 (rc $rc)" \
	bash -c '[ "$1" = 0 ] && head -n 1 "$2" | grep -q "\"version\":\"2.2.2\""' _ "$rc" "$tmp/ev.jsonl"

echo "== 2. Bug #1: read-parts applies nv1 -> nv2+512 adjustment =="
printf '%s\n' 'misc 1024' 'l_fixnv1 1024' 'l_fixnv2 1024' 'boot_a 2048' > "$tmp/pt_nv"
cat > "$tmp/rp_nv.xml" <<'EOF'
<Partitions>
	<Partition id="l_fixnv1" size="1"/>
</Partitions>
EOF
mkdir -p "$tmp/rp_out"
MOCK_PTABLE="$tmp/pt_nv" run_mock "$tmp/nv.seq" "${LOAD[@]}" parts "$tmp/nv.pt" \
	read-parts "$tmp/rp_nv.xml" "$tmp/rp_out" >"$tmp/nv.log" 2>&1; rc=$?
nv_want=$(( 1024 * 1024 - 512 ))
nv_got=$(stat -c%s "$tmp/rp_out/l_fixnv1.bin" 2>/dev/null || echo 0)
check "read-parts l_fixnv1 reads l_fixnv2 at +512, size-512 (rc $rc, size $nv_got)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = "$3" ] && grep -q "6c005f006600690078006e0076003200" "$4"' \
	_ "$rc" "$nv_got" "$nv_want" "$tmp/nv.seq"

echo "== 3. Bug #2: spd_check_partition_ex returns 0 cleanly on spd_interrupted =="
cat > "$tmp/check_int.c" <<'EOF'
#include "proto.h"
#include "usb.h"
#include <stdio.h>
volatile sig_atomic_t spd_interrupted = 1;
int main(void) {
	struct spd *io = spd_new(0, 4096);
	int exact = 99;
	uint64_t sz;
	spd_usb_open(&io->usb, 0, 0x1782, 0x4d00, 100);
	io->fdl_stage = 2;
	sz = spd_check_partition_ex(io, "boot_a", 1, 0, &exact);
	spd_usb_close(&io->usb);
	spd_free(io);
	if (sz != 0 || exact != 0) {
		fprintf(stderr, "expected sz=0 exact=0 on interrupt, got sz=%llu exact=%d\n",
			(unsigned long long)sz, exact);
		return 1;
	}
	return 0;
}
EOF
spdhost_load_srcs "$root" || exit 1
"${CC:-cc}" "${san_flags[@]}" -std=c11 -D_FILE_OFFSET_BITS=64 -I"$root/src" \
	-o "$tmp/check_int" "$tmp/check_int.c" \
	"$root/src/proto.c" "$root/src/proto_io.c" "$root/src/proto_ptab.c" \
	"$root/src/proto_repart.c" "$root/src/usb.c" "$root/src/usb_list.c" \
	"$root/src/events.c" "$root/src/sha256.c" "$root/src/util.c" \
	"$root/tests/mock_fdl2.c" 2>"$tmp/check_int.err"
check "spd_check_partition_ex unit compiles and returns 0 on spd_interrupted" \
	bash -c '[ -x "$1" ] && MOCK_LOG="$2" "$1"' _ "$tmp/check_int" "$tmp/check_int.seq"

echo "== 4. Bug #3: spd_recv skips repeated leading 0x7e in !TRANSCODE mode =="
printf '%s\n' 'misc 1024' 'boot_a 1024' > "$tmp/pt_7e"
MOCK_PTABLE="$tmp/pt_7e" MOCK_DA_RAWDATA=0 MOCK_DOUBLE_7E=1 MOCK_HONOR_NOTRANSCODE=1 \
	run_mock "$tmp/7e.seq" "${LOAD[@]}" parts "$tmp/7e.pt" \
	read-part boot_a 0 0x2000 "$tmp/7e_boot.bin" >"$tmp/7e.log" 2>&1; rc=$?
check "repeated leading 0x7e in !TRANSCODE mode succeeds (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ "$(stat -c%s "$2" 2>/dev/null || echo 0)" = 8192 ] && grep -q "^SEQ 21 " "$3"' \
	_ "$rc" "$tmp/7e_boot.bin" "$tmp/7e.seq"

echo "== 5. Bug #4: spd_send_loader_appended pre-validates stub size and overlap =="
dd if=/dev/zero of="$tmp/big_stub.bin" bs=1024 count=65 2>/dev/null
dd if=/dev/zero of="$tmp/small_stub.bin" bs=64 count=1 2>/dev/null
out=$(run_mock "$tmp/app_big.seq" exec_addr2 0x65015f08 "$tmp/big_stub.bin" \
	fdl "$FDL1" 0x65000800 2>&1); rc=$?
check "exec_addr2 refuses stub > 65535B before START_DATA (rc $rc)" \
	bash -c '[ "$1" != 0 ] && grep -q "exceeds max frame size" <<<"$2" && ! grep -q "^SEQ 01 " "$3"' \
	_ "$rc" "$out" "$tmp/app_big.seq"

out=$(run_mock "$tmp/app_ovl.seq" exec_addr2 0x65000900 "$tmp/small_stub.bin" \
	fdl "$FDL1" 0x65000800 2>&1); rc=$?
check "exec_addr2 refuses overlapping stub_addr before START_DATA (rc $rc)" \
	bash -c '[ "$1" != 0 ] && grep -q "overlaps" <<<"$2" && ! grep -q "^SEQ 01 " "$3"' \
	_ "$rc" "$out" "$tmp/app_ovl.seq"

echo "== 6. Bug #5: unpac 64-bit size and non-zero exit on CRC mismatch =="
mkdir -p "$tmp/pacfx"
python3 "$root/tests/pac_fixture.py" --suite "$tmp/pacfx" >/dev/null 2>&1
out=$("$sh_bin" unpac check "$tmp/pacfx/bad.pac" 2>&1); rc=$?
check "unpac check exits 1 on data_crc mismatch (rc $rc)" \
	bash -c '[ "$1" = 1 ] && grep -q "expected" <<<"$2"' _ "$rc" "$out"
out=$("$sh_bin" unpac check "$tmp/pacfx/badheadcrc.pac" 2>&1); rc=$?
check "unpac check exits 1 on head_crc mismatch (rc $rc)" \
	bash -c '[ "$1" = 1 ] && grep -q "expected" <<<"$2"' _ "$rc" "$out"
python3 - "$tmp/pacfx/main.pac" "$tmp/pacfx/hi64.pac" <<'PY'
import struct, sys
b = bytearray(open(sys.argv[1], 'rb').read())
struct.pack_into('<I', b, 0x2c, 1)
open(sys.argv[2], 'wb').write(b)
PY
hi_want=$(( 4294967296 + $(stat -c%s "$tmp/pacfx/main.pac") ))
out=$("$sh_bin" unpac list "$tmp/pacfx/hi64.pac" 2>&1); rc=$?
check "unpac list combines 64-bit H_HISIZE|H_LOSIZE ($hi_want, rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "pac_size: $2" <<<"$3"' _ "$rc" "$hi_want" "$out"

echo "== 7. Bug #6: verity vbmeta_bak unify + write-parts-a/b unsuffixed files =="
printf '%s\n' 'misc 1024' 'vbmeta 1024' 'vbmeta_bak 1024' > "$tmp/pt_ver_bak"
mkdir -p "$tmp/vstore" "$tmp/vbak"
MOCK_PTABLE="$tmp/pt_ver_bak" MOCK_STORE="$tmp/vstore" MOCK_IMAGES="vbmeta" \
	run_mock "$tmp/ver.seq" --dangerous "${LOAD[@]}" parts "$tmp/ver.pt" \
	verity 0 "$tmp/vbak" >"$tmp/ver.log" 2>&1; rc=$?
vb_p=$(python3 -c 'import sys; d=open(sys.argv[1],"rb").read(); print(d[0x7b])' "$tmp/vstore/w_force" 2>/dev/null || echo -1)
vb_bak=$(python3 -c 'import sys; d=open(sys.argv[1],"rb").read(); print(d[0x7b])' "$tmp/vstore/vbmeta_bak" 2>/dev/null || echo -1)
check "verity 0 with vbmeta_bak writes w_force(0x7b=1) & vbmeta_bak(0x7b=0) via w_force (rc $rc, p=$vb_p bak=$vb_bak)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = 1 ] && [ "$3" = 0 ] && grep -q "^SEQ 0b " "$4"' \
	_ "$rc" "$vb_p" "$vb_bak" "$tmp/ver.seq"

printf '%s\n' 'misc 1024' 'uboot_a 1024' 'uboot_b 1024' 'vbmeta_a 1024' 'vbmeta_b 1024' 'boot_a 1024' 'boot_b 1024' > "$tmp/pt_ver"
mkdir -p "$tmp/wp_dir" "$tmp/wp_store_a" "$tmp/wp_store_b"
dd if=/dev/urandom of="$tmp/wp_dir/boot.bin" bs=1024 count=64 2>/dev/null
dd if=/dev/zero of="$tmp/misc_zero.bin" bs=1024 count=1024 2>/dev/null
misc_sha=$(sha256sum "$tmp/misc_zero.bin" | awk '{print $1}')
MOCK_PTABLE="$tmp/pt_ver" MOCK_MISC_IN="$tmp/misc_zero.bin" MOCK_STORE="$tmp/wp_store_a" \
	run_mock "$tmp/wpa.seq" --yes --confirm-token "$misc_sha" "${LOAD[@]}" parts "$tmp/wpa.pt" \
	write-parts-a "$tmp/wp_dir" >"$tmp/wpa.log" 2>&1; rc=$?
check "write-parts-a flashes unsuffixed boot.bin to boot_a (rc $rc)" \
	bash -c '[ "$1" = 0 ] && cmp -s "$2" "$3"' _ "$rc" "$tmp/wp_dir/boot.bin" "$tmp/wp_store_a/boot_a"
MOCK_PTABLE="$tmp/pt_ver" MOCK_MISC_IN="$tmp/misc_zero.bin" MOCK_STORE="$tmp/wp_store_b" \
	run_mock "$tmp/wpb.seq" --yes --confirm-token "$misc_sha" "${LOAD[@]}" parts "$tmp/wpb.pt" \
	write-parts-b "$tmp/wp_dir" >"$tmp/wpb.log" 2>&1; rc=$?
check "write-parts-b flashes unsuffixed boot.bin to boot_b (rc $rc)" \
	bash -c '[ "$1" = 0 ] && cmp -s "$2" "$3"' _ "$rc" "$tmp/wp_dir/boot.bin" "$tmp/wp_store_b/boot_b"

echo "== 8. Bug #7: spd_dump_plan counts metadata beside super & misc probe guard =="
printf '%s\n' 'misc 1024' 'metadata 1024' 'super 2048' > "$tmp/pt_meta"
mkdir -p "$tmp/meta_dump"
MOCK_PTABLE="$tmp/pt_meta" run_mock "$tmp/meta.seq" "${LOAD[@]}" parts "$tmp/meta.pt" \
	ops dump "$tmp/meta_dump" --preset super >"$tmp/meta.log" 2>&1; rc=$?
check "ops dump --preset super dumps metadata beside super and plans 2 files (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ -f "$2/super.img" ] && [ -f "$2/metadata.img" ] && grep -qx "plan 2 3145728" "$2/meta/dump-manifest.txt" && grep -q "ops dump: plan 2 file(s), 3145728 bytes" "$3"' \
	_ "$rc" "$tmp/meta_dump" "$tmp/meta.log"

echo "== 9. Bug #8: gpt_probe works in a read-only CWD =="
printf '%s\n' 'user_partition 65536' 'misc 1024' 'boot_a 4096' 'boot_b 4096' 'userdata 8192' > "$tmp/pt_gpt"
mkdir -p "$tmp/ro_cwd"
chmod 555 "$tmp/ro_cwd"
rc=1
(
	cd "$tmp/ro_cwd" || exit 1
	SPDHOST_PART_XML_DIR="" MOCK_PTABLE="$tmp/pt_gpt" MOCK_GPT=1 \
		run_mock "$tmp/gpt.seq" "${LOAD[@]}" parts "$tmp/gpt.pt" >"$tmp/gpt.log" 2>&1
) ; rc=$?
chmod 755 "$tmp/ro_cwd"
check "gpt_probe succeeds in read-only CWD without writing pgpt.bin (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "boot_a" "$2" && [ ! -e "$3/pgpt.bin" ]' \
	_ "$rc" "$tmp/gpt.pt" "$tmp/ro_cwd"

echo "== 10. ums312 vs ums512 stub disambiguation & BYO --stub on --soc none =="
if [[ -f $root/fdl/ums312/universal/fdl1-dl.bin && -f $root/fdl/ums512/custom_exec_no_verify_3ee8.bin ]]; then
	out=$("$sh_bin" loaders check --index "$root/fdl/index" --soc ums312 \
		--exec 0x3ee8 --stub "$root/fdl/ums312/custom_exec_no_verify_3ee8.bin" \
		"$root/fdl/ums312/universal/fdl1-dl.bin" 0x5500 \
		"$root/fdl/ums312/universal/fdl2-dl.bin" 0x9efffe00 2>&1); rc=$?
	check "loaders check --soc ums312 with ums312 stub -> verdict=ok (rc $rc)" \
		bash -c '[ "$1" = 0 ] && grep -qx "verdict=ok" <<<"$2" && grep -qx "soc=ums312" <<<"$2"' _ "$rc" "$out"

	out=$("$sh_bin" loaders check --index "$root/fdl/index" \
		--exec 0x3ee8 --stub "$root/fdl/ums312/custom_exec_no_verify_3ee8.bin" \
		"$root/fdl/ums312/universal/fdl1-dl.bin" 0x5500 \
		"$root/fdl/ums312/universal/fdl2-dl.bin" 0x9efffe00 2>&1); rc=$?
	check "loaders check (no --soc) resolves ums312 by stub SHA (rc $rc)" \
		bash -c '[ "$1" = 0 ] && grep -qx "verdict=ok" <<<"$2" && grep -qx "soc=ums312" <<<"$2"' _ "$rc" "$out"

	out=$("$sh_bin" loaders check --index "$root/fdl/index" --soc ums312 \
		--exec 0x3ee8 --stub "$root/fdl/ums512/custom_exec_no_verify_3ee8.bin" \
		"$root/fdl/ums312/universal/fdl1-dl.bin" 0x5500 \
		"$root/fdl/ums312/universal/fdl2-dl.bin" 0x9efffe00 2>&1); rc=$?
	check "loaders check --soc ums312 refuses ums512 stub mismatch (rc $rc)" \
		bash -c '[ "$1" != 0 ] && grep -qx "verdict=refuse" <<<"$2" && grep -q "ums512.*not ums312" <<<"$2"' _ "$rc" "$out"
fi
dd if=/dev/urandom of="$tmp/byo_fdl1.bin" bs=1024 count=4 2>/dev/null
dd if=/dev/urandom of="$tmp/byo_fdl2.bin" bs=1024 count=4 2>/dev/null
dd if=/dev/urandom of="$tmp/byo_stub.bin" bs=128 count=1 2>/dev/null
out=$("$sh_bin" loaders check --index "$root/fdl/index" --soc none \
	--exec 0x3ee8 --stub "$tmp/byo_stub.bin" \
	"$tmp/byo_fdl1.bin" 0x5000 "$tmp/byo_fdl2.bin" 0x9efffe00 2>&1); rc=$?
check "BYO --stub on --soc none succeeds with warning (no soc_by_stub fdl1 mismatch, rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -qx "verdict=ok" <<<"$2" && grep -qx "soc=none" <<<"$2" && grep -q "warning=exec stub" <<<"$2"' _ "$rc" "$out"

echo "== 11. --stage / -r FDL2 reconnect + SPRD4 banner =="
printf '%s\n' 'misc 1024' 'boot_a 1024' > "$tmp/pt_st"
MOCK_PTABLE="$tmp/pt_st" MOCK_STAGE_FDL2=1 \
	run_mock "$tmp/st2.seq" --stage 2 parts "$tmp/st2.pt" >"$tmp/st2.log" 2>&1; rc=$?
check "--stage 2 reconnects directly in FDL2 and reads parts (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "reconnected in FDL2" "$2" && grep -q "boot_a" "$3"' \
	_ "$rc" "$tmp/st2.log" "$tmp/st2.pt"

MOCK_PTABLE="$tmp/pt_st" MOCK_STAGE_FDL2=1 \
	run_mock "$tmp/str.seq" -r parts "$tmp/str.pt" >"$tmp/str.log" 2>&1; rc=$?
check "-r reconnects directly in FDL2 and reads parts (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "reconnected in FDL2" "$2" && grep -q "boot_a" "$3"' \
	_ "$rc" "$tmp/str.log" "$tmp/str.pt"

MOCK_PTABLE="$tmp/pt_st" MOCK_SPRD4=1 \
	run_mock "$tmp/sprd4.seq" --stage parts "$tmp/sprd4.pt" >"$tmp/sprd4.log" 2>&1; rc=$?
check "--stage handles SPRD4 banner as FDL2 ready (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "SPRD4 detected" "$2" && grep -q "boot_a" "$3"' \
	_ "$rc" "$tmp/sprd4.log" "$tmp/sprd4.pt"

echo "== 12. FDL2 1x recv resend retry on transient timeout =="
MOCK_PTABLE="$tmp/pt_st" MOCK_FDL2_DROP_ONCE=1 \
	run_mock "$tmp/retry.seq" --verbose --timeout 100 "${LOAD[@]}" parts "$tmp/retry.pt" \
	read-part boot_a 0 0x2000 "$tmp/retry_boot.bin" >"$tmp/retry.log" 2>&1; rc=$?
check "FDL2 1x resend retry recovers from transient READ_MIDST timeout (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ "$(stat -c%s "$2" 2>/dev/null || echo 0)" = 8192 ] && grep -q "resending last frame once" "$3"' \
	_ "$rc" "$tmp/retry_boot.bin" "$tmp/retry.log"

echo "== 13. NAND / no-table FDL2 reads + nand_id + ubi<N>m =="
printf '%s\n' 'boot_a 2048' 'misc 1024' > "$tmp/pt_nand"
mkdir -p "$tmp/nand_dump_dir"
out=$(MOCK_PTABLE="$tmp/pt_nand" MOCK_NO_PTABLE=1 \
	run_mock "$tmp/nand.seq" "${LOAD[@]}" \
	nand_id 0x15 check-part boot_a part-size boot_a \
	read-part boot_a 0 full "$tmp/nand_full.bin" \
	read-part boot_a 0 ubi1m "$tmp/nand_ubi.bin" \
	dump boot_a "$tmp/nand_dump_dir" 2>"$tmp/nand.err"); rc=$?
ubi_sz=$(stat -c%s "$tmp/nand_ubi.bin" 2>/dev/null || echo 0)
full_sz=$(stat -c%s "$tmp/nand_full.bin" 2>/dev/null || echo 0)
dump_sz=$(stat -c%s "$tmp/nand_dump_dir/boot_a.img" 2>/dev/null || echo 0)
check "NAND no-table check-part/part-size/read-part full/ubi1m/dump succeed (rc $rc, full=$full_sz ubi=$ubi_sz dump=$dump_sz)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = 2097152 ] && [ "$3" = 2097152 ] && [ "$4" = 1142784 ] && grep -qx "1" <<<"$5" && grep -qx "2097152" <<<"$5"' \
	_ "$rc" "$full_sz" "$dump_sz" "$ubi_sz" "$out"

echo "== 14. Opt-in rawdata 0|1|2 =="
printf '%s\n' 'misc 1024' 'boot_a 1024' > "$tmp/pt_raw"
dd if=/dev/urandom of="$tmp/raw_img.bin" bs=1024 count=96 2>/dev/null
mkdir -p "$tmp/rs0" "$tmp/rs1" "$tmp/rs2"

MOCK_PTABLE="$tmp/pt_raw" MOCK_DA_RAWDATA=2 MOCK_STORE="$tmp/rs0" \
	run_mock "$tmp/raw0.seq" --yes "${LOAD[@]}" parts "$tmp/raw0.pt" \
	write-part boot_a "$tmp/raw_img.bin" >"$tmp/raw0.log" 2>&1; rc=$?
check "rawdata default is OFF (0): no 0x28/0x31/0x33 sent (rc $rc)" \
	bash -c '[ "$1" = 0 ] && cmp -s "$2" "$3" && ! grep -qE "^SEQ (28|31|33) |^RAW " "$4"' \
	_ "$rc" "$tmp/raw_img.bin" "$tmp/rs0/boot_a" "$tmp/raw0.seq"

MOCK_PTABLE="$tmp/pt_raw" MOCK_DA_RAWDATA=2 MOCK_STORE="$tmp/rs1" \
	run_mock "$tmp/raw1.seq" --yes "${LOAD[@]}" parts "$tmp/raw1.pt" \
	rawdata 1 write-part boot_a "$tmp/raw_img.bin" >"$tmp/raw1.log" 2>&1; rc=$?
check "rawdata 1 sends ENABLE_RAW_DATA (0x28) + MIDST_RAW_START (0x31) + raw bytes (rc $rc)" \
	bash -c '[ "$1" = 0 ] && cmp -s "$2" "$3" && grep -q "^SEQ 28 " "$4" && grep -q "^SEQ 31 " "$4" && grep -q "^RAW mode=1 " "$4"' \
	_ "$rc" "$tmp/raw_img.bin" "$tmp/rs1/boot_a" "$tmp/raw1.seq"

MOCK_PTABLE="$tmp/pt_raw" MOCK_DA_RAWDATA=2 MOCK_STORE="$tmp/rs2" \
	run_mock "$tmp/raw2.seq" --yes "${LOAD[@]}" parts "$tmp/raw2.pt" \
	rawdata 2 write-part boot_a "$tmp/raw_img.bin" >"$tmp/raw2.log" 2>&1; rc=$?
check "rawdata 2 sends ENABLE_RAW_DATA (0x28) + MIDST_RAW_START2 (0x33) + raw bytes (rc $rc)" \
	bash -c '[ "$1" = 0 ] && cmp -s "$2" "$3" && grep -q "^SEQ 28 " "$4" && grep -q "^SEQ 33 " "$4" && grep -q "^RAW mode=2 " "$4"' \
	_ "$rc" "$tmp/raw_img.bin" "$tmp/rs2/boot_a" "$tmp/raw2.seq"

out=$("$sh_bin" --dry-run rawdata 9 2>&1); rc=$?
check "rawdata 9 rejected with exit 2 (rc $rc)" bash -c '[ "$1" = 2 ] && grep -q "want 0, 1, or 2" <<<"$2"' _ "$rc" "$out"

echo "== 15. --kick and --kickto MODE =="
MOCK_KICK=1 run_mock "$tmp/kick.seq" --kick ping >"$tmp/kick.log" 2>&1; rc=$?
check "--kick sends diag mode 0x81 + AUTODLOADER frame (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "KICK len=10 cmd=fe mode=81" "$2" && grep -q "KICK len=34 cmd=68" "$2"' \
	_ "$rc" "$tmp/kick.seq"

MOCK_KICK=1 run_mock "$tmp/kickto.seq" --kickto 2 ping >"$tmp/kickto.log" 2>&1; rc=$?
check "--kickto 2 sends custom diag mode 0x82 without AUTODLOADER (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "KICK len=10 cmd=fe mode=82" "$2" && ! grep -q "KICK len=34" "$2"' \
	_ "$rc" "$tmp/kickto.seq"

out=$("$sh_bin" --kickto 128 ping 2>&1); rc=$?
check "--kickto 128 rejected with exit 2 (rc $rc)" bash -c '[ "$1" = 2 ] && grep -q "bad --kickto" <<<"$2"' _ "$rc" "$out"

echo "== 16. CLI validation & edge fixes =="
for bad_opt in "--vid 0" "--vid 0x10000" "--vid zzz" "--pid 0"; do
	# shellcheck disable=SC2086
	out=$("$sh_bin" $bad_opt caps 2>&1); rc=$?
	check "$bad_opt rejected with exit 2 (rc $rc)" bash -c '[ "$1" = 2 ] && grep -q "bad --" <<<"$2"' _ "$rc" "$out"
done

out=$("$sh_bin" --dry-run keep_charge 2 2>&1); rc=$?
check "keep_charge 2 rejected with exit 2 (rc $rc)" bash -c '[ "$1" = 2 ] && grep -q "want 0 or 1" <<<"$2"' _ "$rc" "$out"

out=$("$sh_bin" --dry-run chip-uid 2>&1); rc=$?
check "chip-uid before FDL1 refused with stage error (rc $rc)" \
	bash -c '[ "$1" != 0 ] && grep -q "fdl_stage >= 1" <<<"$2"' _ "$rc" "$out"

# Preserve non-zero offset on read-part nv1
MOCK_PTABLE="$tmp/pt_nv" run_mock "$tmp/nvoff.seq" "${LOAD[@]}" parts "$tmp/nvoff.pt" \
	read-part l_fixnv1 0x1000 0x1000 "$tmp/nvoff.bin" >"$tmp/nvoff.log" 2>&1; rc=$?
check "read-part l_fixnv1 with non-zero offset 0x1000 preserves offset & name (rc $rc)" \
	bash -c '[ "$1" = 0 ] && ! grep -q "l_fixnv1 -> l_fixnv2" "$2" && grep -q "6c005f006600690078006e0076003100" "$3"' \
	_ "$rc" "$tmp/nvoff.log" "$tmp/nvoff.seq"

# UFS storage auto-step 0xf800 (use FDL1 addr 0x5000 so only UFS Da_Info raises step)
MOCK_PTABLE="$tmp/pt_st" MOCK_STORAGE_UFS=1 \
	run_mock "$tmp/ufs.seq" fdl "$FDL1" 0x5000 fdl "$FDL2" 0x9efffe00 parts "$tmp/ufs.pt" \
	read-part boot_a 0 0x20000 "$tmp/ufs_boot.bin" >"$tmp/ufs.log" 2>&1; rc=$?
check "UFS Da_Info auto-raises step to 0xf800 on wire (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ "$(stat -c%s "$2" 2>/dev/null || echo 0)" = 131072 ] && grep -q "^SEQ 11 len=8 00f80000" "$3"' \
	_ "$rc" "$tmp/ufs_boot.bin" "$tmp/ufs.seq"

echo "== 17. ops misc-reboot wipe (dangerous BCB matching misc-wipe.bin) =="
mkdir -p "$tmp/wipe_dir" "$tmp/wipe_state" "$tmp/wipe_store"
dd if=/dev/zero of="$tmp/wipe_misc_in.bin" bs=1024 count=1024 2>/dev/null
MOCK_PTABLE="$tmp/pt_st" MOCK_MISC_IN="$tmp/wipe_misc_in.bin" SPDHOST_STATE_DIR="$tmp/wipe_state" \
	run_mock "$tmp/wipe_pt.seq" "${LOAD[@]}" parts "$tmp/wipe_dir/pt.txt" >"$tmp/wipe_pt.log" 2>&1; rc=$?
wipe_plan=$(SPDHOST_STATE_DIR="$tmp/wipe_state" "$sh_bin" plan "${LOAD[@]}" parts "$tmp/wipe_dir/pt.txt" \
	ops misc-reboot wipe "$tmp/wipe_dir" 2>&1); prc=$?
wipe_sha=$(printf '%s\n' "$wipe_plan" | sed -n 's/^plan-sha256=//p' | tail -1)
want_bcb_sha=$(sha256sum "$root/misc/misc-wipe.bin" | awk '{print $1}')
check "ops misc-reboot wipe plan is class=dangerous with exact misc-wipe.bin sha256 (rc $prc)" \
	bash -c '[ "$1" = 0 ] && [ -n "$2" ] && grep -q "class=dangerous op=reboot-wipe+reset" <<<"$3" && grep -q "data-sha256=$4" <<<"$3"' \
	_ "$prc" "$wipe_sha" "$wipe_plan" "$want_bcb_sha"

MOCK_PTABLE="$tmp/pt_st" MOCK_MISC_IN="$tmp/wipe_misc_in.bin" MOCK_MISC_OUT="$tmp/wipe_misc_out.bin" \
	SPDHOST_STATE_DIR="$tmp/wipe_state" \
	run_mock "$tmp/wipe_exec.seq" --confirm-plan "$wipe_sha" "${LOAD[@]}" parts "$tmp/wipe_dir/pt.txt" \
	ops misc-reboot wipe "$tmp/wipe_dir" >"$tmp/wipe_exec.log" 2>&1; wrc=$?
got_bcb_sha=$(head -c 2048 "$tmp/wipe_misc_out.bin" 2>/dev/null | sha256sum | awk '{print $1}')
check "ops misc-reboot wipe executes via --confirm-plan and writes exact misc-wipe.bin BCB (rc $wrc)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = "$3" ] && ls "$4"/meta/misc-before-*.img >/dev/null 2>&1' \
	_ "$wrc" "$got_bcb_sha" "$want_bcb_sha" "$tmp/wipe_dir"

echo "== 18. v2.1.0 audit fixes (C3/C9/C10/C11) =="
# C9: rawdata mode 1 & 2 clear io->enc_len and never resend stale HDLC on timeout
cat >"$tmp/c9_raw_timeout.c" <<'EOF'
#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64
#include "proto_priv.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

volatile sig_atomic_t spd_interrupted = 0;

static int raw_sent = 0, send_after_raw = 0, enc_len_at_raw = -1;
static struct spd *g_io = NULL;
static FILE *g_report = NULL;

int spd_usb_open(struct spd_usb *u, int fd, unsigned vid, unsigned pid, int timeout_ms) {
	(void)u; (void)fd; (void)vid; (void)pid; (void)timeout_ms; return 0;
}
void spd_usb_close(struct spd_usb *u) { (void)u; }
int spd_usb_reacquire(struct spd_usb *u) { (void)u; return -1; }
int spd_usb_line_state(struct spd_usb *u) { (void)u; return 0; }
void spd_usb_clear_halts(struct spd_usb *u) { (void)u; }
int spd_usb_bulk_send(struct spd_usb *u, const uint8_t *buf, int len) {
	(void)u;
	if (raw_sent) {
		send_after_raw++;
	} else if (len == 4096 && buf[0] == 0xAA) {
		raw_sent = 1;
		enc_len_at_raw = g_io ? g_io->enc_len : -2;
	}
	return len;
}
int spd_usb_bulk_recv(struct spd_usb *u, uint8_t *buf, int cap, int timeout_ms) {
	static const uint8_t ack[] = { 0x7e, 0x00, 0x80, 0x00, 0x00, 0xff, 0x7f, 0x7e };
	(void)u; (void)timeout_ms;
	if (raw_sent) {
		if (g_report) {
			fprintf(g_report, "raw_sent=%d enc_len_at_raw=%d send_after_raw=%d\n",
				raw_sent, enc_len_at_raw, send_after_raw);
			fflush(g_report);
		}
		return 0;
	}
	if (cap < (int)sizeof(ack))
		return -1;
	memcpy(buf, ack, sizeof(ack));
	return (int)sizeof(ack);
}
void spd_slot_forget(struct spd *io) { (void)io; }

static int run_mode(int mode, const char *img_path, const char *rep_path) {
	pid_t pid = fork();
	if (pid == 0) {
		struct spd *io = spd_new(0, 4096);
		g_io = io;
		g_report = fopen(rep_path, "w");
		io->fdl_stage = 2;
		io->flags = SPD_F_TRANSCODE;
		io->da_rawdata = 2;
		io->da_flush_size = 4;
		io->rawdata_mode = mode;
		spd_write_part(io, "boot_a", img_path);
		_exit(0);
	}
	int st = 0;
	if (waitpid(pid, &st, 0) < 0)
		return 1;
	FILE *f = fopen(rep_path, "r");
	if (!f)
		return 2;
	int rs = 0, el = -1, sar = -1;
	int got = fscanf(f, "raw_sent=%d enc_len_at_raw=%d send_after_raw=%d", &rs, &el, &sar);
	fclose(f);
	if (WIFEXITED(st) && WEXITSTATUS(st) != 0 && got == 3 && rs == 1 && el == 0 && sar == 0)
		return 0;
	fprintf(stderr, "mode %d failed: st=0x%x got=%d rs=%d el=%d sar=%d\n", mode, st, got, rs, el, sar);
	return 3;
}

int main(int argc, char **argv) {
	if (argc < 4)
		return 2;
	if (run_mode(1, argv[1], argv[2]) != 0)
		return 1;
	if (run_mode(2, argv[1], argv[3]) != 0)
		return 1;
	return 0;
}
EOF
# shellcheck disable=SC2086
cc ${SPD_TEST_CFLAGS:--O2 -Wall -Wextra -std=c11 -D_FILE_OFFSET_BITS=64} \
	-I"$root/src" "$tmp/c9_raw_timeout.c" "$root/src/proto.c" "$root/src/proto_io.c" \
	"$root/src/events.c" -o "$tmp/c9_raw_timeout" && \
	python3 -c 'import sys; open(sys.argv[1], "wb").write(b"\xaa" * 4096)' "$tmp/c9.img" && \
	"$tmp/c9_raw_timeout" "$tmp/c9.img" "$tmp/c9_m1.rep" "$tmp/c9_m2.rep" 2>"$tmp/c9.err"
rc=$?
check "C9: rawdata mode 1 & 2 clear io->enc_len and never resend HDLC on timeout (rc $rc)" test "$rc" = 0

# C10: check-part & part-size require FDL2 (stage 0 and stage 1)
for cmd in "check-part boot" "part-size boot" "fdl $FDL1 0x65000800 check-part boot" "fdl $FDL1 0x65000800 part-size boot"; do
	# shellcheck disable=SC2086
	out=$("$sh_bin" --dry-run $cmd 2>&1); rc=$?
	check "C10: '$cmd' refused without FDL2 (rc $rc)" \
		bash -c '[ "$1" != 0 ] && grep -q "requires FDL2 (fdl_stage >= 2)" <<<"$2"' _ "$rc" "$out"
done

# C10: spd_frp_reset accepts exact < 2 MiB A/B _size probe on unverified table, still refuses inexact
printf '%s\n' 'prodnv 5120' 'misc 1024' 'uboot_a 1024' 'uboot_b 1024' 'frp 512' 'boot_a 4096' 'boot_b 4096' >"$tmp/pt_frp_c10"
MOCK_PTABLE="$tmp/pt_frp_c10" MOCK_NOPROBE=prodnv MOCK_SLOT=a MOCK_SIZEQ=1 \
	run_mock "$tmp/frp_c10_ok.seq" --yes --dangerous "${LOAD[@]}" parts "$tmp/frp_c10_ok.pt" \
	frp-reset "$tmp/frp_c10_ok.img" >"$tmp/frp_c10_ok.log" 2>&1; rc=$?
fsz=$(stat -c%s "$tmp/frp_c10_ok.img" 2>/dev/null || echo 0)
check "C10: frp-reset succeeds with exact 512 KiB _size probe on unverified A/B table (rc $rc, sz=$fsz)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = 524288 ] && grep -q "verified 0" "$3" && grep -q "DANGEROUS frp-reset: erased frp" "$4"' \
	_ "$rc" "$fsz" "$tmp/frp_c10_ok.pt" "$tmp/frp_c10_ok.log"

MOCK_PTABLE="$tmp/pt_frp_c10" MOCK_NOPROBE=prodnv MOCK_SLOT=a \
	run_mock "$tmp/frp_c10_no.seq" --yes --dangerous "${LOAD[@]}" parts "$tmp/frp_c10_no.pt" \
	frp-reset "$tmp/frp_c10_no.img" >"$tmp/frp_c10_no.log" 2>&1; rc=$?
check "C10: frp-reset still refuses inexact < 2 MiB binary-search probe on unverified table (rc $rc)" \
	bash -c '[ "$1" != 0 ] && grep -q "device gave no size for frp; nothing erased" "$2" && [ ! -e "$3" ]' \
	_ "$rc" "$tmp/frp_c10_no.log" "$tmp/frp_c10_no.img"

# C11: dump.sh ops_dump_session uses read_only_ending
cat >"$tmp/c11_runner" <<'R'
#!/usr/bin/env bash
printf '%s\n' "$*" > "$REC"
exit 0
R
chmod +x "$tmp/c11_runner"
for ba in reboot-recovery reboot-fastboot; do
	mkdir -p "$tmp/c11_dd_$ba/meta"
	printf 'ok boot_a boot_a.img\n' >"$tmp/c11_dd_$ba/meta/dump-manifest.txt"
	REC="$tmp/c11_rec_$ba" SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER="$tmp/c11_runner" \
		SPDHOST_MENU_CONFIG="$tmp/none.conf" SPDHOST_DUMP_DIR="$tmp/c11_dd_$ba" \
		bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
		BOOT_AFTER=$2 FDL1=$3 FDL1_ADDR=0x65000800 FDL2=$4 FDL2_ADDR=0x9efffe00
		require_spdhost_cap() { return 0; }; ready() { return 0; }; exec_addr_value() { return 1; }
		ops_dump_session boot' _ "$root" "$ba" "$FDL1" "$FDL2" >/dev/null 2>&1
	check "C11: ops_dump_session with BOOT_AFTER=$ba ends with power-off" \
		bash -c 'grep -q " power-off$" "$1" && ! grep -q " $2" "$1"' _ "$tmp/c11_rec_$ba" "$ba"
done

# C11: misc.sh restore_misc_menu SHA256SUMS basename match in meta/
mkdir -p "$tmp/c11_md/meta"
printf 'MISC-BACKUP-PAYLOAD-1234' >"$tmp/c11_md/meta/misc-before-20260101-000000.img"
bsha=$(sha256sum "$tmp/c11_md/meta/misc-before-20260101-000000.img" | awk '{print $1}')
printf '%s  %s\n' "$bsha" "misc-before-20260101-000000.img" >"$tmp/c11_md/meta/SHA256SUMS"
out=$(SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true SPDHOST_MENU_CONFIG="$tmp/none.conf" \
	SPDHOST_DUMP_DIR="$tmp/c11_md" \
	bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
	need_loaders() { return 0; }
	confirm_misc_write() { return 0; }
	guarded_misc_session() { echo "RESTORED:$*"; return 0; }
	printf "1\n" | restore_misc_menu' _ "$root" 2>&1); rc=$?
check "C11: restore_misc_menu verifies meta/ backup against basename SHA256SUMS line (rc $rc)" \
	bash -c '[ "$1" = 0 ] && grep -q "sha256 OK (SHA256SUMS)" <<<"$2" && grep -q "RESTORED:restore misc write-part misc " <<<"$2"' \
	_ "$rc" "$out"

printf 'TAMPERED-PAYLOAD' >"$tmp/c11_md/meta/misc-before-20260101-000000.img"
out=$(SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true SPDHOST_MENU_CONFIG="$tmp/none.conf" \
	SPDHOST_DUMP_DIR="$tmp/c11_md" \
	bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
	need_loaders() { return 0; }
	confirm_misc_write() { return 0; }
	guarded_misc_session() { echo "RESTORED:$*"; return 0; }
	printf "1\n" | restore_misc_menu' _ "$root" 2>&1); rc=$?
check "C11: restore_misc_menu refuses tampered meta/ backup (rc $rc)" \
	bash -c '[ "$1" != 0 ] && grep -q "sha256 mismatch" <<<"$2" && ! grep -q "RESTORED:" <<<"$2"' \
	_ "$rc" "$out"

# C3: unlock.sh allows ums312/universal (ships fdl2-cboot.bin), refuses ums9230/universal
if [[ -f $root/fdl/ums312/universal/fdl2-cboot.bin ]]; then
	out=$(SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true SPDHOST_MENU_CONFIG="$tmp/none.conf" \
		bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
		SOC=ums312 DEVICE=universal
		FDL1="$1/fdl/ums312/universal/fdl1-dl.bin"
		FDL2="$1/fdl/ums312/universal/fdl2-dl.bin"
		spdhost_has_image_tools() { return 0; }
		confirm_dangerous() { echo "REACHED_CONFIRM"; return 1; }
		unlock_bootloader_menu' _ "$root" 2>&1)
	check "C3: unlock.sh allows ums312/universal (ships fdl2-cboot.bin)" \
		bash -c 'grep -q "REACHED_CONFIRM" <<<"$1" && ! grep -q "no model-specific fdl2-cboot.bin" <<<"$1"' _ "$out"
fi
if [[ -f $root/fdl/ums9230/universal/fdl1-dl.bin ]]; then
	out=$(SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true SPDHOST_MENU_CONFIG="$tmp/none.conf" \
		bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
		SOC=ums9230 DEVICE=universal
		FDL1="$1/fdl/ums9230/universal/fdl1-dl.bin"
		FDL2="$1/fdl/ums9230/universal/fdl2-dl.bin"
		spdhost_has_image_tools() { return 0; }
		confirm_dangerous() { echo "REACHED_CONFIRM"; return 1; }
		unlock_bootloader_menu' _ "$root" 2>&1); rc=$?
	check "C3: unlock.sh still refuses ums9230/universal (no fdl2-cboot.bin) (rc $rc)" \
		bash -c '[ "$1" != 0 ] && grep -q "no model-specific fdl2-cboot.bin" <<<"$2" && ! grep -q "REACHED_CONFIRM" <<<"$2"' \
		_ "$rc" "$out"
fi

echo "== 19. v2.2.0 regressions (H1 SPRD4, H2 NAND/UBI read-parts, erase-part guard, usb-scan) =="

# 19a. usb-scan: empty, sysfs prioritization, direct /dev/bus/usb descriptor fallback, arg validation
mkdir -p "$tmp/uscan_empty_sys" "$tmp/uscan_empty_dev"
out=$(SPDHOST_USB_SCAN_NO_LIBUSB=1 USB_SYSFS_ROOT="$tmp/uscan_empty_sys" \
	SPDHOST_USBFS_ROOT="$tmp/uscan_empty_dev" "$sh_bin" usb-scan 2>&1); rc=$?
check "usb-scan exits 0 with empty output when 0 devices found (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ -z "$2" ]' _ "$rc" "$out"

mkdir -p "$tmp/uscan_sys/1-1" "$tmp/uscan_sys/1-2" "$tmp/uscan_sys/1-3"
printf '1\n' >"$tmp/uscan_sys/1-1/busnum"; printf '2\n' >"$tmp/uscan_sys/1-1/devnum"
printf '046d\n' >"$tmp/uscan_sys/1-1/idVendor"; printf 'c52b\n' >"$tmp/uscan_sys/1-1/idProduct"
printf '12\n' >"$tmp/uscan_sys/1-1/speed"; printf 'Logitech\n' >"$tmp/uscan_sys/1-1/manufacturer"
printf 'USB Receiver\n' >"$tmp/uscan_sys/1-1/product"
printf '1\n' >"$tmp/uscan_sys/1-2/busnum"; printf '4\n' >"$tmp/uscan_sys/1-2/devnum"
printf '1782\n' >"$tmp/uscan_sys/1-2/idVendor"; printf '4d03\n' >"$tmp/uscan_sys/1-2/idProduct"
printf '480\n' >"$tmp/uscan_sys/1-2/speed"; printf 'Spreadtrum\n' >"$tmp/uscan_sys/1-2/manufacturer"
printf 'SPRD U2S Diag\n' >"$tmp/uscan_sys/1-2/product"
printf '1\n' >"$tmp/uscan_sys/1-3/busnum"; printf '5\n' >"$tmp/uscan_sys/1-3/devnum"
printf '1782\n' >"$tmp/uscan_sys/1-3/idVendor"; printf '4d00\n' >"$tmp/uscan_sys/1-3/idProduct"
printf '480\n' >"$tmp/uscan_sys/1-3/speed"; printf 'Unisoc\n' >"$tmp/uscan_sys/1-3/manufacturer"
printf 'SPRD BROM\n' >"$tmp/uscan_sys/1-3/product"
out=$(SPDHOST_USB_SCAN_NO_LIBUSB=1 USB_SYSFS_ROOT="$tmp/uscan_sys" \
	SPDHOST_USBFS_ROOT="$tmp/uscan_empty_dev" "$sh_bin" usb-scan 2>&1); rc=$?
line1=$(printf '%s\n' "$out" | sed -n 1p)
line2=$(printf '%s\n' "$out" | sed -n 2p)
line3=$(printf '%s\n' "$out" | sed -n 3p)
check "usb-scan formats structured lines and prioritizes 1782:4d00 > 1782:4d03 > other (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = "bus=1 dev=5 vid=1782 pid=4d00 speed=high mfg=Unisoc prod=SPRD BROM" ] && [ "$3" = "bus=1 dev=4 vid=1782 pid=4d03 speed=high mfg=Spreadtrum prod=SPRD U2S Diag" ] && [ "$4" = "bus=1 dev=2 vid=046d pid=c52b speed=full mfg=Logitech prod=USB Receiver" ]' \
	_ "$rc" "$line1" "$line2" "$line3"

# Direct /dev/bus/usb/*/* 18-byte USB Device Descriptor fallback when sysfs is unavailable
mkdir -p "$tmp/uscan_dev/002"
python3 - "$tmp/uscan_dev/002/007" <<'PY'
import struct, sys
# USB_DT_DEVICE (18 bytes): bLength=18, bDescriptorType=1, bcdUSB=0x0200,
# class/sub/proto/mps0=0, idVendor=0x1782, idProduct=0x4d00, bcdDevice=0x0100, strings=0, cfg=1
desc = struct.pack('<BBHBBBBHHHBBBB', 18, 1, 0x0200, 0, 0, 0, 64, 0x1782, 0x4d00, 0x0100, 0, 0, 0, 1)
open(sys.argv[1], 'wb').write(desc)
PY
out=$(SPDHOST_USB_SCAN_NO_LIBUSB=1 USB_SYSFS_ROOT="$tmp/uscan_empty_sys" \
	SPDHOST_USBFS_ROOT="$tmp/uscan_dev" "$sh_bin" usb-scan 2>&1); rc=$?
check "usb-scan parses /dev/bus/usb/*/* 18-byte descriptor directly without sysfs (rc $rc)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = "bus=2 dev=7 vid=1782 pid=4d00 speed=high mfg=- prod=-" ]' _ "$rc" "$out"

# 19b. Resolved erase-part guard (misc, misc_a, misc_b, numeric 0 -> splloader, numeric 1 -> misc)
printf '%s\n' 'misc 1024' 'misc_a 1024' 'misc_b 1024' 'boot_a 4096' >"$tmp/pt_erase_guard"
for target in misc misc_a misc_b 0 1; do
	MOCK_PTABLE="$tmp/pt_erase_guard" run_mock "$tmp/eg_${target}.seq" --yes --dangerous \
		"${LOAD[@]}" parts "$tmp/eg_${target}.pt" erase-part "$target" >"$tmp/eg_${target}.log" 2>&1; rc=$?
	check "erase-part $target refused on resolved name with zero ERASE frames (rc $rc)" \
		bash -c '[ "$1" != 0 ] && grep -q "erase-part: refusing" "$2" && ! grep -q "^SEQ 0a " "$3"' \
		_ "$rc" "$tmp/eg_${target}.log" "$tmp/eg_${target}.seq"
done

# 19c. H2: spd_read_parts UBI filename scaling & NAND no-table probing
printf '%s\n' 'boot_a 2048' 'system 2048' >"$tmp/pt_h2"
cat >"$tmp/ubi_nand.xml" <<'EOF'
<Partitions>
	<Partition id="boot_a" size="1"/>
	<Partition id="system" size="0xffffffff"/>
</Partitions>
EOF
mkdir -p "$tmp/h2_out"
MOCK_PTABLE="$tmp/pt_h2" MOCK_NO_PTABLE=1 run_mock "$tmp/h2.seq" "${LOAD[@]}" \
	nand_id 0x15 read-parts "$tmp/ubi_nand.xml" "$tmp/h2_out" >"$tmp/h2.log" 2>&1; rc=$?
h2_boot=$(stat -c%s "$tmp/h2_out/boot_a.bin" 2>/dev/null || echo 0)
h2_sys=$(stat -c%s "$tmp/h2_out/system.bin" 2>/dev/null || echo 0)
check "H2: read-parts ubi_nand.xml on no-table NAND scales UBI (1142784) & probes 0xffffffff (2097152) (rc $rc, boot=$h2_boot sys=$h2_sys)" \
	bash -c '[ "$1" = 0 ] && [ "$2" = 1142784 ] && [ "$3" = 2097152 ]' _ "$rc" "$h2_boot" "$h2_sys"

# 19d. H1: spd_do_fdl handles io->sprd4 one-loader devices cleanly (BootROM & FDL1 SPRD4)
cat >"$tmp/sprd4_unit.c" <<'EOF'
#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64
#include "cli_priv.h"
#include "writecmd.h"
#include "plan.h"
#include "util.h"
#include <stdio.h>
#include <string.h>

static int mode_sprd4_at = 0; /* 1 = BootROM VER, 2 = FDL1 VER */
static int n_send_loader = 0, n_exec = 0, n_flash_info = 0, n_parts_ensure = 0;

int spd_usb_line_state(struct spd_usb *u) { (void)u; return 0; }
void spd_brom_after_line_state(struct spd *io) { (void)io; }
int spd_check_baud(struct spd *io, int nb, int tries) {
	(void)nb; (void)tries;
	if (mode_sprd4_at == 1) io->sprd4 = 1;
	return 0;
}
int spd_check_baud_loader(struct spd *io) {
	if (mode_sprd4_at == 2) io->sprd4 = 1;
	return 0;
}
int spd_connect(struct spd *io) { (void)io; return 0; }
int spd_keep_charge(struct spd *io) { (void)io; return 0; }
int spd_send_loader(struct spd *io, const char *p, uint32_t a) {
	(void)io; (void)p; (void)a; n_send_loader++; return 0;
}
int spd_send_loader_appended(struct spd *io, const char *p, uint32_t a, const char *s, uint32_t sa) {
	(void)io; (void)p; (void)a; (void)s; (void)sa; n_send_loader++; return 0;
}
int spd_send_exec_file(struct spd *io, const char *p, uint32_t a) {
	(void)io; (void)p; (void)a; return 0;
}
int spd_exec(struct spd *io, int ms, int allow) {
	(void)io; (void)ms; (void)allow; n_exec++; return 0;
}
int spd_flash_info(struct spd *io) { (void)io; n_flash_info++; return 0; }
int spd_parts_ensure(struct spd *io) { (void)io; n_parts_ensure++; return 0; }
int spd_active_slot(struct spd *io) { (void)io; return 0; }
int spd_lookup_part(struct spd *io, const char *n, int s, char *o, size_t c, uint64_t *sz) {
	(void)io; (void)n; (void)s; (void)o; (void)c; (void)sz; return -1;
}
int spd_write_misc_image(struct spd *io, int y, const char *p, int m) {
	(void)io; (void)y; (void)p; (void)m; return 0;
}
void spd_authorize_write(int y, const char *w, const char *n, const uint8_t *h, size_t d) {
	(void)y; (void)w; (void)n; (void)h; (void)d;
}
int spd_write_named(struct spd *io, const char *n, const char *p, int s) {
	(void)io; (void)n; (void)p; (void)s; return 0;
}
int spd_plan_readback(struct spd *io, const char *n, int s, const char *p) {
	(void)io; (void)n; (void)s; (void)p; return 0;
}
int spd_file_len(const char *p, uint64_t *o) { (void)p; (void)o; return -1; }
int spd_ptab_sizes_verified(const struct spd *io) { (void)io; return 1; }
uint64_t spd_check_partition_ex(struct spd *io, const char *n, int ns, int ab, int *ex) {
	(void)io; (void)n; (void)ns; (void)ab; (void)ex; return 0;
}
int spd_read_part(struct spd *io, const char *n, uint64_t off, uint64_t sz, const char *o) {
	(void)io; (void)n; (void)off; (void)sz; (void)o; return 0;
}
int spd_erase_part(struct spd *io, const char *n) { (void)io; (void)n; return 0; }
int spd_find_part(const struct spd *io, const char *n) { (void)io; (void)n; return -1; }
void spd_confirm(int y, const char *a, const char *b) { (void)y; (void)a; (void)b; }
struct spd_op *spd_plan_writes(struct spd *io, const char *d, int f, int fl, int *n) {
	(void)io; (void)d; (void)f; (void)fl; if (n) *n = 0; return NULL;
}
int spd_set_active_slot(struct spd *io, int y, char w, int f, int b) {
	(void)io; (void)y; (void)w; (void)f; (void)b; return 0;
}

int main(void) {
	struct spd io;

	/* Case 1: BootROM returns SPRD4 -> skips FDL1 & FDL2 uploads, advances to stage 2, 2nd fdl skipped */
	memset(&io, 0, sizeof(io));
	mode_sprd4_at = 1; n_send_loader = n_exec = n_flash_info = n_parts_ensure = 0;
	spd_do_fdl(&io, 1, "fdl1.bin", 0x5500);
	if (io.fdl_stage != 2 || n_send_loader != 0 || n_exec != 2 || n_flash_info != 1 || n_parts_ensure != 1) {
		fprintf(stderr, "case1 failed: stage=%d send=%d exec=%d fi=%d pe=%d\n",
			io.fdl_stage, n_send_loader, n_exec, n_flash_info, n_parts_ensure);
		return 1;
	}
	spd_do_fdl(&io, 0, "fdl2.bin", 0x9efffe00);
	if (io.fdl_stage != 2 || n_send_loader != 0 || n_exec != 2) {
		fprintf(stderr, "case1 2nd fdl failed: stage=%d send=%d exec=%d\n",
			io.fdl_stage, n_send_loader, n_exec);
		return 2;
	}

	/* Case 2: FDL1 returns SPRD4 -> uploads FDL1 once, skips FDL2 upload, advances to stage 2 */
	memset(&io, 0, sizeof(io));
	mode_sprd4_at = 2; n_send_loader = n_exec = n_flash_info = n_parts_ensure = 0;
	spd_do_fdl(&io, 1, "fdl1.bin", 0x5500);
	if (io.fdl_stage != 2 || n_send_loader != 1 || n_exec != 2 || n_flash_info != 1 || n_parts_ensure != 1) {
		fprintf(stderr, "case2 failed: stage=%d send=%d exec=%d fi=%d pe=%d\n",
			io.fdl_stage, n_send_loader, n_exec, n_flash_info, n_parts_ensure);
		return 3;
	}
	spd_do_fdl(&io, 0, "fdl2.bin", 0x9efffe00);
	if (io.fdl_stage != 2 || n_send_loader != 1 || n_exec != 2)
		return 4;

	/* Case 3: Reconnected at stage 1 with sprd4=1 -> skips FDL2 upload, executes FDL2 */
	memset(&io, 0, sizeof(io));
	io.fdl_stage = 1; io.sprd4 = 1;
	n_send_loader = n_exec = n_flash_info = n_parts_ensure = 0;
	spd_do_fdl(&io, 0, "fdl2.bin", 0x9efffe00);
	if (io.fdl_stage != 2 || n_send_loader != 0 || n_exec != 1 || n_flash_info != 1 || n_parts_ensure != 1)
		return 5;

	return 0;
}
EOF
"${CC:-cc}" "${san_flags[@]}" -std=c11 -D_FILE_OFFSET_BITS=64 -I"$root/src" \
	-o "$tmp/sprd4_unit" "$tmp/sprd4_unit.c" "$root/src/part_ops.c" 2>"$tmp/sprd4_unit.err"
check "H1: spd_do_fdl SPRD4 unit skips FDL1/FDL2 uploads and advances via EXEC_DATA" \
	bash -c '[ -x "$1" ] && "$1"' _ "$tmp/sprd4_unit"

echo
echo "v2-core-regressions: $pass passed, $fail failed"
(( fail == 0 ))
