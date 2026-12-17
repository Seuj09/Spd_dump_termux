#!/usr/bin/env bash
# .github/scripts/release-notes.sh -- generate concise Markdown release notes.
#
# Usage:
#   release-notes.sh --tag TAG --sha SHA --branch BRANCH --repo OWNER/REPO \
#     --dist-dir DIR [--app-version VER] [--apk FILE] [--prerelease] [--prev-tag TAG]
set -euo pipefail

usage() {
	echo "usage: release-notes.sh --tag TAG --sha SHA --branch BRANCH --repo OWNER/REPO --dist-dir DIR [--app-version VER] [--apk FILE] [--prerelease] [--prev-tag TAG]" >&2
	exit 2
}

need_val() {
	if [ "$2" -lt 2 ]; then
		echo "release-notes: $1 requires a value" >&2
		exit 2
	fi
}

tag=''
sha=''
branch=''
repo=''
dist_dir=''
app_version=''
apk=''
prerelease=0
prev_tag=''

while [ $# -gt 0 ]; do
	case $1 in
	--tag)         need_val "$1" "$#"; tag=$2; shift 2 ;;
	--sha)         need_val "$1" "$#"; sha=$2; shift 2 ;;
	--branch)      need_val "$1" "$#"; branch=$2; shift 2 ;;
	--repo)        need_val "$1" "$#"; repo=$2; shift 2 ;;
	--dist-dir)    need_val "$1" "$#"; dist_dir=$2; shift 2 ;;
	--app-version) need_val "$1" "$#"; app_version=${2#v}; shift 2 ;;
	--apk)         need_val "$1" "$#"; apk=$2; shift 2 ;;
	--prerelease)  prerelease=1; shift ;;
	--prev-tag)    need_val "$1" "$#"; prev_tag=$2; shift 2 ;;
	-h|--help)     usage ;;
	*)             echo "release-notes: unknown argument: $1" >&2; usage ;;
	esac
done

[ -n "$tag" ]      || { echo "release-notes: --tag is required" >&2; exit 2; }
[ -n "$sha" ]      || { echo "release-notes: --sha is required" >&2; exit 2; }
[ -n "$branch" ]   || { echo "release-notes: --branch is required" >&2; exit 2; }
[ -n "$repo" ]     || { echo "release-notes: --repo is required" >&2; exit 2; }
[ -n "$dist_dir" ] || { echo "release-notes: --dist-dir is required" >&2; exit 2; }

short=${sha:0:7}
built=$(date -u '+%Y-%m-%d %H:%M:%S UTC')
runner="${RUNNER_OS:-$(uname -s)} ${RUNNER_ARCH:-$(uname -m)}"

apk_base=''
apk_kind=''
if [ -n "$apk" ]; then
	apk_base=$(basename "$apk")
	case $apk_base in
	*-release.apk) apk_kind='signed release Android APK' ;;
	*-debug.apk)   apk_kind='debug Android APK' ;;
	*)             apk_kind='Android APK' ;;
	esac
fi

