# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Run one session reading every queued (name, bytes, out) with --keep-going,
# then verify each file is exactly the expected size. Good files get a
# SHA256SUMS line; short ones become OUT.partial. Returns nonzero on any failure.
# B1-5: dead code — live dumps go through `parts … dump`. Kept only so an old
# external caller that still fills DQ_* does not break; no menu path calls it.
DQ_NAMES=()
DQ_SIZES=()
DQ_OUTS=()
run_dump_queue() {
	local i n=${#DQ_NAMES[@]} rc sz out args=() failed=()
	for (( i = 0; i < n; i++ )); do
		out=${DQ_OUTS[i]}
		rm -f "$out.partial" "$out.prev"
		[[ -e $out ]] && mv -f "$out" "$out.prev"
		args+=(read-part "${DQ_NAMES[i]}" 0 "${DQ_SIZES[i]}" "$out")
	done
	run_session --keep-going fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" "${args[@]}" "$BOOT_AFTER"
	rc=$?
	echo
	echo "Verifying $n file(s) (size == expected, then sha256 -> $DUMP_DIR/meta/SHA256SUMS)"
	for (( i = 0; i < n; i++ )); do
		out=${DQ_OUTS[i]}
		sz=$(stat -c %s "$out" 2>/dev/null || echo -1)
		if (( sz == DQ_SIZES[i] )); then
			record_sha256 "$out" && rm -f "$out.prev" && continue
		fi
		failed+=("${DQ_NAMES[i]}")
		if (( sz >= 0 )); then
			mv -f "$out" "$out.partial"
			echo "FAIL ${DQ_NAMES[i]}: got $sz of ${DQ_SIZES[i]} bytes -> $out.partial"
		else
			echo "FAIL ${DQ_NAMES[i]}: no file (expected ${DQ_SIZES[i]} bytes)"
		fi
		[[ -e $out.prev ]] && mv -f "$out.prev" "$out" && echo "     previous $out kept"
	done
	if (( ${#failed[@]} )); then
		echo "FAILED (${#failed[@]} of $n): ${failed[*]}"
		(( rc != 0 )) || rc=1
		return "$rc"
	fi
	if (( rc != 0 )); then
		echo "all $n file(s) complete, but spdhost exited $rc"
		return "$rc"
	fi
	echo "all $n file(s) complete"
	return 0
}

# Same dumper as a live refresh: one spdhost session reads the table, the
# 32-byte slot record, and the partitions. The cached byte table is only a hint.
dump_matched_parts() {
	local mode=$1
	dump_live_session "$mode"
}

# Check what one `parts RAW dump TARGET DUMP_DIR` session produced, using
# DUMP_DIR/dump-manifest.txt from spdhost ("start NAME BYTES FILE", then
# "ok NAME" / "fail NAME"). Every started entry must have an ok line AND a file
# of exactly BYTES; good ones go to SHA256SUMS, others are listed as failed
# (spdhost leaves a short read as NAME.img.partial and keeps an older NAME.img).
verify_dump_manifest() {
	local rc=$1 man tag name bytes file sz n=0
	man=$(dump_manifest_path read)
	local -a failed=()
	local -A okset=()
	if [[ ! -f $man ]]; then
		echo "FAILED: spdhost wrote no $man (session exit $rc)"
		(( rc != 0 )) || rc=1
		return "$rc"
	fi
	local -A unver=()
	while read -r tag name _; do
		[[ $tag == ok ]] && okset[$name]=1
		[[ $tag == unverified ]] && unver[$name]=1
	done < "$man"
	echo
	echo "Verifying (size == expected, then sha256 -> $DUMP_DIR/meta/SHA256SUMS)"
	while read -r tag name bytes file; do
		case $tag in
			missing) failed+=("$name(not in live table)"); continue ;;
			start) ;;
			*) continue ;;
		esac
		((n++))
		file="$DUMP_DIR/$file"
		sz=$(stat -c %s "$file" 2>/dev/null || echo -1)
		if [[ -n ${unver[$name]:-} ]]; then
			# G1/N4: read at a size from a guessed table unit. File is
			# NAME.img.unverified (does not replace a verified NAME.img).
			# Drop any stale SHA256SUMS line for NAME.img.
			failed+=("$name(size unverified)")
			local uv=${file}.unverified
			[[ -f $uv ]] && file=$uv
			sz=$(stat -c %s "$file" 2>/dev/null || echo -1)
			echo "UNVERIFIED $name: $sz bytes at a guessed table unit; the device would not size it."
			echo "     kept as ${file##*/}; NOT recorded in SHA256SUMS; may be truncated."
			local sums key=${name}.img tmp
			sums=$(dump_meta_file SHA256SUMS read)
			if [[ -f $sums ]]; then
				tmp=$(mktemp "$sums.XXXXXX") || true
				if [[ -n $tmp ]] && awk -v k="$key" '{ n=$0; sub(/^[0-9a-f]+  /,"",n); if (n != k) print }' "$sums" > "$tmp"; then
					mv "$tmp" "$sums"
				else
					rm -f "$tmp"
				fi
			fi
			continue
		fi
		if [[ -n ${okset[$name]:-} ]] && (( sz == bytes )); then
			record_sha256 "$file" || failed+=("$name")
			continue
		fi
		failed+=("$name")
		if [[ -f $file.partial ]]; then
			echo "FAIL $name: got $(stat -c %s "$file.partial") of $bytes bytes -> $file.partial"
		elif [[ -z ${okset[$name]:-} ]]; then
			echo "FAIL $name: read did not complete (expected $bytes bytes)"
		else
			echo "FAIL $name: $file is $sz bytes, expected $bytes"
		fi
		[[ -e $file && -z ${okset[$name]:-} ]] && echo "     $file is an OLDER copy, not from this session"
	done < "$man"
	if (( ${#failed[@]} )); then
		echo "FAILED (${#failed[@]} of $n): ${failed[*]}"
		(( rc != 0 )) || rc=1
		return "$rc"
	fi
	if (( rc != 0 )); then
		echo "all $n file(s) complete, but spdhost exited $rc"
		return "$rc"
	fi
	echo "all $n file(s) complete"
	return 0
}

# Refresh + dump in ONE spdhost-usb session: exec_addr + fdl + fdl + parts +
# dump TARGET. spdhost takes names/sizes from the table it just read (units ->
# bytes and slot exactly like spd_dump), so FDL2 never drops between the two.
# TARGET: all, all_lite, splloader, or a partition name (NAME or NAME without
# the slot suffix: spdhost adds the live active slot).
dump_live_session() {
	local target=$1 raw rc need
	raw=$(parts_cache_path)
	mkdir -p "$DUMP_DIR"
	dump_meta_dir >/dev/null
	if spdhost_has_cap ops-dump; then
		ops_dump_session "$target"
		return
	fi
	# B1-2/C4: free-space preflight from the cached byte table when present.
	# Planned BEFORE the slotinfo below is removed: all_lite and slotless
	# names depend on the active slot, which load_parts_state reads from it.
	need=
	if load_parts_state 2>/dev/null; then
		need=$(planned_dump_bytes "$target")
	fi
	rm -f "$(dump_manifest_path write)" "$DUMP_DIR/dump-manifest.txt" "$(slot_misc_path)" "$DUMP_DIR/misc-slotinfo.img"
	echo "One session: refresh the partition table, then dump '$target' (keeps going on errors)."
	if [[ -n $need ]]; then
		require_free_space "$DUMP_DIR" "$need" 64 "dump $target" || return 1
	fi
	ready || return 1
	run_session --keep-going fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$raw" dump "$target" "$DUMP_DIR" "$BOOT_AFTER"
	rc=$?
	if [[ -s $raw ]]; then
		load_parts_state && echo "table refreshed: $raw (slot ${ACTIVE_SLOT:-unknown})"
	fi
	verify_dump_manifest "$rc"
}

# P0-7: the core's `ops dump` reads the table into meta/, plans the bytes from
# that LIVE table (active slot included, so all_lite counts what dumpcmd.c
# really reads), refuses before the first read when DUMP_DIR is short of space,
# dumps, and writes the size-checked meta/SHA256SUMS lines itself. The menu
# only builds the argv (the APK builds the same one). An older spdhost without
# cap=ops-dump keeps the bash path above (cached-table preflight +
# verify_dump_manifest).
ops_dump_session() {
	local rc man p
	local -a pre=()
	for p in "$@"; do
		pre+=(--preset "$p")
	done
	ready || return 1
	run_session --keep-going fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		ops dump "$DUMP_DIR" "${pre[@]}" "$BOOT_AFTER"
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

# Name to hand spdhost `dump`: fuzzy-match against the cached table when there
# is one (boot.img -> boot_a); drop a slot suffix the user did not type so the
# live active slot is used. Without a cache, pass the normalized name.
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

# Release menu "imei": miscdata, prodnv, both fixnv, both runtimenv.
# nv1 names are read from the nv2 partition at offset 512 inside spdhost.
dump_imei_session() {
	dump_many_session miscdata prodnv l_fixnv1 l_fixnv2 l_runtimenv1 l_runtimenv2
}

# One session, one `dump NAME DIR` per name. The release backup line accepts
# several names; all / all_lite / imei stay single-word and do not come here.
dump_many_session() {
	local raw rc name
	local -a args=()
	(($#)) || { echo "No partition names."; return 1; }
	raw=$(parts_cache_path)
	mkdir -p "$DUMP_DIR"
	echo "One session: refresh the table, then dump $*."
	if spdhost_has_cap ops-dump; then
		ops_dump_session "$@"
		return
	fi
	# C4 (audit6): the multi-name line (and imei) gets the same free-space
	# preflight as a single dump: the sum of each name's row.
	if load_parts_state 2>/dev/null; then
		local need=0
		for name in "$@"; do
			need=$((need + $(planned_dump_bytes "$name")))
		done
		require_free_space "$DUMP_DIR" "$need" 64 "dump $*" || return 1
	fi
	ready || return 1
	rm -f "$(dump_manifest_path write)" "$DUMP_DIR/dump-manifest.txt"
	for name in "$@"; do
		args+=(dump "$name" "$DUMP_DIR")
	done
	run_session --keep-going fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$raw" "${args[@]}" "$BOOT_AFTER"
	rc=$?
	[[ -s $raw ]] && load_parts_state && echo "table refreshed: $raw (slot ${ACTIVE_SLOT:-unknown})"
	verify_dump_manifest "$rc"
}

# One typed line: "boot", "boot vbmeta", "all", "all_lite", or "imei".
dispatch_dump_query() {
	local query=$1 parts_file=$2 w t
	local -a words=() targets=()
	read -ra words <<<"$query"
	if ((${#words[@]} == 0)); then
		echo "Cancelled."
		return 1
	fi
	if ((${#words[@]} == 1)); then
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
	local parts_file raw reply query matched name size refresh=0 target rc
	need_loaders || return
	cls
	echo "Dump partition(s)"
	echo "Lists the live device table (like rooted menu LIST PARTISI),"
	echo "then matches what you type (boot.img -> boot_<active slot>) and uses that size."
	raw=$(parts_cache_path)
	parts_file=$(parts_bytes_path)
	if [[ -s $raw ]]; then
		echo "Cached list: $raw"
		read -r -p "Refresh from device? [y/N]: " reply
		[[ ${reply,,} == y || ${reply,,} == yes ]] && refresh=1
	else
		echo "No cached partition list: the table is read in the same session as the dump."
		refresh=1
	fi
	if (( refresh )); then
		# Ask first, then ONE session reads the table and dumps (no FDL2 drop).
		if [[ -s $raw ]] && load_parts_state; then
			cls
			echo "(cached list below; sizes and slot are re-read from the device)"
			show_parts_list "$parts_file"
		else
			echo "Type a name (boot, boot.img, boot_a, splloader), several names, or all / all_lite / imei."
		fi
		read -r -p "Partition name (or all / all_lite / imei / preset_modem / preset_resign): " query
		if [[ -z ${query:-} ]]; then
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
	if [[ -z ${query:-} ]]; then
		echo "Cancelled."
		pause
		return
	fi
	# One real partition name still shows the cached size. all / all_lite / imei
	# / preset_modem / preset_resign and several names go straight to dispatch.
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
		echo "The dump re-reads the device. A name without _a/_b follows the live slot."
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
	# The session above read the table, so spdhost also left it as the
	# repartition XML in the dump folder -- the file option 8 edits a copy of.
	echo "The same table was written as repartition XML under $DUMP_DIR/meta/"
	echo "(partition_<unixtime>.xml). Copy and edit that for option 8."
	pause
}
