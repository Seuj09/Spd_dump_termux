#!/usr/bin/env bash
# Offline unit tests for scripts/install-termux.sh (arch detection, flags,
# local zip unpack, and SHA-256 verification).
# Usage (from no-root/): tests/install-termux.sh
set -uo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
inst="$root/scripts/install-termux.sh"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }

# ---- 1. --help ----
out=$(bash "$inst" --help 2>&1); rc=$?
check "install-termux --help exits 0 (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -q -- '--arch' <<<\"\$1\"" _ "$out"

# ---- 2. Architecture detection ----
out=$(SPDHOST_UNAME_M=aarch64 bash "$inst" --dry-run --dir "$tmp/d1" 2>&1); rc=$?
check "detects aarch64 -> arm64 (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -qx 'arch=arm64' <<<\"\$1\" && grep -qx 'dest=$tmp/d1/spdhost-arm64' <<<\"\$1\"" _ "$out"

for m in armv7l armv8l; do
	out=$(SPDHOST_UNAME_M="$m" bash "$inst" --dry-run --dir "$tmp/d2" 2>&1); rc=$?
	check "detects $m -> arm32 (rc $rc)" \
		bash -c "[ $rc = 0 ] && grep -qx 'arch=arm32' <<<\"\$1\"" _ "$out"
done

out=$(SPDHOST_UNAME_M=x86_64 bash "$inst" --dry-run 2>&1); rc=$?
check "refuses unsupported arch x86_64 without --arch (rc $rc)" \
	bash -c "[ $rc != 0 ] && grep -q 'unsupported host architecture' <<<\"\$1\"" _ "$out"

out=$(SPDHOST_UNAME_M=x86_64 bash "$inst" --arch arm64 --dry-run --tag v1 2>&1); rc=$?
check "--arch arm64 overrides uname -m and honors --tag (rc $rc)" \
	bash -c "[ $rc = 0 ] && grep -qx 'arch=arm64' <<<\"\$1\" && grep -qx 'tag=v1' <<<\"\$1\"" _ "$out"

out=$(bash "$inst" --arch mips --dry-run 2>&1); rc=$?
check "refuses bad --arch mips (rc $rc)" test "$rc" != 0

# ---- 3. Local zip unpack + SHA-256 verification ----
if ! command -v unzip >/dev/null 2>&1 && command -v python3 >/dev/null 2>&1; then
	mkdir -p "$tmp/unzip-shim"
	cat >"$tmp/unzip-shim/unzip" <<'UNZ'
#!/usr/bin/env bash
dest=. zip=""
while (( $# > 0 )); do
	case $1 in
		-d) dest=$2; shift 2 ;;
		-*) shift ;;
		*)  zip=$1; shift ;;
	esac
done
python3 -c 'import sys,zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' "$zip" "$dest"
UNZ
	chmod +x "$tmp/unzip-shim/unzip"
	PATH="$tmp/unzip-shim:$PATH"
fi
if command -v unzip >/dev/null 2>&1; then
	mkdir -p "$tmp/fake/spdhost-arm64/scripts"
	printf '#!/bin/sh\necho "self-test ok"\n' > "$tmp/fake/spdhost-arm64/spdhost"
	chmod +x "$tmp/fake/spdhost-arm64/spdhost"
	printf '#!/bin/sh\necho menu\n' > "$tmp/fake/spdhost-arm64/scripts/menu.sh"
	python3 - "$tmp/pkg.zip" "$tmp/fake" <<'PY'
import os, sys, zipfile
out, src = sys.argv[1:]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for d, ds, fs in os.walk(src):
        ds.sort()
        for f in sorted(fs):
            p = os.path.join(d, f)
            rel = os.path.relpath(p, src)
            info = zipfile.ZipInfo.from_file(p, arcname=rel)
            with open(p, "rb") as fh:
                z.writestr(info, fh.read())
PY
	good_sha=$(sha256sum "$tmp/pkg.zip" | awk '{print $1}')
	bad_sha="0000000000000000000000000000000000000000000000000000000000000000"

	out=$(bash "$inst" --no-pkg --arch arm64 --dir "$tmp/out_bad" --zip "$tmp/pkg.zip" --sha256 "$bad_sha" 2>&1); rc=$?
	check "refuses local zip with bad --sha256 before unpacking (rc $rc)" \
		bash -c "[ $rc != 0 ] && grep -q 'SHA-256 mismatch' <<<\"\$1\" && [ ! -e '$tmp/out_bad/spdhost-arm64' ]" _ "$out"

	out=$(bash "$inst" --no-pkg --arch arm64 --dir "$tmp/out_ok" --zip "$tmp/pkg.zip" --sha256 "$good_sha" 2>&1); rc=$?
	check "unpacks local zip with valid --sha256 and runs self-test (rc $rc)" \
		bash -c "[ $rc = 0 ] && grep -q 'SHA-256 OK' <<<\"\$1\" && [ -f '$tmp/out_ok/spdhost-arm64/scripts/menu.sh' ]" _ "$out"

	# ---- 4. Remote release resolution (mocked curl) ----
	mkdir -p "$tmp/bin"
	cat >"$tmp/bin/curl" <<'MOCK'
#!/usr/bin/env bash
out="" url=""
while (( $# > 0 )); do
	case $1 in
		-o) out=$2; shift 2 ;;
		-H) shift 2 ;;
		-*) shift ;;
		*)  url=$1; shift ;;
	esac