# Collect changelog without piping to head (avoids SIGPIPE under pipefail).
changelog=''
if [ -n "$prev_tag" ] && git rev-parse --verify "${prev_tag}^{commit}" >/dev/null 2>&1; then
	changelog=$(git log "${prev_tag}..HEAD" --oneline --no-decorate | awk '
		NR <= 50 { print "- " $0 }
		END { if (NR > 50) printf "- ... (%d more commits)\n", NR - 50 }
	')
fi
if [ -z "$changelog" ]; then
	changelog=$(git log -1 --oneline --no-decorate 2>/dev/null | awk 'NR == 1 { print "- " $0 }' || true)
fi

if [ "$prerelease" = 1 ]; then
	if [ -n "$app_version" ]; then
		printf 'Pre-release **CLI `%s`** / **Android App `v%s`** from `%s` @ `%s`.\n\n' "$tag" "$app_version" "$branch" "$sha"
	else
		printf 'Pre-release **CLI `%s`** from `%s` @ `%s`.\n\n' "$tag" "$branch" "$sha"
	fi
else
	if [ -n "$app_version" ]; then
		printf 'Release **CLI `%s`** / **Android App `v%s`** from `%s` @ `%s`.\n\n' "$tag" "$app_version" "$branch" "$sha"
	else
		printf 'Release **CLI `%s`** from `%s` @ `%s`.\n\n' "$tag" "$branch" "$sha"
	fi
fi

cat <<EOF
Static musl builds of \`spdhost\` and vendored \`spd_dump\` (with the interactive menu, FDL loaders, and misc BCB images) for \`arm32\` (ARMv7-A + NEON, \`arm-linux-musleabihf\`) and \`arm64\` (\`aarch64\`), plus the loader pack${apk_base:+ and Android APK}.

### Build

| Field | Value |
| --- | --- |
| **CLI Version** | \`$tag\` |
EOF

if [ -n "$app_version" ]; then
	printf '| **Android App** | `v%s` |\n' "$app_version"
fi

cat <<EOF
| **Branch** | \`$branch\` |
| **Commit** | \`$sha\` |
| **Built** | \`$built\` |
| **Runner** | \`$runner\` |

### Changes

${changelog:-- No commit history available}

### Assets

- \`spdhost-arm32-static-${short}.zip\` — 32-bit ARM (\`armv7l\`/\`armv8l\`, static musl)
- \`spdhost-arm64-static-${short}.zip\` — 64-bit ARM (\`aarch64\`, static musl)
- \`spdhost-arm32-arm64-static-${short}.zip\` — combined arm32 + arm64 archive
- \`fdl-pack-${short}.zip\` (+ \`.sha256\`) — \`fdl/\` loaders with \`fdl/index\` for Android APK loader import
EOF

if [ -n "$apk_base" ]; then
	printf -- '- `%s` (+ `.sha256`) — %s%s\n' "$apk_base" "$apk_kind" "${app_version:+ (v$app_version)}"
fi

cat <<EOF
- \`SHA256SUMS\` — unified SHA-256 checksums for all release assets
EOF

if [ -f "$dist_dir/SHA256SUMS" ]; then
	printf '\n### SHA-256\n\n```\n'
	cat "$dist_dir/SHA256SUMS"
	printf '```\n'
fi

if [ -n "$apk_base" ]; then
	apk_hint=$apk_base
elif [ -n "$app_version" ]; then
	apk_hint="spdhost-app-${app_version}-*.apk"
else
	apk_hint='spdhost-app-*.apk'
fi

if [ "$apk_kind" = 'signed release Android APK' ]; then
	cat <<EOF

### Verify Official APK Signature

Official release APKs from \`Seuj09\` are signed with SHA-256 certificate fingerprint:

\`\`\`text
60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE
\`\`\`

Verify locally with \`apksigner verify --print-certs ${apk_hint}\`, or open **Settings -> Build Info** inside the app.
EOF
fi

if [ "$prerelease" = 1 ]; then
	termux_install_cmd="curl -fsSL https://raw.githubusercontent.com/${repo}/${tag}/no-root/scripts/install-termux.sh | bash -s -- --tag ${tag}"
else
	termux_install_cmd="curl -fsSL https://raw.githubusercontent.com/${repo}/${tag}/no-root/scripts/install-termux.sh | bash"
fi

cat <<EOF

### Android App Install

1. Download \`${apk_hint}\` from **Assets** above (optional: also download \`fdl-pack-${short}.zip\` for offline import; verify checksums against \`SHA256SUMS\`).
2. Install the APK on your Android host phone (Android 7.0+ / API 24+, USB OTG required; allow *Install unknown apps* if prompted).
3. Open **spdhost** and download the verified FDL pack right inside the app (**Online FDL Update**), import \`fdl-pack-${short}.zip\` offline, or use **Custom Loaders** for unlisted chips.
4. Connect the powered-off target phone via USB OTG while holding its download-mode key combo and tap **Allow** on the USB prompt.

### Termux Quick Install

Auto-detects \`arm64\` vs \`arm32\`, installs Termux dependencies, downloads this release zip, and verifies \`SHA256SUMS\`:

\`\`\`sh
${termux_install_cmd}
\`\`\`

To launch again later:

\`\`\`sh
cd "\$HOME/spdhost-arm64"   # or spdhost-arm32
bash scripts/menu.sh
\`\`\`

### Requirements & Connect Notes

- **Termux + Termux:API (F-Droid only):** Install both [Termux](https://f-droid.org/packages/com.termux/) and [Termux:API](https://f-droid.org/packages/com.termux.api/) from **F-Droid**. The Play Store Termux build will not work, and both apps must be signed with the same F-Droid key (\`pkg install termux-api\` alone is not enough without the Termux:API app). Set Termux:API battery usage to *Unrestricted* and allow *Display over other apps*.
- **Connect order & BROM keys:** Pick the menu option while the target phone is **powered off and unplugged**, wait for **Plug the target in NOW**, then hold your model's download-mode key combo and connect the OTG cable. Download-mode keys are model-specific (for example, **Power + Volume Down** on many Infinix/Unisoc devices; other models use **Volume Down**, **Volume Up**, **both volume keys**, or a dedicated boot key). Tap **Allow** on the USB permission prompt on every plug-in.
- **Storage & backups:** Allow \`termux-setup-storage\` to read/write \`/sdcard/Download\` (dump metadata and \`SHA256SUMS\` live under \`/sdcard/Download/meta/\`). Always dump before flashing.
EOF
