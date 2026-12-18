#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
# shellcheck disable=SC2034
# Interactive Unisoc/Spreadtrum flash menu over spdhost (no-root or root direct USB).
set -u

CONFIG="${SPDHOST_MENU_CONFIG:-$HOME/.spdhost-menu.conf}"
DUMP_DIR_FROM_ENV="${SPDHOST_DUMP_DIR:-${DUMP_DIR:-}}"
DUMP_DIR="$DUMP_DIR_FROM_ENV"
INPUT_DIR_FROM_ENV="${SPDHOST_INPUT_DIR:-}"
STORAGE_MODE=${SPDHOST_STORAGE:-auto}
case $STORAGE_MODE in
	auto|shared|package) ;;
	*)
		echo "note: SPDHOST_STORAGE=$STORAGE_MODE is not auto/shared/package; using auto." >&2
		STORAGE_MODE=auto
		;;
esac
STORAGE_MODE_FROM_ENV=${SPDHOST_STORAGE:-}
SPDHOST_SHARED_NAME=spdhost
SPDHOST_CLI_MODE=${SPDHOST_CLI_MODE:-no-root}
STORAGE_USED=""
DUMP_ROOT=""
UNPAC_DIR=""
UNLOCK_DIR=""
FRESH_DUMP_DIR=""
PREV_DUMP_DIR=""
INPUT_DIR_PKG=""
DUMP_DIR_PKG=""
FDL1_ADDR_DEFAULT=0x65000800
FDL2_ADDR_DEFAULT=0x9efffe00
EXEC_ADDR_DEFAULT=0x65015f08
EXEC_ADDR_ALT=0x65015f48
EXEC_ADDR=""
EXEC_STUB=""
INPUT_DIR=""
BOOT_AFTER=reset
KICK_MODE=off
RECONNECT_STAGE=off
RAWDATA_MODE=0

# Stable directory of scripts/menu.sh even when sourced by tests.
MENU_SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# Keep invocation-relative resolution for package input/backup fallback.
script_dir=$(cd "$(dirname "$0")" 2>/dev/null && pwd || printf '%s\n' "$MENU_SCRIPT_DIR")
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
if [[ -n ${SPDHOST_MENU_RUNNER:-} ]]; then
	RUNNER=("$SPDHOST_MENU_RUNNER")
fi
for cand in \
	"$script_dir/spdhost-usb" \
	"$MENU_SCRIPT_DIR/spdhost-usb" \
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
SOC=""
DEVICE=""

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

if [[ ${SPDHOST_MENU_LIB:-} == 1 ]]; then
	return 0 2>/dev/null || exit 0
fi

load_config
setup_wizard
apply_storage_mode
mkdir -p "$INPUT_DIR" || echo "Could not create $INPUT_DIR" >&2
mkdir -p "$DUMP_DIR" || echo "Could not create $DUMP_DIR" >&2
load_parts_state >/dev/null 2>&1 || true

while true; do
	cls
	_ea=$(exec_addr_value || true)
	_sopts=$(session_opts_summary || true)
	echo "${C_CYAN}================================================${C_RESET}"
	echo "${C_BOLD}${C_CYAN}  spdhost v2.2.0 — Unisoc Flash Tool (${SPDHOST_CLI_MODE})${C_RESET}"
	echo "${C_CYAN}================================================${C_RESET}"
	echo "Chip         : ${C_BOLD}${SOC:-unset}${C_RESET}"
	echo "Model        : ${DEVICE:-unset} (${FDL1:+${C_GREEN}loaders set${C_RESET}}${FDL1:-${C_YELLOW}no loaders${C_RESET}})"
	if [[ -n ${ACTIVE_SLOT:-} ]]; then
		echo "Active slot  : ${C_GREEN}slot ${ACTIVE_SLOT^^}${C_RESET}"
	fi
	echo "Hex mode     : ${_ea:-disabled}${EXEC_STUB:+ (custom: $(basename "$EXEC_STUB"))}"
	echo "After action : $BOOT_AFTER"
	if [[ -n $_sopts ]]; then
		echo "Session opts : ${C_YELLOW}${_sopts}${C_RESET}"
	fi
	if [[ $INPUT_DIR == "$DUMP_DIR" ]]; then
		echo "Folders      : $(storage_describe) (dump + flash: $INPUT_DIR)"
	else
		echo "Folders      : $(storage_describe) (dump: $DUMP_DIR | flash: $INPUT_DIR)"
	fi
	echo "${C_CYAN}------------------------------------------------${C_RESET}"
	echo "${C_BOLD}${C_GREEN}Backup & Inspect${C_RESET}"
	echo "  [1]  Dump partitions (name(s), all, all_lite, imei, preset_*)"
	echo "  [4]  List partitions only"
	echo "  [9]  Backup manager (browse dumps, verify SHA256, stage/flash, delete)"
	echo "${C_BOLD}${C_CYAN}Flash & Restore${C_RESET}"
	echo "  [6]  Flash images from $INPUT_DIR"
	echo "  [7]  Restore a backup folder"
	echo "  [8]  Repartition from XML"
	echo "${C_BOLD}${C_MAGENTA}System & Power${C_RESET}"
	echo "  [2]  Reboot into a mode"
	echo "${C_BOLD}${C_RED}Unlock & Danger${C_RESET}"
	echo "  [10] Extra (slot, hex mode, DANGEROUS unlock / verity / FRP / erase)"
	echo "${C_BOLD}${C_YELLOW}Diagnostics & Settings${C_RESET}"
	echo "  [3]  Change loader files (shipped models or custom paths)"
	echo "  [5]  Smoke test (safe checks, no writes)"
	echo "  [11] Diagnostics & Session options (usb-scan, nand_id, kick, stage, rawdata)"
	echo "  [0]  Quit"
	echo "${C_CYAN}================================================${C_RESET}"
	if ! read -r -p "Choice: " choice; then
		echo
		echo "Input closed. Bye."
		exit 0
	fi
	choice=$(trim_ws "$choice")
	case ${choice:-} in
		1)
			storage_prepare_dump_dir
			dump_partition
			storage_finish_dump_dir
			;;
		2) reboot_mode ;;
		3) configure_loaders; pause ;;
		4) list_partitions_menu ;;
		5) smoke_test ;;
		6) flash_input_menu; pause ;;
		7) restore_backup_menu; pause ;;
		8) repartition_menu; pause ;;
		9) backup_manager_menu; pause ;;
		10) extra_menu; pause ;;
		11) diagnostics_menu; pause ;;
		0) exit 0 ;;
		*) echo "Not a choice."; pause ;;
	esac
done
