#!/usr/bin/env bash
# Where the flash and dump folders live.
#
# On a phone the images a user has are on shared storage (/sdcard/spdhost/),
# separated cleanly into dumps/, flash/, unpac/, and unlock/ so /sdcard/Download
# is never cluttered and stray downloads never mix into batch flash. Termux
# cannot see shared storage until termux-setup-storage has been run and allowed,
# so the menu picks the folders from SPDHOST_* overrides first, then STORAGE=
# (package / shared / auto), then the package's own input/ and backup/.
#
# No phone is needed: every case is a directory the test creates, and
# SPDHOST_SHARED_DIR names the only path the probe is allowed to consider --
# pointing it at a path that does not exist is how a case says "this phone has
# no shared storage".
#
# Usage (from no-root/): tests/menu-storage.sh
set -uo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d); [[ -n ${KEEP:-} ]] || trap 'rm -rf "$tmp"' EXIT
pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }
# line_eq NAME OUTPUT LINE EXPECTED -- one line of the probe's output.
line_eq() { local d=$1 o=$2 n=$3 e=$4; check "$d" test "$(sed -n "${n}p" <<<"$o")" = "$e"; }

drive=$root/tests/pty_drive.py
share=$tmp/share
pkg=$tmp/pkg
bin=$tmp/bin
mkdir -p "$share" "$pkg" "$bin" "$tmp/home"
cp "$root/scripts/menu.sh" "$root/scripts/spdhost-usb" "$bin/"
cp -r "$root/scripts/lib" "$bin/lib"

# Probe the resolution the menu does at startup, in a fresh shell, and print
# three lines: INPUT_DIR, DUMP_DIR, storage_describe.
probe() {
	env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" SPDHOST_MENU_LIB=1 \
		SPDHOST_MENU_RUNNER=/bin/true "$@" \
		bash -c 'source "$1/scripts/menu.sh" >/dev/null 2>&1
			load_config; apply_storage_mode
			printf "%s\n%s\n%s\n" "$INPUT_DIR" "$DUMP_DIR" "$(storage_describe)"' _ "$root"
}

# ---------------------------------------------------------------- resolution
echo "== which layout each setting picks =="
out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share")
line_eq "shared storage visible -> flash folder is <share>/spdhost/flash" "$out" 1 "$share/spdhost/flash"
line_eq "shared storage visible -> dump folder starts at <share>/spdhost/dumps" "$out" 2 "$share/spdhost/dumps"
line_eq "the header says which layout is in use" "$out" 3 "shared storage ($share/spdhost)"
check "shared storage creates isolated unpac/ and unlock/ dirs" \
	bash -c '[[ -d "$1/spdhost/unpac" && -d "$1/spdhost/unlock" ]]' _ "$share"
check "shared storage never touches <share>/Download" test ! -e "$share/Download"

# Existing timestamped dump folder under dumps/ is auto-selected as latest DUMP_DIR.
mkdir -p "$share/spdhost/dumps/20261217-100000" "$share/spdhost/dumps/20261218-090000"
out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share")
line_eq "existing timestamped dumps -> latest folder selected" "$out" 2 "$share/spdhost/dumps/20261218-090000"
rm -rf "$share/spdhost/dumps/20261217-100000" "$share/spdhost/dumps/20261218-090000"

out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR=/nonexistent)
line_eq "no shared storage -> package input/" "$out" 1 "$pkg/input"
line_eq "no shared storage -> package backup/" "$out" 2 "$pkg/backup"

out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share" SPDHOST_STORAGE=package)
line_eq "STORAGE=package stays in the package even with shared storage there" "$out" 1 "$pkg/input"
line_eq "STORAGE=package is named in the header" "$out" 3 "package folders (STORAGE=package)"

out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share" SPDHOST_INPUT_DIR="$tmp/mine")
line_eq "SPDHOST_INPUT_DIR overrides shared storage" "$out" 1 "$tmp/mine"
line_eq "with an override the header says so" "$out" 3 "set by SPDHOST_INPUT_DIR / SPDHOST_DUMP_DIR"

# STORAGE=shared is the "call me out" mode: the folders fall back, and the
# reason has to reach the user or they will wonder where the files went.
note=$(cd "$pkg" && probe SPDHOST_SHARED_DIR=/nonexistent SPDHOST_STORAGE=shared 2>&1 >/dev/null)
out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR=/nonexistent SPDHOST_STORAGE=shared 2>/dev/null)
line_eq "STORAGE=shared with none visible falls back to the package" "$out" 1 "$pkg/input"
check "STORAGE=shared says shared storage is not visible" bash -c '[[ $1 == *"cannot see shared storage"* ]]' _ "$note"
check "STORAGE=shared tells the user to run termux-setup-storage" bash -c '[[ $1 == *"termux-setup-storage"* ]]' _ "$note"
check "the header keeps the STORAGE=shared request visible" bash -c '[[ $1 == *"STORAGE=shared"* ]]' _ "$(sed -n 3p <<<"$out")"

