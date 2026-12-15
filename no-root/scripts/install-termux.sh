#!/usr/bin/env bash
# Termux (no-root) installer for prebuilt static spdhost + spd_dump zips.
# Auto-detects arm64 (aarch64) vs arm32 (armv7l/armv8l), installs required
# Termux packages, fetches the release zip, verifies SHA256SUMS when present,
# and unpacks into ~/spdhost-<arch>.
#
# Usage:
#   bash install-termux.sh [options]
#   curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/no-root/scripts/install-termux.sh | bash
#
# Options:
#   --arch arm64|arm32   override uname -m auto-detection
#   --tag TAG            install a specific GitHub release tag (default: latest release)
#   --repo OWNER/REPO    GitHub repository (default: Seuj09/Spd_dump_termux)
#   --dir DIR            parent directory to unpack into (default: $HOME)
#   --zip FILE           install from a local zip instead of downloading
#   --sha256 HEX         expected SHA-256 of --zip (verified before unpacking)
#   --no-pkg             skip pkg install / termux-setup-storage
#   --dry-run            print resolved URL/paths and exit without modifying disk
#   -h, --help           show this help
set -euo pipefail

REPO=${SPDHOST_REPO:-Seuj09/Spd_dump_termux}
ARCH=""
TAG=""
DEST=${HOME:-/tmp}
LOCAL_ZIP=""
EXPECT_SHA=""
DO_PKG=1
DRY_RUN=0

usage() {
	sed -n '2,21p' "$0" | sed 's/^# \{0,1\}//'
}

die() {
	echo "install-termux: $*" >&2
	exit 1
}

while (( $# > 0 )); do
	case $1 in
		--arch)    [[ $# -ge 2 ]] || die "--arch requires a value"; ARCH=$2; shift 2 ;;
		--tag)     [[ $# -ge 2 ]] || die "--tag requires a value"; TAG=$2; shift 2 ;;
		--repo)    [[ $# -ge 2 ]] || die "--repo requires a value"; REPO=$2; shift 2 ;;
		--dir)     [[ $# -ge 2 ]] || die "--dir requires a value"; DEST=$2; shift 2 ;;
		--zip)     [[ $# -ge 2 ]] || die "--zip requires a value"; LOCAL_ZIP=$2; shift 2 ;;
		--sha256)  [[ $# -ge 2 ]] || die "--sha256 requires a value"; EXPECT_SHA=$2; shift 2 ;;
		--no-pkg)  DO_PKG=0; shift ;;
		--dry-run) DRY_RUN=1; shift ;;
		-h|--help) usage; exit 0 ;;
		*)         die "unknown option: $1 (try --help)" ;;
	esac
done

detect_arch() {
	local m
	m=${SPDHOST_UNAME_M:-$(uname -m)}
	case $m in
		aarch64|arm64) echo arm64 ;;
		armv7l|armv8l|armhf|arm32) echo arm32 ;;
		*) die "unsupported host architecture '$m' (expected aarch64, armv7l, or armv8l; use --arch to override)" ;;
	esac
}

if [[ -z $ARCH ]]; then
	ARCH=$(detect_arch)
else
	case $ARCH in
		arm64|arm32) ;;
		*) die "bad --arch '$ARCH' (use arm64 or arm32)" ;;
	esac
fi

if [[ -n $EXPECT_SHA && ! $EXPECT_SHA =~ ^[0-9a-fA-F]{64}$ ]]; then
	die "bad --sha256 '$EXPECT_SHA' (need 64 hex chars)"
fi

verify_sha256() {
	local file=$1 want=${2,,} got line
	command -v sha256sum >/dev/null 2>&1 || die "sha256sum not found"
	line=$(sha256sum -- "$file") || die "sha256sum failed for $file"
	got=${line%%[[:space:]]*}
	if [[ $got != "$want" ]]; then
		die "SHA-256 mismatch for $file (expected $want, got $got)"
	fi
	echo "SHA-256 OK: $got"
}

