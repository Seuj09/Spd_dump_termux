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
fi

echo "install-termux: $pass passed, $fail failed"
exit $((fail > 0))