done
printf '%s\n' "$url" >> "$MOCK_CURL_LOG"
case $url in
	*/releases/latest|*/releases/tags/*|*/releases\?*)
		[[ ${MOCK_API_FAIL:-0} == 1 ]] && exit 22
		cat "$MOCK_API_JSON"
		;;
	*SHA256SUMS)
		[[ ${MOCK_NO_SUMS:-0} == 1 ]] && exit 22
		cp "$MOCK_SUMS_FILE" "$out"
		;;
	*.zip.sha256)
		exit 22
		;;
	*.zip)
		cp "$MOCK_ZIP_FILE" "$out"
		;;
	*)
		exit 22
		;;
esac
MOCK
	chmod +x "$tmp/bin/curl"

	# Latest release with v2.0.0 zip name + decoy URL in release body
	cat >"$tmp/api-latest.json" <<JSON
{"tag_name":"v2.0.0","body":"old link https://github.com/Seuj09/Spd_dump_termux/releases/download/old/spdhost-arm64-static-0000000.zip","assets":[{"browser_download_url":"https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.0.0/spdhost-arm64-static-v2.0.0.zip"}]}
JSON
	printf '%s  spdhost-arm64-static-v2.0.0.zip\n' "$good_sha" >"$tmp/SHA256SUMS"
	: >"$tmp/curl.log"
	out=$(PATH="$tmp/bin:$PATH" MOCK_CURL_LOG="$tmp/curl.log" MOCK_API_JSON="$tmp/api-latest.json" \
		MOCK_SUMS_FILE="$tmp/SHA256SUMS" MOCK_ZIP_FILE="$tmp/pkg.zip" \
		bash "$inst" --no-pkg --arch arm64 --dir "$tmp/out_latest" 2>&1); rc=$?
	check "default queries /releases/latest, parses browser_download_url (v2.0.0), verifies SHA256SUMS (rc $rc)" \
		bash -c "[ $rc = 0 ] && grep -q '/releases/latest$' '$tmp/curl.log' && grep -q 'v2.0.0/spdhost-arm64-static-v2.0.0.zip$' '$tmp/curl.log' && ! grep -q '0000000.zip' '$tmp/curl.log' && grep -q 'SHA-256 OK' <<<\"\$1\"" _ "$out"

	# --prerelease queries /releases?per_page=15 and supports <sha7> zip names
	cat >"$tmp/api-pre.json" <<JSON
[{"tag_name":"spdhost-exp-abc1234","assets":[{"browser_download_url":"https://github.com/Seuj09/Spd_dump_termux/releases/download/spdhost-exp-abc1234/spdhost-arm64-static-abc1234.zip"}]}]
JSON
	printf '%s  spdhost-arm64-static-abc1234.zip\n' "$good_sha" >"$tmp/SHA256SUMS.pre"
	: >"$tmp/curl.log"
	out=$(PATH="$tmp/bin:$PATH" MOCK_CURL_LOG="$tmp/curl.log" MOCK_API_JSON="$tmp/api-pre.json" \
		MOCK_SUMS_FILE="$tmp/SHA256SUMS.pre" MOCK_ZIP_FILE="$tmp/pkg.zip" \
		bash "$inst" --no-pkg --prerelease --arch arm64 --dir "$tmp/out_pre" 2>&1); rc=$?
	check "--prerelease queries /releases?per_page=15 and supports <sha7> zip (rc $rc)" \
		bash -c "[ $rc = 0 ] && grep -q '/releases?per_page=15$' '$tmp/curl.log' && grep -q 'SHA-256 OK' <<<\"\$1\"" _ "$out"

	# Missing SHA256SUMS refused by default, allowed with warning under --allow-unverified
	: >"$tmp/curl.log"
	out=$(PATH="$tmp/bin:$PATH" MOCK_CURL_LOG="$tmp/curl.log" MOCK_API_JSON="$tmp/api-latest.json" \
		MOCK_NO_SUMS=1 MOCK_ZIP_FILE="$tmp/pkg.zip" \
		bash "$inst" --no-pkg --arch arm64 --dir "$tmp/out_nosums" 2>&1); rc=$?
	check "refuses remote install when SHA256SUMS is missing (rc $rc)" \
		bash -c "[ $rc != 0 ] && grep -q 'refusing unverified download' <<<\"\$1\" && [ ! -e '$tmp/out_nosums/spdhost-arm64' ]" _ "$out"

	out=$(PATH="$tmp/bin:$PATH" MOCK_CURL_LOG="$tmp/curl.log" MOCK_API_JSON="$tmp/api-latest.json" \
		MOCK_NO_SUMS=1 MOCK_ZIP_FILE="$tmp/pkg.zip" \
		bash "$inst" --no-pkg --allow-unverified --arch arm64 --dir "$tmp/out_unver" 2>&1); rc=$?
	check "--allow-unverified warns loudly and unpacks when SHA256SUMS is missing (rc $rc)" \
		bash -c "[ $rc = 0 ] && grep -q 'WARNING: SHA256SUMS missing' <<<\"\$1\" && [ -f '$tmp/out_unver/spdhost-arm64/scripts/menu.sh' ]" _ "$out"

	# API failure exits cleanly without unbound variable crash
	out=$(PATH="$tmp/bin:$PATH" MOCK_CURL_LOG="$tmp/curl.log" MOCK_API_FAIL=1 \
		bash "$inst" --no-pkg --arch arm64 --dir "$tmp/out_fail" 2>&1); rc=$?
	check "failed release query exits cleanly with no unbound-variable crash (rc $rc)" \
		bash -c "[ $rc != 0 ] && grep -q 'could not query GitHub releases' <<<\"\$1\" && ! grep -q 'unbound variable' <<<\"\$1\"" _ "$out"
fi

echo "install-termux: $pass passed, $fail failed"
exit $((fail > 0))
