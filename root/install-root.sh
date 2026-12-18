#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
#
# Termux Native Root CLI installer for prebuilt static spdhost zips.
# Zero chroot, zero Termux:API, zero busybox required — works with Magisk,
# KernelSU, and APatch over direct /dev/bus/usb.
#
# Auto-detects arm64 (aarch64) vs arm32 (armv7l/armv8l), downloads the release
# zip, verifies SHA256SUMS, and unpacks into ~/spdhost-root-<arch>.
#
# Usage:
#   bash install-root.sh [options]
#   curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/root/install-root.sh | bash
#
# Options:
#   --arch arm64|arm32   override uname -m auto-detection
#   --tag TAG            install a specific GitHub release tag (default: latest stable release)
#   --prerelease         install the newest pre-release instead of /releases/latest
#   --repo OWNER/REPO    GitHub repository (default: Seuj09/Spd_dump_termux)
#   --dir DIR            parent directory to unpack into (default: $HOME)
#   --zip FILE           install from a local zip instead of downloading
#   --sha256 HEX         expected SHA-256 of --zip or downloaded zip (verified before unpacking)
#   --allow-unverified   proceed with a loud warning if SHA256SUMS is missing for a remote release
#   --no-pkg             skip pkg install / termux-setup-storage
#   --dry-run            print resolved URL/paths and exit without modifying disk
#   -h, --help           show this help
set -euo pipefail

REPO=${SPDHOST_REPO:-Seuj09/Spd_dump_termux}
ARCH=""
TAG=""
PRERELEASE=0
DEST=${HOME:-/tmp}
LOCAL_ZIP=""
EXPECT_SHA=""
ALLOW_UNVERIFIED=0
DO_PKG=1
DRY_RUN=0

usage() {
	awk 'NR>1 { if (/^#/) { sub(/^# ?/, ""); print } else exit }' "$0"
}

die() {
	echo "install-root: $*" >&2
	exit 1
}

