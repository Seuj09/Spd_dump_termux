# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Single-session live table refresh, space preflight, dump, and meta/SHA256SUMS recording.
ops_dump_session() {
	local rc man p
	local -a pre=()
	require_spdhost_cap ops-dump "ops dump" || return 1
	mkdir -p "$DUMP_DIR"
	dump_meta_dir >/dev/null || return 1
	for p in "$@"; do
		pre+=(--preset "$p")
	done
	ready || return 1
	run_session --keep-going fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		ops dump "$DUMP_DIR" "${pre[@]}" "$(read_only_ending)"
	rc=$?
	if [[ -s $(parts_cache_path) ]]; then
		load_parts_state && echo "table refreshed: $(parts_cache_path) (slot ${ACTIVE_SLOT:-unknown})"
	fi
	man=$(dump_manifest_path read)
	if [[ ! -f $man ]]; then
		echo "FAILED: spdhost wrote no $man (session exit $rc)"
		(( rc != 0 )) || rc=1
	elif grep -q '^refused space' "$man"; then
		echo "REFUSED: not enough free space in $DUMP_DIR (spdhost checked the live table; nothing was read)."
		(( rc != 0 )) || rc=1
	elif (( rc == 0 )); then
		echo "dump complete; sha256 lines in $(dump_meta_file SHA256SUMS read)"
	fi
	return "$rc"
}

dump_live_session() {
	ops_dump_session "$1"
}

dump_imei_session() {
	dump_many_session miscdata prodnv l_fixnv1 l_fixnv2 l_runtimenv1 l_runtimenv2
}

dump_many_session() {
	(( $# )) || { echo "No partition names."; return 1; }
	echo "One session: refresh the table, then dump $*."
	ops_dump_session "$@"
}

# Normalize a partition query; strip implicit slot suffix so live active slot wins.
live_dump_target() {
	local query=$1 parts_file=$2 q m name
	q=$(normalize_part_query "$query")
	case $q in all|all_lite|splloader) printf '%s\n' "$q"; return 0 ;; esac
	if [[ -s $parts_file ]] && m=$(resolve_part_query "$query" "$parts_file" 2>/dev/null); then
		read -r name _ <<<"$m"
		if [[ $name == *_[ab] && $q != *_[ab] ]]; then
			name=${name%_[ab]}
		fi
		printf '%s\n' "$name"
		return 0
	fi
	if [[ -z $q || $q == */* || $q == *' '* ]]; then
		echo "Name must be one word, like boot, boot.img, or boot_a." >&2
		return 1
	fi
	printf '%s\n' "$q"
}

dispatch_dump_query() {
	local query=$1 parts_file=$2 w t
	local -a words=() targets=()
	read -ra words <<<"$query"
	if (( ${#words[@]} == 0 )); then
		echo "Cancelled."
		return 1
	fi
	if (( ${#words[@]} == 1 )); then
		case ${words[0],,} in
			imei) dump_imei_session; return ;;
			all|all_lite|preset_modem|preset_resign)
				echo "Reading the live table, then dumping ${words[0],,}."
				dump_live_session "${words[0],,}"
				return
				;;
		esac
		t=$(live_dump_target "${words[0]}" "$parts_file") || return 1
		echo "Will dump '$t' using the live table."
		dump_live_session "$t"
		return
	fi
	for w in "${words[@]}"; do
		case ${w,,} in
			all|all_lite|imei|preset_modem|preset_resign)
				echo "all, all_lite, imei, preset_modem, and preset_resign must be typed alone." >&2
				return 1
				;;
		esac
		t=$(live_dump_target "$w" "$parts_file") || return 1
		targets+=("$t")
	done
	echo "Will dump: ${targets[*]}"
	dump_many_session "${targets[@]}"
}

dump_partition() {
	local parts_file raw query matched name size refresh=0 rc
	need_loaders || return
	cls
	echo "Dump partition(s)"
	raw=$(parts_cache_path)
	parts_file=$(parts_bytes_path)
	if [[ -s $raw ]]; then
		echo "Cached list: $raw"
		ask_yn "Refresh from device? [y/N]: " && refresh=1
	else
		echo "No cached partition list: the table is read in the same session as the dump."
		refresh=1
	fi
	if (( refresh )); then
		if [[ -s $raw ]] && load_parts_state; then
			cls
			echo "(cached list below; sizes and slot are re-read from the device)"
			show_parts_list "$parts_file"
		else
			echo "Type a name (boot, boot_a, splloader), several names, or all / all_lite / imei / preset_modem / preset_resign."
		fi
		read -r -p "Partition name (or all / all_lite / imei / preset_modem / preset_resign): " query
		query=$(trim_ws "${query:-}")
		if [[ -z $query ]]; then
			echo "Cancelled."
			pause
			return
		fi
		dispatch_dump_query "$query" "$parts_file"
		rc=$?
		pause
		return "$rc"
	fi
	if ! load_parts_state || [[ ! -s $parts_file ]]; then
		echo "No partition list."
		pause
		return 1
	fi
	cls
	show_parts_list "$parts_file"
	read -r -p "Partition name (or all / all_lite / imei / preset_modem / preset_resign): " query
	query=$(trim_ws "${query:-}")
	if [[ -z $query ]]; then
		echo "Cancelled."
		pause
		return
	fi
	case ${query,,} in
		all|all_lite|imei|preset_modem|preset_resign) ;;
		*' '*) ;;
		*)
			matched=$(resolve_part_query "$query" "$parts_file") || {
				pause
				return 1
			}
			read -r name size <<<"$matched"
			echo
			echo "Cached match '$query' -> $name  size=$(fmt_size "$size") ($size bytes)"
			echo "The dump re-reads the live table; unsuffixed names follow the active slot."
			;;
	esac
	dispatch_dump_query "$query" "$parts_file"
	rc=$?
	pause
	return "$rc"
}

list_partitions_menu() {
	need_loaders || return
	cls
	echo "List partitions (live parts table)"
	fetch_parts_table || { pause; return; }
	cls
	show_parts_list "$(parts_bytes_path)"
	echo
	echo "Repartition XML written under $DUMP_DIR/meta/ (partition_<unixtime>.xml)."
	pause
}
