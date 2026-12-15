# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Parity helper matching spdhost `images list` / write-parts skip rules.
part_image_candidate() {
	local base=$1 name
	[[ $base == .* || -z $base ]] && return 1
	case $base in
		*.xml|*.exe|*.txt|*.partial|*.tmp|*.unverified|SHA256SUMS) return 1 ;;
		pgpt*|sprdpart*|fdl*|lk*|0x*|custom_exec*) return 1 ;;
	esac
	name=${base%.*}
	[[ $base == "$name" ]] && name=$base
	case $name in
		*_bak|misc-slotinfo|misc-before-*|persist-before-*|frp-before-*|vbmeta-before-*|*-slot[ab]) return 1 ;;
	esac
	return 0
}

# Stage *.img and *.bin from INPUT_DIR as NAME.img in a private temp dir (never renames user files).
flash_input_menu() {
	local -a names=() skipped=() stage_src=() stage_dst=()
	local -A core_ok=()
	local f base stage="" i tdir bin cf had_ng=0 need rc
	need_loaders || return
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	mkdir -p "$INPUT_DIR"
	while IFS=$'\t' read -r _ cf _; do
		[[ -n $cf ]] && core_ok[$cf]=1
	done < <("$bin" images list "$INPUT_DIR" 2>/dev/null)
	shopt -q nullglob && had_ng=1
	shopt -s nullglob
	for f in "$INPUT_DIR"/*.img; do
		base=$(basename "$f")
		if [[ -n ${core_ok[$base]:-} ]]; then
			names+=("${base%.img}")
			stage_src+=("$f")
			stage_dst+=("$base")
		else
			skipped+=("$base")
		fi
	done
	for f in "$INPUT_DIR"/*.bin; do
		base=$(basename "$f")
		if [[ -e ${f%.bin}.img ]]; then
			echo "Not using $base: ${base%.bin}.img is also there."
			continue
		fi
		if [[ -n ${core_ok[$base]:-} ]]; then
			names+=("${base%.bin}")
			stage_src+=("$f")
			stage_dst+=("${base%.bin}.img")
		else
			skipped+=("$base")
		fi
	done
	(( had_ng )) || shopt -u nullglob
	if (( ${#names[@]} == 0 )); then
		echo "No partition images in $INPUT_DIR."
		if [[ -n $INPUT_DIR && -n $DUMP_DIR ]] &&
		   [[ $(cd "$INPUT_DIR" 2>/dev/null && pwd -P) == "$(cd "$DUMP_DIR" 2>/dev/null && pwd -P)" ]]; then
			echo "Dumps and flashes share this folder; copy *.img/*.bin files here (e.g. boot.img)."
		else
			echo "Copy *.img/*.bin files here, or use menu [9] to copy dumps from $DUMP_DIR."
		fi
		return 1
	fi
	echo "Flash these images from $INPUT_DIR, then $BOOT_AFTER:"
	for f in "${names[@]}"; do
		echo "  $f"
	done
	(( ${#skipped[@]} )) && echo "Not flashed: ${skipped[*]}"
	tdir=$(spd_tmpdir) || {
		echo "no writable temp directory (set TMPDIR)" >&2
		return 1
	}
	stage=$(mktemp -d "$tdir/spdhost-flash.XXXXXX") || {
		echo "Could not create a staging folder in $tdir." >&2
		return 1
	}
	for (( i = 0; i < ${#stage_src[@]}; i++ )); do
		if ! ln -s "${stage_src[i]}" "$stage/${stage_dst[i]}" 2>/dev/null; then
			need=$(stat -L -c %s "${stage_src[i]}" 2>/dev/null || echo 0)
			if ! require_free_space "$tdir" "$need" 64 "flash staging copy of ${stage_dst[i]}"; then
				rm -rf "$stage"
				return 1
			fi
			cp "${stage_src[i]}" "$stage/${stage_dst[i]}" || {
				echo "Could not stage ${stage_dst[i]}" >&2
				rm -rf "$stage"
				return 1
			}
		fi
	done
	echo "Files are flashed under their exact names (.bin files are staged without renaming)."
	echo "Empty or oversized images abort before writing; unknown names and broken NV images are skipped."
	echo "misc.img (if present) is backed up and verified. Ending: $BOOT_AFTER."
	if ! confirm_action "type yes to flash these partitions: "; then
		rm -rf "$stage"
		return 1
	fi
	echo "spdhost asks once more on the terminal before writing."
	if ! require_parts_verified "flash" || ! ready; then
		rm -rf "$stage"
		return 1
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" write-files "$stage" "$BOOT_AFTER"
	rc=$?
	rm -rf "$stage"
	return "$rc"
}

promote_dump_action() {
	local -a names=() copied=() same=() clash=()
	local n f base src dst ssz dsz tsz tmp bin need=0
	echo "Copy dumped images from $DUMP_DIR into $INPUT_DIR (existing files are never overwritten)."
	if [[ -n $INPUT_DIR && -n $DUMP_DIR ]] &&
	   [[ $(cd "$INPUT_DIR" 2>/dev/null && pwd -P) == "$(cd "$DUMP_DIR" 2>/dev/null && pwd -P)" ]]; then
		echo "The flash folder and the dump folder are the same folder ($INPUT_DIR)."
		echo "Menu [6] flashes images here directly; there is nothing to copy."
		return 0
	fi
	if [[ ! -d $DUMP_DIR ]]; then
		echo "No dump folder yet: $DUMP_DIR"
		return 1
	fi
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	mkdir -p "$INPUT_DIR" || { echo "Could not create $INPUT_DIR" >&2; return 1; }
	while IFS=$'\t' read -r _ base _; do
		[[ $base == *.img ]] && names+=("$base")
	done < <("$bin" images list "$DUMP_DIR" 2>/dev/null)
	if (( ${#names[@]} == 0 )); then
		echo "No *.img partition images in $DUMP_DIR. Dump one first (menu [1])."
		return 1
	fi
	for base in "${names[@]}"; do
		src=$DUMP_DIR/$base
		dst=$INPUT_DIR/$base
		if [[ -e $dst ]]; then
			ssz=$(stat -c %s "$src" 2>/dev/null || echo 0)
			dsz=$(stat -c %s "$dst" 2>/dev/null || echo 0)
			if [[ $ssz == "$dsz" ]]; then same+=("$base"); else clash+=("$base"); fi
			continue
		fi
		copied+=("$base")
	done
	echo
	if (( ${#copied[@]} )); then
		echo "Will copy:"
		printf '  %s\n' "${copied[@]}"
	else
		echo "Nothing new to copy."
	fi
	(( ${#same[@]} )) && echo "Already there, same size (left alone): ${same[*]}"
	(( ${#clash[@]} )) && echo "Skipped, a different file of that name is already there: ${clash[*]}"
	if (( ${#copied[@]} == 0 )); then
		echo "menu [6] already has every one of these images."
		return 0
	fi
	for base in "${copied[@]}"; do
		need=$((need + $(stat -L -c %s "$DUMP_DIR/$base" 2>/dev/null || echo 0)))
	done
	require_free_space "$INPUT_DIR" "$need" 64 "copy into the flash folder" || return 1
	confirm_action "type yes to copy these into the flash folder: " || return 1
	n=0
	for base in "${copied[@]}"; do
		src=$DUMP_DIR/$base
		dst=$INPUT_DIR/$base
		tmp=$INPUT_DIR/.${base}.tmp.$$
		rm -f "$tmp"
		if ! cp "$src" "$tmp" 2>/dev/null; then
			echo "could not copy $base into $INPUT_DIR" >&2
			rm -f "$tmp"
			continue
		fi
		ssz=$(stat -c %s "$src" 2>/dev/null || echo 0)
		tsz=$(stat -c %s "$tmp" 2>/dev/null || echo 0)
		if [[ $ssz != "$tsz" ]]; then
			echo "short copy of $base ($tsz of $ssz bytes); not installed" >&2
			rm -f "$tmp"
			continue
		fi
		if ln "$tmp" "$dst" 2>/dev/null; then
			echo "ok   $base $(fmt_size "$ssz")"
			n=$((n + 1))
		elif [[ -e $dst ]]; then
			echo "$base appeared in $INPUT_DIR while copying; left alone" >&2
		elif cp "$tmp" "$dst" 2>/dev/null; then
			echo "ok   $base $(fmt_size "$ssz")"
			n=$((n + 1))
		else
			echo "could not install $base into $INPUT_DIR" >&2
		fi
		rm -f "$tmp"
	done
	echo "$n image(s) in $INPUT_DIR. Choose menu [6] to flash them."
	return 0
}

restore_image_names() {
	local dir=$1 bin
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	"$bin" images list "$dir" 2>/dev/null | cut -f1
}

restore_backup_menu() {
	local -a names=()
	local cmd slot
	need_loaders || return
	if [[ ! -d $DUMP_DIR ]]; then
		echo "No backup directory $DUMP_DIR."
		return 1
	fi
	require_spdhost_cap images-list "images list" || return 1
	mapfile -t names < <(restore_image_names "$DUMP_DIR")
	if (( ${#names[@]} == 0 )); then
		echo "No partition images in $DUMP_DIR. Dump first (menu [1])."
		return 1
	fi
	echo "Restore these images from $DUMP_DIR, then $BOOT_AFTER:"
	printf '  %s\n' "${names[@]}"
	if [[ $INPUT_DIR == "$DUMP_DIR" ]]; then
		echo "note: flash and dump share this folder, so images placed for [6] are included."
	fi
	echo "Active-slot images are restored (inactive _a/_b skipped); empty/oversized images abort."
	echo "super.img without metadata.img erases metadata. Ending: $BOOT_AFTER."
	confirm_action "type yes to restore this backup: " || return 1
	read -r -p "Restore to slot [Enter] as backup's misc says / [a] / [b]: " slot
	slot=$(trim_ws "${slot:-}")
	case $slot in
		a|A) cmd=write-parts-a ;;
		b|B) cmd=write-parts-b ;;
		*) cmd=write-parts ;;
	esac
	echo "Using $cmd (${slot:+forced slot ${slot,,}; }the other slot's images are skipped)."
	echo "spdhost asks once more on the terminal before writing."
	require_parts_verified "folder restore" || return 1
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" "$cmd" "$DUMP_DIR" "$BOOT_AFTER"
}

repartition_xml_preview() {
	local xml=$1 sz n flat tags dups
	[[ -f $xml ]] || { echo "No such file."; return 1; }
	sz=$(stat -c %s "$xml" 2>/dev/null || echo 0)
	if (( sz <= 0 || sz > 1048576 )); then
		echo "XML is empty or over 1 MiB ($sz bytes)."
		return 1
	fi
	if [[ $(tr -cd '\0' < "$xml" | wc -c) -ne 0 ]]; then
		echo "XML contains a zero byte."
		return 1
	fi
	grep -q '<Partitions>' "$xml" && grep -q '</Partitions>' "$xml" || {
		echo "XML needs one <Partitions>...</Partitions> list."
		return 1
	}
	flat=$(tr '\n\r\t' '   ' < "$xml")
	tags=$(printf '%s' "$flat" | grep -oE '<Partition[^>]*>' || true)
	n=$(printf '%s' "$tags" | grep -cE 'id="[^"]*"[^>]*size="|size="[^"]*"[^>]*id="' || true)
	if (( n < 1 )); then
		echo "No <Partition id=\"...\" size=\"...\"> entries."
		return 1
	fi
	dups=$(printf '%s' "$tags" | grep -oE 'id="[^"]*"' | sort | uniq -d | tr '\n' ' ')
	if [[ -n $dups ]]; then
		echo "XML names a partition twice: $dups-- refused."
		return 1
	fi
	echo "Repartition replaces the on-device partition map ($n entries). A wrong XML can brick the phone."
	printf '%s\n' "$tags" | grep -E 'id="[^"]*"[^>]*size="|size="[^"]*"[^>]*id="' || true
}

repartition_menu() {
	local xml out ending bkdir rc
	need_loaders || return
	echo "Repartition replaces the partition map from XML (sizes in MiB; last row 0xffffffff)."
	echo "Existing tables live under $DUMP_DIR/meta/partition_<unixtime>.xml."
	read -r -p "Partition XML path, or 'new' to dump the current table first: " xml
	xml=$(trim_ws "${xml:-}")
	if [[ -z $xml ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ $xml == new ]]; then
		out=$(dump_meta_dir)/partitions-$(date +%Y%m%d-%H%M%S).xml
		ending=$(read_only_ending)
		echo "Reading the table off the phone into $out (ending: $ending)."
		ready || return 1
		run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
			partition-list "$out" "$ending" || return 1
		echo
		echo "Wrote $out. Edit a copy of it, then run this option again with that path."
		echo "The table was only read; the partition map is unchanged (ending: $ending)."
		return 0
	fi
	repartition_xml_preview "$xml" || return 1
	bkdir=${SPDHOST_PART_XML_DIR-$(dump_meta_dir)}
	if [[ -z $bkdir ]] || ! mkdir -p "$bkdir" 2>/dev/null || [[ ! -w $bkdir ]]; then
		echo "No writable folder for the pre-repartition backup of the current table ('$bkdir'). Refused."
		return 1
	fi
	echo "After a repartition, flash a super.img that matches the NEW layout (menu [6]) before booting."
	confirm_action "type yes to repartition from this XML: " || return 1
	echo "spdhost saves the current table to $bkdir/partition_<time>.xml, prints the diff, and asks again."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		repartition "$xml" "$BOOT_AFTER"
	rc=$?
	if (( rc == 0 )); then
		echo
		echo "Reminder: flash a super.img built for this new layout (menu [6]) before booting Android."
		echo "The pre-repartition table is in $bkdir."
	fi
	return "$rc"
}
