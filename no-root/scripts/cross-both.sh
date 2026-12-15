#!/usr/bin/env bash
# Build static arm32 and arm64 packages, then one zip with both trees.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
out=$root/dist
OUT="$out/arm32" "$here/cross-arm32.sh"
OUT="$out/arm64" "$here/cross-arm64.sh"
sha=$(git -C "$root" rev-parse HEAD 2>/dev/null || echo unknown)
short=$(printf '%s' "$sha" | cut -c1-7)
zipname=spdhost-arm32-arm64-static-$short.zip
python3 - "$out/$zipname" "$out/arm32/pkg" "$out/arm64/pkg" <<'PY'
import os, sys, zipfile
out, arm32, arm64 = sys.argv[1:]
def add(z, src, rootname):
    for d, ds, fs in os.walk(src):
        ds.sort()
        for f in sorted(fs):
            p = os.path.join(d, f)
            rel = os.path.relpath(p, src)
            info = zipfile.ZipInfo.from_file(p, arcname=os.path.join(rootname, rel))
            info.compress_type = zipfile.ZIP_DEFLATED
            with open(p, "rb") as fh:
                z.writestr(info, fh.read())
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    add(z, arm32, "spdhost-arm32")
    add(z, arm64, "spdhost-arm64")
print(out)
PY
# P0-6: the loader pack the app imports (fdl/ + fdl/index), with its own
# .sha256 next to it; also listed in SHA256SUMS.
"$here/fdl-pack.sh" "$out" "$short" >/dev/null
( cd "$out" && sha256sum \
	arm32/spdhost arm32/spd_dump arm32/spdhost-arm32-static-"$short".zip \
	arm64/spdhost arm64/spd_dump arm64/spdhost-arm64-static-"$short".zip \
	"$zipname" fdl-pack-"$short".zip >SHA256SUMS )
echo
echo "both -> $out/$zipname"
cat "$out/SHA256SUMS"
