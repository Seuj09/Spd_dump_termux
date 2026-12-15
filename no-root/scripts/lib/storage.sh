# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

shared_storage_base() {
	local b
	if [[ -n ${SPDHOST_SHARED_DIR:-} ]]; then
		b=$SPDHOST_SHARED_DIR
		[[ -d $b && -w $b ]] && ls "$b" >/dev/null 2>&1 || return 1
		printf '%s\n' "$b"
		return 0
	fi
	for b in "$HOME/storage/shared" /sdcard /storage/emulated/0; do
		[[ -d $b && -w $b ]] && ls "$b" >/dev/null 2>&1 || continue
		printf '%s\n' "$b"
		return 0
	done
	return 1
}

shared_storage_root() {
	local base
	base=$(shared_storage_base) || return 1
	printf '%s/%s\n' "${base%/}" "$SPDHOST_SHARED_NAME"
}

apply_storage_mode() {
	local root
	INPUT_DIR=${INPUT_DIR_FROM_ENV:-$INPUT_DIR_PKG}
	DUMP_DIR=${DUMP_DIR_FROM_ENV:-$DUMP_DIR_PKG}
	STORAGE_USED=""
	[[ $STORAGE_MODE == package ]] && return 0
	root=$(shared_storage_root) || root=""
	if [[ -z $root ]]; then
		if [[ $STORAGE_MODE == shared ]]; then
			echo "note: STORAGE=shared, but Termux cannot see shared storage." >&2
			echo "      Run termux-setup-storage once and allow the permission; using package folders for now." >&2
		fi
		return 0
	fi
	if ! mkdir -p "$root" 2>/dev/null; then
		echo "note: could not create $root; using the package folders." >&2
		return 0
	fi
	[[ -n $INPUT_DIR_FROM_ENV ]] || INPUT_DIR=$root
	[[ -n $DUMP_DIR_FROM_ENV ]] || DUMP_DIR=$root
	STORAGE_USED=$root
	return 0
}

storage_describe() {
	if [[ -n $INPUT_DIR_FROM_ENV || -n $DUMP_DIR_FROM_ENV ]]; then
		printf 'set by SPDHOST_INPUT_DIR / SPDHOST_DUMP_DIR'
		return
	fi
	if [[ -n $STORAGE_USED ]]; then
		printf 'shared storage (%s)' "$STORAGE_USED"
	elif [[ $STORAGE_MODE == package ]]; then
		printf 'package folders (STORAGE=package)'
	elif [[ $STORAGE_MODE == shared ]]; then
		printf 'package folders: shared storage is not visible (STORAGE=shared)'
	else
		printf 'package folders, no shared storage'
	fi
}

storage_switch_menu() {
	local choice root
	echo "Storage layout:"
	echo "  flash: $INPUT_DIR"
	echo "  dump:  $DUMP_DIR"
	echo "  now:   $(storage_describe)"
	echo
	root=$(shared_storage_root) || root=""
	if [[ -n $root ]]; then
		echo "[1] Shared storage: $root  (dumps land here; flashes read here)"
	else
		echo "[1] Shared storage: not visible. Run termux-setup-storage and allow it."
	fi
	echo "[2] Package folders: $INPUT_DIR_PKG and $DUMP_DIR_PKG"
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		1) STORAGE_MODE=shared ;;
		2) STORAGE_MODE=package ;;
		0|'') echo "Unchanged."; return 0 ;;
		*) echo "Not a choice."; return 1 ;;
	esac
	if [[ -n $INPUT_DIR_FROM_ENV || -n $DUMP_DIR_FROM_ENV ]]; then
		echo "note: SPDHOST_INPUT_DIR / SPDHOST_DUMP_DIR is set and still wins."
	fi
	apply_storage_mode
	mkdir -p "$INPUT_DIR" 2>/dev/null || echo "note: could not create $INPUT_DIR" >&2
	mkdir -p "$DUMP_DIR" 2>/dev/null || echo "note: could not create $DUMP_DIR" >&2
	save_config
	echo "Flash folder: $INPUT_DIR"
	echo "Dump folder:  $DUMP_DIR"
	echo "Saved to $CONFIG."
}