# A saved config picks the layout; a nonsense value is ignored, not obeyed.
printf 'STORAGE=package\n' >"$tmp/conf"
out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share")
line_eq "STORAGE=package from the config is honoured" "$out" 1 "$pkg/input"
printf 'STORAGE=/etc\n' >"$tmp/conf"
out=$(cd "$pkg" && probe SPDHOST_SHARED_DIR="$share")
line_eq "an unknown STORAGE value is ignored (not used as a path)" "$out" 1 "$share/spdhost/flash"
printf 'STORAGE=auto\n' >"$tmp/conf"
out=$(cd "$pkg" && probe SPDHOST_STORAGE=package SPDHOST_SHARED_DIR="$share")
line_eq "SPDHOST_STORAGE wins over the saved config" "$out" 1 "$pkg/input"
rm -f "$tmp/conf"

# The folders have to exist by the time the first prompt is drawn, or a dump
# fails at the first write. This runs the real menu, not the sourced library.
rm -rf "$share/spdhost" "$share/Download"
cd "$pkg" || exit 1
env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" SPDHOST_SHARED_DIR="$share" \
	bash "$bin/menu.sh" </dev/null >"$tmp/menu.out" 2>&1
check "starting the menu creates <share>/spdhost/dumps and <share>/spdhost/flash" \
	bash -c '[[ -d "$1/spdhost/dumps" && -d "$1/spdhost/flash" && -d "$1/spdhost/unpac" && -d "$1/spdhost/unlock" ]]' _ "$share"
check "starting the menu creates no <share>/Download folder" test ! -e "$share/Download"
check "the menu header names the folder layout" bash -c '[[ $1 == *"Folders"* && $1 == *"shared storage"* ]]' _ "$(cat "$tmp/menu.out")"
check "the menu header names the isolated flash folder" bash -c '[[ $1 == *"$2/spdhost/flash"* ]]' _ "$(cat "$tmp/menu.out")" "$share"
check "the menu header shows separate dump and flash paths" \
	bash -c '[[ $1 == *"dump:"*"| flash:"* ]]' _ "$(cat "$tmp/menu.out")"

# ------------------------------------------------------------- extra [15]
# The switch has to change the paths in this session and record the choice.
rm -f "$tmp/conf"
run_switch() {
	local reply=$1
	cat >"$tmp/fn.sh" <<R
#!/usr/bin/env bash
source "$root/scripts/menu.sh" >/dev/null 2>&1
load_config
apply_storage_mode
storage_switch_menu
R
	chmod +x "$tmp/fn.sh"
	env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" SPDHOST_SHARED_DIR="$share" \
		SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true \
		python3 "$drive" "$tmp/switch.pty" "Choice: " "$reply" -- \
		"bash $tmp/fn.sh" </dev/null
	cat "$tmp/switch.pty"
}

out=$(run_switch '2\r')
check "[15] switching to the package folders saves STORAGE=package" grep -q '^STORAGE=package$' "$tmp/conf"
check "[15] the switch prints the new flash folder" bash -c '[[ $1 == *"Flash folder: $2/input"* ]]' _ "$out" "$pkg"
check "[15] the switch prints the new dump folder" bash -c '[[ $1 == *"Dump folder:  $2/backup"* ]]' _ "$out" "$pkg"
check "[15] the switch created the package folders" test -d "$pkg/input"

out=$(run_switch '1\r')
check "[15] switching back to shared storage saves STORAGE=shared" grep -q '^STORAGE=shared$' "$tmp/conf"
check "[15] the switch prints the shared flash folder" bash -c '[[ $1 == *"Flash folder: $2/spdhost/flash"* ]]' _ "$out" "$share"
check "[15] the switch prints the shared dumps folder" bash -c '[[ $1 == *"Dump folder:  $2/spdhost/dumps"* ]]' _ "$out" "$share"
check "[15] the switch offers the spdhost folder by name" bash -c '[[ $1 == *"Shared storage: $2/spdhost"* ]]' _ "$out" "$share"

# On a phone with no storage permission, [1] must say what to run, not offer
# a folder that cannot be created.
cat >"$tmp/fn2.sh" <<R
#!/usr/bin/env bash
source "$root/scripts/menu.sh" >/dev/null 2>&1
load_config
apply_storage_mode
storage_switch_menu
R
chmod +x "$tmp/fn2.sh"
env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" SPDHOST_SHARED_DIR=/nonexistent \
	SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true \
	python3 "$drive" "$tmp/switch2.pty" "Choice: " '1\r' -- \
	"bash $tmp/fn2.sh" </dev/null