resolve_release_asset() {
	local api_url json asset_url sums_url
	command -v curl >/dev/null 2>&1 || die "curl not found (install with: pkg install curl)"
	if [[ -n $TAG ]]; then
		api_url="https://api.github.com/repos/${REPO}/releases/tags/${TAG}"
	else
		api_url="https://api.github.com/repos/${REPO}/releases?per_page=15"
	fi
	json=$(curl -fsSL -H "Accept: application/vnd.github+json" "$api_url") ||
		die "could not query GitHub releases at $api_url"
	# Extract the first matching spdhost-<arch>-static-<sha>.zip URL and sibling SHA256SUMS URL
	asset_url=$(printf '%s\n' "$json" | grep -oE "https://github\.com/[^\"[:space:]]+/spdhost-${ARCH}-static-[0-9a-f]+\.zip" | head -n 1 || true)
	[[ -n $asset_url ]] || die "no spdhost-${ARCH}-static-*.zip asset found for ${REPO}${TAG:+ tag $TAG}"
	sums_url="${asset_url%/*}/SHA256SUMS"
	printf '%s\n%s\n' "$asset_url" "$sums_url"
}

if (( DRY_RUN )); then
	echo "arch=$ARCH"
	echo "dest=$DEST/spdhost-$ARCH"
	if [[ -n $LOCAL_ZIP ]]; then
		echo "source=local:$LOCAL_ZIP"
	else
		echo "repo=$REPO"
		echo "tag=${TAG:-latest}"
	fi
	exit 0
fi

# Install Termux runtime dependencies when running inside Termux.
if (( DO_PKG )) && command -v pkg >/dev/null 2>&1 && [[ -n ${PREFIX:-} && $PREFIX == *com.termux* ]]; then
	echo "Installing Termux packages (termux-api, unzip, curl)..."
	pkg update -y
	pkg install -y termux-api unzip curl
	if command -v termux-setup-storage >/dev/null 2>&1 && [[ ! -d "$HOME/storage/shared" ]]; then
		termux-setup-storage || true
	fi
fi

command -v unzip >/dev/null 2>&1 || die "unzip not found (install with: pkg install unzip)"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

zip_path=""
if [[ -n $LOCAL_ZIP ]]; then
	[[ -f $LOCAL_ZIP ]] || die "zip not found: $LOCAL_ZIP"
	zip_path=$LOCAL_ZIP
	if [[ -n $EXPECT_SHA ]]; then
		verify_sha256 "$zip_path" "$EXPECT_SHA"
	fi
else
	mapfile -t urls < <(resolve_release_asset)
	asset_url=${urls[0]}
	sums_url=${urls[1]}
	zip_name=$(basename "$asset_url")
	zip_path="$tmp/$zip_name"
	echo "Downloading $asset_url ..."
	curl -fL --progress-bar -o "$zip_path" "$asset_url" || die "download failed: $asset_url"
	if [[ -n $EXPECT_SHA ]]; then
		verify_sha256 "$zip_path" "$EXPECT_SHA"
	elif curl -fsSL -o "$tmp/SHA256SUMS" "$sums_url" 2>/dev/null; then
		want=$(awk -v f="$zip_name" '($2 == f || $2 ~ ("/" f "$")) { print $1; exit }' "$tmp/SHA256SUMS" || true)
		if [[ $want =~ ^[0-9a-fA-F]{64}$ ]]; then
			verify_sha256 "$zip_path" "$want"
		fi
	fi
fi

mkdir -p "$DEST"
echo "Unpacking into $DEST/spdhost-$ARCH ..."
unzip -qo "$zip_path" -d "$DEST"

pkg_dir="$DEST/spdhost-$ARCH"
if [[ -x $pkg_dir/spdhost ]]; then
	if "$pkg_dir/spdhost" --self-test >/dev/null 2>&1; then
		echo "spdhost self-test: ok"
	fi
fi

cat <<EOF

Installed to: $pkg_dir

Next steps:
  1. Ensure Termux:API (F-Droid) has battery unrestricted and Display over other apps allowed.
  2. Start the menu:
       cd "$pkg_dir" && bash scripts/menu.sh
EOF
