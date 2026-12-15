# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# --------------------------------------------------------------- shared storage
# On a phone the images a user actually has -- a browser download, something a
# file manager copied, a zip another app extracted -- are on shared storage
# (/sdcard), and Termux cannot see any of it until `termux-setup-storage` has
# been run once and the permission allowed. So the flash and dump folders are
# picked like this:
#
#   SPDHOST_INPUT_DIR / SPDHOST_DUMP_DIR   wins outright (tests, power users)
#   STORAGE=package                        the folders beside fdl/ in the package
#   STORAGE=auto (default)                 <shared>/Download when shared
#                                          storage is visible and writable, the
#                                          package folders when it is not
#   STORAGE=shared                         shared storage, and say so when it
#                                          is missing instead of silently
#                                          using the package
#
# One folder, both directions: dumps are written to Download and flashes read
# from it, so the file menu [1] just wrote is the file menu [6] will flash.
#
# Nothing here is required: a phone with no storage permission keeps working
# out of the package, which is the only layout that needs no Android grant.

# The base directory Termux can actually read/write, or nothing. A plain -d is
# not enough: /sdcard is a mount point that exists whether or not the app has
# been granted storage, and a listing is what fails when it has not.
shared_storage_base() {
	local b
	# An explicit SPDHOST_SHARED_DIR is the whole answer, working or not:
	# a caller that names one path does not want the search falling through
	# to /sdcard behind its back. It is also how a test says "pretend this
	# phone has no shared storage" (point it at a path that is not there).
	if [[ -n ${SPDHOST_SHARED_DIR:-} ]]; then
		b=$SPDHOST_SHARED_DIR
		[[ -d $b && -w $b ]] && ls "$b" >/dev/null 2>&1 || return 1
		printf '%s\n' "$b"
		return 0
	fi
	for b in "$HOME/storage/shared" /sdcard /storage/emulated/0; do
		[[ -d $b ]] || continue
		ls "$b" >/dev/null 2>&1 || continue
		[[ -w $b ]] || continue
		printf '%s\n' "$b"
		return 0
	done
	return 1
}

# <base>/Download, the one folder this tool reads images from and writes dumps
# to. A file manager can find it, and a browser download already lands in it.
shared_storage_root() {
	local base
	base=$(shared_storage_base) || return 1
	printf '%s/%s\n' "${base%/}" "$SPDHOST_SHARED_NAME"
}

# Recompute INPUT_DIR/DUMP_DIR from STORAGE_MODE and create the folder.
# Called at startup, and again when the storage switch changes the mode.
# Both point at the same folder unless the caller overrode one of them.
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
			echo "      Run termux-setup-storage once and allow the permission;" >&2
			echo "      using the package folders for now." >&2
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

# One line for the header: which layout is in use and where it is.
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

# [15] Switch between the two layouts. Writes the choice to the menu config
# and re-applies it now, so the paths change without a restart.
storage_switch_menu() {
	local choice root
	echo "Where the flash and dump folders live."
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
	case ${choice:-} in
		1)
			STORAGE_MODE=shared
			;;
		2)
			STORAGE_MODE=package
			;;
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
