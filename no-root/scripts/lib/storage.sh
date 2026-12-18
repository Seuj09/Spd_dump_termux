# shellcheck shell=bash disable=SC2034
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

# List dump folders under a dumps/ root, newest first.
storage_list_dump_dirs() {
	local base=${1:-${DUMP_ROOT:-}} d bn had_ng=0
	local -a found=()
	[[ -n $base && -d $base ]] || return 0
	shopt -q nullglob && had_ng=1
	shopt -s nullglob
	for d in "$base"/*/; do
		d=${d%/}
		bn=$(basename -- "$d")
		[[ $bn == meta || $bn == .* ]] && continue
		if [[ $bn =~ ^[0-9]{8}-[0-9]{6} ]] || [[ -d $d/meta ]] || compgen -G "$d/*.img" >/dev/null 2>&1; then
			found+=("$d")
		fi
	done
	(( had_ng )) || shopt -u nullglob
	(( ${#found[@]} )) || return 0
	printf '%s\n' "${found[@]}" | sort -r
}

storage_latest_dump_dir() {
	local base=${1:-${DUMP_ROOT:-}} first=""
	IFS= read -r first < <(storage_list_dump_dirs "$base") || first=""
	[[ -n $first ]] || return 1
	printf '%s\n' "$first"
}

storage_new_dump_dir() {
	local base=${1:-${DUMP_ROOT:-}} ts dir n=0
	[[ -n $base ]] || return 1
	mkdir -p "$base" || return 1
	ts=$(date +%Y%m%d-%H%M%S)
	dir=$base/$ts
	while [[ -e $dir ]]; do
		n=$((n + 1))
		dir=$base/${ts}-${n}
	done
	mkdir -p "$dir" || return 1
	printf '%s\n' "$dir"
}

# Allocate a fresh timestamped dump folder under dumps/ for interactive dumps.
storage_prepare_dump_dir() {
	local prev=$DUMP_DIR fresh="" has_imgs=0
	FRESH_DUMP_DIR=""
	PREV_DUMP_DIR=""
	[[ -n ${STORAGE_USED:-} && -z ${DUMP_DIR_FROM_ENV:-} && -n ${DUMP_ROOT:-} ]] || return 0
	if compgen -G "$DUMP_DIR/*.img" >/dev/null 2>&1; then
		has_imgs=1
	fi
	if [[ $DUMP_DIR == "$DUMP_ROOT" ]] || (( has_imgs )); then
		fresh=$(storage_new_dump_dir "$DUMP_ROOT") || return 0
		if [[ -d $prev/meta ]]; then
			mkdir -p "$fresh/meta" 2>/dev/null || true
			[[ -f $prev/meta/partition_list.txt ]] && cp -f "$prev/meta/partition_list.txt" "$fresh/meta/" 2>/dev/null || true
			[[ -f $prev/meta/misc-slotinfo.img ]] && cp -f "$prev/meta/misc-slotinfo.img" "$fresh/meta/" 2>/dev/null || true
		fi
		PREV_DUMP_DIR=$prev
		FRESH_DUMP_DIR=$fresh
		DUMP_DIR=$fresh
	fi
	return 0
}

# Clean up an unused timestamped folder if the user cancelled before dumping.
storage_finish_dump_dir() {
	[[ -n ${FRESH_DUMP_DIR:-} ]] || return 0
	if [[ -d $FRESH_DUMP_DIR ]] &&
	   ! compgen -G "$FRESH_DUMP_DIR/*.img" >/dev/null 2>&1 &&
	   [[ ! -f $FRESH_DUMP_DIR/meta/dump-manifest.txt ]]; then
		rm -rf -- "$FRESH_DUMP_DIR" 2>/dev/null || true
		[[ -n ${PREV_DUMP_DIR:-} ]] && DUMP_DIR=$PREV_DUMP_DIR
	fi
	FRESH_DUMP_DIR=""
	PREV_DUMP_DIR=""
	return 0
}

apply_storage_mode() {
	local root latest=""
	INPUT_DIR=${INPUT_DIR_FROM_ENV:-$INPUT_DIR_PKG}
	DUMP_DIR=${DUMP_DIR_FROM_ENV:-$DUMP_DIR_PKG}
	STORAGE_USED=""
	DUMP_ROOT=""
	UNPAC_DIR=""
	UNLOCK_DIR=""
	[[ $STORAGE_MODE == package ]] && return 0
	root=$(shared_storage_root) || root=""
	if [[ -z $root ]]; then
		if [[ $STORAGE_MODE == shared ]]; then
			echo "note: STORAGE=shared, but Termux cannot see shared storage." >&2
			echo "      Run termux-setup-storage once and allow the permission; using package folders for now." >&2
		fi
		return 0
	fi
	if ! mkdir -p "$root/dumps" "$root/flash" "$root/unpac" "$root/unlock" 2>/dev/null; then
		echo "note: could not create $root; using the package folders." >&2
		return 0
	fi
	STORAGE_USED=$root
	DUMP_ROOT=$root/dumps
	UNPAC_DIR=$root/unpac
	UNLOCK_DIR=$root/unlock
	[[ -n $INPUT_DIR_FROM_ENV ]] || INPUT_DIR=$root/flash
	if [[ -z $DUMP_DIR_FROM_ENV ]]; then
		latest=$(storage_latest_dump_dir "$DUMP_ROOT" 2>/dev/null || true)
		DUMP_DIR=${latest:-$DUMP_ROOT}
	fi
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
	[[ -n ${UNPAC_DIR:-} ]] && echo "  unpac: $UNPAC_DIR"
	[[ -n ${UNLOCK_DIR:-} ]] && echo "  unlock:$UNLOCK_DIR"
	echo "  now:   $(storage_describe)"
	echo
	root=$(shared_storage_root) || root=""
	if [[ -n $root ]]; then
		echo "[1] Shared storage: $root  (isolated dumps/, flash/, unpac/, unlock/)"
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
