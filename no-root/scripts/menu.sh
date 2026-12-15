#!/usr/bin/env bash
# shellcheck disable=SC2034
# Test menu: dump one partition, or reboot into a mode.
# Loaders, addresses and the exec stub come from the chip/brand picked in
# option 3 (ums9230, ums512, sc9863a); no chip chosen = no exec stub.
set -u

CONFIG="${SPDHOST_MENU_CONFIG:-$HOME/.spdhost-menu.conf}"
# Filled in once this file's path is known. SPDHOST_DUMP_DIR wins, then a
# DUMP_DIR already set by the caller (tests), then shared storage, then
# backup/ beside fdl/.
DUMP_DIR_FROM_ENV="${SPDHOST_DUMP_DIR:-${DUMP_DIR:-}}"
DUMP_DIR="$DUMP_DIR_FROM_ENV"
INPUT_DIR_FROM_ENV="${SPDHOST_INPUT_DIR:-}"
# Where the images live, when shared storage is in play: <base>/Download,
# the phone's own download folder -- so a file a browser saved or a file
# manager copied is already where the tool reads, and a dump is already where
# the user looks for it. auto = shared storage if Termux can see it, package
# folders otherwise. SPDHOST_STORAGE= overrides the saved config, the way the
# other SPDHOST_ variables do; the config is only consulted when it is unset.
STORAGE_MODE=${SPDHOST_STORAGE:-auto}
case $STORAGE_MODE in
	auto|shared|package) ;;
	*)
		echo "note: SPDHOST_STORAGE=$STORAGE_MODE is not auto/shared/package; using auto." >&2
		STORAGE_MODE=auto
		;;
esac
STORAGE_MODE_FROM_ENV=${SPDHOST_STORAGE:-}
# The folder under the shared-storage base. Android's own download folder is
# "Download" (no s); the menu reads images from it and writes dumps to it.
SPDHOST_SHARED_NAME=Download
STORAGE_USED=""
# Set once apply_storage_mode has run and the folders were created; the menu
# prints it so the paths on screen are never a guess.
INPUT_DIR_PKG=""
DUMP_DIR_PKG=""
FDL1_ADDR_DEFAULT=0x65000800
FDL2_ADDR_DEFAULT=0x9efffe00
# BootROM exec_addr (spd_dump's no-verify stub path; see TERMUX.md). With it,
# FDL1 is started by fdl/ums9230/custom_exec_no_verify_65015f08.bin instead of
# BSL_CMD_EXEC_DATA, which the Infinix BootROM signature-checks and hangs on.
# SPDHOST_EXEC_ADDR=0 (or off) disables; any 0x... overrides. Also EXEC_ADDR=
# in the menu config. Environment wins over config. With no chip chosen (SOC
# unset) and neither set, there is NO stub (exec_addr_value).
EXEC_ADDR_DEFAULT=0x65015f08
# Release menu "hex mode 2" for ums9230. Both stubs ship (fdl/ums9230/
# custom_exec_no_verify_65015f08.bin and _65015f48.bin, byte-identical to the
# release package's copies); menu [9] switches between them.
EXEC_ADDR_ALT=0x65015f48
EXEC_ADDR=""
# Images named <partition>.img (release menu "Pasang Partisi" / input/).
# Filled in after this file's path is known: beside fdl/ when the package
# is unzipped, otherwise the directory the menu was started from.
INPUT_DIR=""
# Appended after flash, restore, repartition, set-slot, and dump.
# reset and power-off match the release menu. reboot-recovery and
# reboot-fastboot are the same 2048-byte BCB the reboot menu already sends;
# the slot block at misc+0x800 is past that write. The menu never passes --yes.
BOOT_AFTER=reset

# Prefer this package's own scripts/ over PATH, so an unzipped release never
# picks up an older spdhost-usb installed in $PREFIX/bin. PATH is last resort.
# Always run the wrapper by absolute path so spdhost-usb can resolve ../spdhost via $0.
script_dir=$(cd "$(dirname "$0")" && pwd)
# Package root is the directory that contains fdl/ (parent of scripts/).
# A menu copied into $PREFIX/bin has no fdl next to it, so images stay in
# $PWD/input, which is created before the first prompt. These two are kept:
# the storage switch has to be able to come back here.
if [[ -d $script_dir/../fdl ]]; then
	INPUT_DIR_PKG=$(cd "$script_dir/.." && pwd)/input
	DUMP_DIR_PKG=$(cd "$script_dir/.." && pwd)/backup
elif [[ -d $script_dir/fdl ]]; then
	INPUT_DIR_PKG=$script_dir/input
	DUMP_DIR_PKG=$script_dir/backup
else
	INPUT_DIR_PKG=$PWD/input
	DUMP_DIR_PKG=$PWD/backup
fi
INPUT_DIR=${INPUT_DIR_FROM_ENV:-$INPUT_DIR_PKG}
DUMP_DIR=${DUMP_DIR_FROM_ENV:-$DUMP_DIR_PKG}
RUNNER=()
# Test hook: SPDHOST_MENU_RUNNER=/path/to/runner replaces spdhost-usb (tests/menu-dump.sh).
if [[ -n ${SPDHOST_MENU_RUNNER:-} ]]; then
	RUNNER=("$SPDHOST_MENU_RUNNER")
fi
for cand in \
	"$script_dir/spdhost-usb" \
	"$PWD/scripts/spdhost-usb" \
	"$PWD/spdhost-usb"