out=$(cat "$tmp/switch2.pty")
check "[15] with no shared storage it says to run termux-setup-storage" bash -c '[[ $1 == *"termux-setup-storage"* ]]' _ "$out"

# ------------------------------------- one folder means the copy step is a no-op
# When explicit env overrides point INPUT_DIR == DUMP_DIR, promote_dump_action
# must report same folder and leave the file alone.
same_dir=$tmp/same_dir; mkdir -p "$same_dir"
printf 'dump\n' >"$same_dir/boot.img"
cat >"$tmp/promote.sh" <<R
#!/usr/bin/env bash
source "$root/scripts/menu.sh" >/dev/null 2>&1
load_config; apply_storage_mode
promote_dump_action
R
out=$(env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" \
	SPDHOST_INPUT_DIR="$same_dir" SPDHOST_DUMP_DIR="$same_dir" \
	SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true bash "$tmp/promote.sh" 2>&1)
check "[9] in one folder it says the flash and dump folders are the same" \
	bash -c '[[ $1 == *"same folder"* ]]' _ "$out"
check "[9] in one folder it says there is nothing to copy" \
	bash -c '[[ $1 == *"nothing to copy"* ]]' _ "$out"
check "[9] in one folder it leaves the file alone" test -f "$same_dir/boot.img"
check "[9] in one folder it writes no second copy" test "$(ls "$same_dir" | wc -l)" = 1

# ------------------------------------ menu [6] must not rename anything it reads
# Flash images live in <share>/spdhost/flash while parts cache lives in dumps/meta.
# Nothing in the flash folder may be renamed, and per-file sizes are displayed.
rm -rf "$share/spdhost"; mkdir -p "$share/spdhost/flash" "$share/spdhost/dumps/meta"
printf 'image\n' >"$share/spdhost/flash/boot.bin"
printf 'vendor blob\n' >"$share/spdhost/flash/lk.bin"
printf 'notes\n' >"$share/spdhost/flash/notes.txt"
printf '%s\n' '# spdhost-parts shift 10 verified 1' 'boot 4096' 'misc 1024' \
	>"$share/spdhost/dumps/meta/partition_list.txt"
cat >"$tmp/flash.sh" <<R
#!/usr/bin/env bash
source "$root/scripts/menu.sh" >/dev/null 2>&1
load_config; apply_storage_mode
need_loaders() { return 0; }
ready() { return 0; }
confirm_action() { return 0; }
run_session() {
	local a staged=
	for a in "\$@"; do
		case \$a in */spdhost-flash.*) staged=\$a ;; esac
	done
	[[ -n \$staged ]] || { echo "NO-STAGE"; return 0; }
	echo "STAGE=\$staged"
	ls "\$staged"
}
flash_input_menu
R
# shellcheck source=/dev/null
source "$root/tests/lib/build.sh"
build_spdhost_mock "$tmp/spdhost" || exit 1
out=$(env HOME="$tmp/home" SPDHOST_MENU_CONFIG="$tmp/conf" SPDHOST_SHARED_DIR="$share" \
	SPDHOST_BIN="$tmp/spdhost" SPDHOST_MENU_LIB=1 SPDHOST_MENU_RUNNER=/bin/true bash "$tmp/flash.sh" 2>&1 </dev/null)
staged=$(sed -n 's/^STAGE=//p' <<<"$out")
check "[6] boot.bin is offered as boot with byte size" bash -c '[[ $1 == *"  boot"* && $1 == *"6 bytes"* ]]' _ "$out"
check "[6] lk.bin is not treated as a partition image" bash -c '[[ $1 == *"Not flashed: lk.bin"* ]]' _ "$out"
check "[6] the staged folder holds boot.img under the stripped name" \
	bash -c 'grep -qx boot.img <<<"$1"' _ "$out"
check "[6] and does not hold boot.bin" bash -c '! grep -qx boot.bin <<<"$1"' _ "$out"
check "[6] nothing in the flash folder was renamed" test -f "$share/spdhost/flash/boot.bin"
check "[6] and no boot.img appeared beside it" test ! -e "$share/spdhost/flash/boot.img"
check "[6] an unrelated lk.bin is untouched" test -f "$share/spdhost/flash/lk.bin"
check "[6] and was not turned into lk.img" test ! -e "$share/spdhost/flash/lk.img"
check "[6] a staging folder was passed to write-files" test -n "$staged"
check "[6] the staging folder is cleaned up" test ! -e "$staged"

echo
echo "menu-storage: $pass passed, $fail failed"
(( fail == 0 ))