while (( $# > 0 )); do
	case $1 in
		--arch)             [[ $# -ge 2 ]] || die "--arch requires a value"; ARCH=$2; shift 2 ;;
		--tag)              [[ $# -ge 2 ]] || die "--tag requires a value"; TAG=$2; shift 2 ;;
		--prerelease)       PRERELEASE=1; shift ;;
		--repo)             [[ $# -ge 2 ]] || die "--repo requires a value"; REPO=$2; shift 2 ;;
		--dir)              [[ $# -ge 2 ]] || die "--dir requires a value"; DEST=$2; shift 2 ;;
		--zip)              [[ $# -ge 2 ]] || die "--zip requires a value"; LOCAL_ZIP=$2; shift 2 ;;
		--sha256)           [[ $# -ge 2 ]] || die "--sha256 requires a value"; EXPECT_SHA=$2; shift 2 ;;
		--allow-unverified) ALLOW_UNVERIFIED=1; shift ;;
		--no-pkg)           DO_PKG=0; shift ;;
		--dry-run)          DRY_RUN=1; shift ;;
		-h|--help)          usage; exit 0 ;;
		*)                  die "unknown option: $1 (try --help)" ;;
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
	local api_url json matches first asset_url sums_url
	command -v curl >/dev/null 2>&1 || die "curl not found (install with: pkg install curl)"
	if [[ -n $TAG ]]; then
		api_url="https://api.github.com/repos/${REPO}/releases/tags/${TAG}"
	elif (( PRERELEASE )); then
		api_url="https://api.github.com/repos/${REPO}/releases?per_page=15"
	else
		api_url="https://api.github.com/repos/${REPO}/releases/latest"
	fi
	json=$(curl -fsSL -H "Accept: application/vnd.github+json" "$api_url") ||
		die "could not query GitHub releases at $api_url"
	matches=$(printf '%s\n' "$json" | grep -oE "\"browser_download_url\"[[:space:]]*:[[:space:]]*\"https://github\.com/[^\"[:space:]]+/spdhost-${ARCH}-static-[A-Za-z0-9._-]+\.zip\"" || true)
	IFS= read -r first <<<"$matches" || first=""
	asset_url=${first%\"}
	asset_url=${asset_url##*\"}
	[[ -n $asset_url ]] || die "no spdhost-${ARCH}-static-*.zip asset found for ${REPO}${TAG:+ tag $TAG}"
	sums_url="${asset_url%/*}/SHA256SUMS"
	printf '%s\n%s\n' "$asset_url" "$sums_url"
}

pkg_dir="$DEST/spdhost-root-$ARCH"

if (( DRY_RUN )); then
	echo "arch=$ARCH"
	echo "dest=$pkg_dir"
	if [[ -n $LOCAL_ZIP ]]; then
		echo "source=local:$LOCAL_ZIP"
	else
		echo "repo=$REPO"
		if [[ -n $TAG ]]; then
			echo "tag=$TAG"
			echo "channel=tag"
		elif (( PRERELEASE )); then
			echo "tag=prerelease"
			echo "channel=prerelease"
		else
			echo "tag=latest"
			echo "channel=latest"
		fi
	fi
	exit 0
fi

# Install minimal Termux tools (no termux-api, no chroot, no busybox needed).
if (( DO_PKG )) && command -v pkg >/dev/null 2>&1 && [[ -n ${PREFIX:-} && $PREFIX == *com.termux* ]]; then
	echo "Installing minimal Termux packages (unzip, curl)..."
	pkg update -y
	pkg install -y unzip curl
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
	resolved=$(resolve_release_asset) || exit 1
	mapfile -t urls <<<"$resolved"
	(( ${#urls[@]} >= 2 )) && [[ -n ${urls[0]:-} && -n ${urls[1]:-} ]] ||
		die "failed to resolve release asset URL"
	asset_url=${urls[0]}
	sums_url=${urls[1]}
	zip_name=$(basename "$asset_url")
	zip_path="$tmp/$zip_name"
	echo "Downloading $asset_url ..."
	curl -fL --progress-bar -o "$zip_path" "$asset_url" || die "download failed: $asset_url"
	if [[ -n $EXPECT_SHA ]]; then
		verify_sha256 "$zip_path" "$EXPECT_SHA"
	else
		want=""
		if curl -fsSL -o "$tmp/SHA256SUMS" "$sums_url" 2>/dev/null; then
			want=$(awk -v f="$zip_name" '{ fn=$2; sub(/^\*/, "", fn); if (fn == f || fn ~ ("/" f "$")) { print $1; exit } }' "$tmp/SHA256SUMS" || true)
		elif curl -fsSL -o "$tmp/zip.sha256" "${asset_url}.sha256" 2>/dev/null; then
			want=$(awk '{ print $1; exit }' "$tmp/zip.sha256" || true)
		fi
		if [[ $want =~ ^[0-9a-fA-F]{64}$ ]]; then
			verify_sha256 "$zip_path" "$want"
		elif (( ALLOW_UNVERIFIED )); then
			echo "WARNING: SHA256SUMS missing or has no valid entry for $zip_name; continuing because --allow-unverified was passed." >&2
		else
			die "SHA256SUMS missing or has no valid entry for $zip_name (refusing unverified download; pass --sha256 HEX or --allow-unverified to override)"
		fi
	fi
fi

mkdir -p "$DEST" "$tmp/stage"
echo "Unpacking into $pkg_dir ..."
unzip -qo "$zip_path" -d "$tmp/stage"

unpacked="$tmp/stage/spdhost-$ARCH"
[[ -d $unpacked ]] || die "unexpected zip layout: missing spdhost-$ARCH/"
mkdir -p "$pkg_dir"
cp -a "$unpacked/." "$pkg_dir/"

if [[ -x $pkg_dir/spdhost ]]; then
	if "$pkg_dir/spdhost" --self-test >/dev/null 2>&1; then
		echo "spdhost self-test: ok"
	fi
fi

if [[ -x $pkg_dir/root/spdhost-root ]]; then
	chmod +x "$pkg_dir/root/spdhost-root" "$pkg_dir/root/menu-root.sh" 2>/dev/null || true
fi

cat <<EOF

Installed Native Root CLI to: $pkg_dir

Next steps:
  1. Ensure Termux is granted root access in Magisk, KernelSU, or APatch.
  2. Verify root + SELinux USB access (optional):
       "$pkg_dir/root/spdhost-root" --probe
  3. Start the Root Direct USB menu (no Termux:API, no chroot):
       cd "$pkg_dir" && bash root/menu-root.sh
EOF