do
	(( ${#RUNNER[@]} )) && break
	if [[ -x $cand && -f $cand ]]; then
		RUNNER=("$(cd "$(dirname "$cand")" && printf '%s/%s' "$(pwd)" "$(basename "$cand")")")
		break
	fi
done
if (( ${#RUNNER[@]} == 0 )) && command -v spdhost-usb >/dev/null 2>&1; then
	RUNNER=("$(command -v spdhost-usb)")
	echo "note: using spdhost-usb from PATH (${RUNNER[0]}); package copy not found" >&2
fi
if (( ${#RUNNER[@]} == 0 )); then
	echo "spdhost-usb not found next to this tree or on PATH." >&2
	echo "From no-root/: bash scripts/menu.sh   (optional: cp scripts/spdhost-usb \"\$PREFIX/bin/\")" >&2
	exit 1
fi

FDL1=""
FDL1_ADDR=""
FDL2=""
FDL2_ADDR=""
# Empty until option 3 picks a shipped model. ums9230 addresses stay the
# defaults above so an existing Infinix config keeps working.
SOC=""
DEVICE=""


# Directory holding scripts/menu.sh (stable even when sourced by tests).
MENU_SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
if [[ ! -d $MENU_SCRIPT_DIR/lib ]]; then
	echo "menu.sh: missing $MENU_SCRIPT_DIR/lib/ module directory." >&2
	exit 1
fi
for _menu_mod in \
	common.sh storage.sh fdl_index.sh confirm.sh session.sh config.sh \
	parts.sh dump.sh misc.sh flash.sh unlock.sh extra.sh
do
	# shellcheck source=/dev/null
	source "$MENU_SCRIPT_DIR/lib/$_menu_mod" || exit 1
done
unset _menu_mod

# Test hook: SPDHOST_MENU_LIB=1 + `source menu.sh` loads functions only.
if [[ ${SPDHOST_MENU_LIB:-} == 1 ]]; then
	return 0 2>/dev/null || exit 0
fi

load_config
# First run: ask for the phone details and FDLs, with the generic set offered
# as "universal". A saved config, a non-TTY stdin, or SPDHOST_ALLOW_DEFAULT_FDL
# all take the silent paths inside.
setup_wizard
# After load_config, because the saved config is what picks the layout.
apply_storage_mode
mkdir -p "$INPUT_DIR" || echo "Could not create $INPUT_DIR" >&2
mkdir -p "$DUMP_DIR" || echo "Could not create $DUMP_DIR" >&2

while true; do
	cls
	echo "spdhost test menu"
	echo "wrapper: ${RUNNER[0]}"
	echo "FDL1: ${FDL1:-unset} ${FDL1_ADDR:-}"
	echo "FDL2: ${FDL2:-unset} ${FDL2_ADDR:-}"
	echo "Folders: $(storage_describe)"
	echo "Dumps go to: $DUMP_DIR"
	echo "Flash input: $INPUT_DIR"
	if [[ $INPUT_DIR == "$DUMP_DIR" ]]; then
		echo "  (one folder: menu [1] writes here, menu [6] reads here)"
	fi
	echo "Device: ${DEVICE:-unset} ${SOC:+($SOC)}"
	echo "After flash/restore: $BOOT_AFTER"
	echo
	echo "[1] Dump partitions (one name, several names, all, all_lite, or imei)"
	echo "[2] Reboot into a mode"
	echo "[3] Change loader files (shipped models, or your own paths)"
	echo "[4] List partitions only"
	echo "[5] Smoke test (safe checks, no writes)"
	echo "[6] Flash images from $INPUT_DIR"
	echo "[7] Restore a backup folder"
	echo "[8] Repartition from XML"
	echo "[9] Copy dumped images into the flash folder ($INPUT_DIR)"
	echo "[10] Extra (slot, hex mode, DANGEROUS unlock / verity / FRP)"
	echo "[0] Quit"
	echo "After a number: y continues, n goes back."
	# EOF (Ctrl-D, or stdin that ran out) has to end the loop: read leaves
	# choice empty, the `*` arm only prints "Not a choice." and pause() reads
	# EOF again, so the old code spun here forever without ever accepting input.
	if ! read -r -p "Choice: " choice; then
		echo
		echo "Input closed. Bye."
		exit 0
	fi
	case ${choice:-} in
		1) continue_choice "dump a partition" || { pause; continue; }
			dump_partition ;;
		2) continue_choice "reboot into a mode" || { pause; continue; }
			reboot_mode ;;
		3) continue_choice "change loader files" || { pause; continue; }
			configure_loaders; pause ;;
		4) continue_choice "list partitions" || { pause; continue; }
			list_partitions_menu ;;
		5) continue_choice "smoke test" || { pause; continue; }
			smoke_test ;;
		6) continue_choice "flash images" || { pause; continue; }
			flash_input_menu; pause ;;
		7) continue_choice "restore a backup" || { pause; continue; }
			restore_backup_menu; pause ;;
		8) continue_choice "repartition" || { pause; continue; }
			repartition_menu; pause ;;
		9) continue_choice "copy dumps into the flash folder" || { pause; continue; }
			promote_dump_action; pause ;;
		10) continue_choice "extra menu" || { pause; continue; }
			extra_menu; pause ;;
		0) continue_choice "quit" && exit 0
			pause ;;
		*) echo "Not a choice."; pause ;;
	esac
done
