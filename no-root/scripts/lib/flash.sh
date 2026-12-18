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
	local -a names=() skipped=() stage_src=() stage_dst=() raw_cmd=()
	local -A core_ok=()
	local f base stage="" i tdir bin cf had_ng=0 need sz rc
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
			echo "Copy *.img/*.bin files here, or use menu [9] (Backup manager) to stage dumps from $DUMP_DIR."
		fi
		return 1
	fi
	echo "Flash these images from $INPUT_DIR, then $BOOT_AFTER:"
	for (( i = 0; i < ${#names[@]}; i++ )); do
		sz=$(stat -L -c %s "${stage_src[i]}" 2>/dev/null || echo 0)
		printf '  %-24s %8s (%s bytes)\n' "${names[i]}" "$(fmt_size "$sz")" "$sz"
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
	if [[ ${RAWDATA_MODE:-0} == 1 || ${RAWDATA_MODE:-0} == 2 ]]; then
		raw_cmd=(rawdata "$RAWDATA_MODE")
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" "${raw_cmd[@]}" write-files "$stage" "$BOOT_AFTER"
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

# Summarize a dump folder: prints "<count>\t<total_bytes>\t<sums_tag>".
dump_folder_stats() {
	local dir=$1 f sz total=0 count=0 sums="no sums" had_ng=0
	shopt -q nullglob && had_ng=1
	shopt -s nullglob
	for f in "$dir"/*.img; do
		[[ -f $f ]] || continue
		count=$((count + 1))
		sz=$(stat -L -c %s "$f" 2>/dev/null || echo 0)
		total=$((total + sz))
	done
	(( had_ng )) || shopt -u nullglob
	if [[ -f $dir/meta/SHA256SUMS || -f $dir/SHA256SUMS ]]; then
		sums="SHA256SUMS"
	fi
	printf '%d\t%d\t%s\n' "$count" "$total" "$sums"
}

# Verify SHA256SUMS inside a dump folder.
verify_dump_sha256() {
	local dir=$1 rel=""
	if [[ -f $dir/meta/SHA256SUMS ]]; then
		rel="meta/SHA256SUMS"
	elif [[ -f $dir/SHA256SUMS ]]; then
		rel="SHA256SUMS"
	else
		echo "No SHA256SUMS file in $dir."
		return 1
	fi
	echo "Verifying $dir/$rel ..."
	if ( cd "$dir" && sha256sum -c "$rel" ); then
		echo "SHA-256 verification: OK."
		return 0
	else
		echo "SHA-256 verification: FAILED!" >&2
		return 1
	fi
}

# Stage or directly flash a single image from a chosen dump folder.
backup_flash_single_image() {
	local dir=$1 mode=$2
	local -a parts=() files=() raw_cmd=()
	local bin pn fn i pick sz src dst tmp tdir stage need rc
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	while IFS=$'\t' read -r pn fn _; do
		[[ -n $pn && -n $fn && -f $dir/$fn ]] || continue
		parts+=("$pn")
		files+=("$fn")
	done < <("$bin" images list "$dir" 2>/dev/null)
	if (( ${#files[@]} == 0 )); then
		echo "No flashable partition images in $dir."
		return 1
	fi
	echo "Images in $dir:"
	for (( i = 0; i < ${#files[@]}; i++ )); do
		sz=$(stat -L -c %s "$dir/${files[i]}" 2>/dev/null || echo 0)
		printf '  [%d] %-24s %8s (%s bytes)\n' "$((i + 1))" "${files[i]}" "$(fmt_size "$sz")" "$sz"
	done
	echo "  [0] Back"
	read -r -p "Pick image: " pick
	pick=$(trim_ws "${pick:-}")
	if [[ -z $pick || $pick == 0 ]]; then
		echo "Cancelled."
		return 0
	fi
	if [[ ! $pick =~ ^[0-9]+$ ]] || (( 10#$pick < 1 || 10#$pick > ${#files[@]} )); then
		echo "Not a choice."
		return 1
	fi
	i=$((10#$pick - 1))
	src="$dir/${files[i]}"
	sz=$(stat -L -c %s "$src" 2>/dev/null || echo 0)
	if [[ $mode == stage ]]; then
		mkdir -p "$INPUT_DIR" || { echo "Could not create $INPUT_DIR" >&2; return 1; }
		dst="$INPUT_DIR/${files[i]}"
		if [[ -e $dst ]]; then
			echo "Refusing: $dst already exists in flash folder (never overwritten)." >&2
			return 1
		fi
		require_free_space "$INPUT_DIR" "$sz" 64 "stage ${files[i]} to flash folder" || return 1
		confirm_action "type yes to copy ${files[i]} ($(fmt_size "$sz")) to $INPUT_DIR: " || return 1
		tmp="$INPUT_DIR/.${files[i]}.tmp.$$"
		rm -f "$tmp"
		if cp "$src" "$tmp" && mv -n "$tmp" "$dst"; then
			echo "Staged $dst ($(fmt_size "$sz")). Choose menu [6] to flash."
			return 0
		fi
		rm -f "$tmp"
		echo "Failed to stage ${files[i]}." >&2
		return 1
	fi

	# Direct single-image flash from dump folder.
	need_loaders || return 1
	echo "Direct flash from dump: ${parts[i]} <- $src ($(fmt_size "$sz"), $sz bytes), ending: $BOOT_AFTER."
	confirm_action "type yes to flash ${parts[i]}: " || return 1
	tdir=$(spd_tmpdir) || { echo "no writable temp directory (set TMPDIR)" >&2; return 1; }
	stage=$(mktemp -d "$tdir/spdhost-flash.XXXXXX") || { echo "Could not create staging folder." >&2; return 1; }
	if ! ln -s "$src" "$stage/${parts[i]}.img" 2>/dev/null; then
		need=$sz
		if ! require_free_space "$tdir" "$need" 64 "flash staging copy of ${files[i]}"; then
			rm -rf "$stage"
			return 1
		fi
		cp "$src" "$stage/${parts[i]}.img" || { rm -rf "$stage"; return 1; }
	fi
	local DUMP_DIR=$dir
	if [[ ! -s $dir/meta/partition_list.txt ]]; then
		DUMP_DIR=${PREV_DUMP_DIR:-$DUMP_DIR}
	fi
	echo "spdhost asks once more on the terminal before writing."
	if ! require_parts_verified "flash" || ! ready; then
		rm -rf "$stage"
		return 1
	fi
	if [[ ${RAWDATA_MODE:-0} == 1 || ${RAWDATA_MODE:-0} == 2 ]]; then
		raw_cmd=(rawdata "$RAWDATA_MODE")
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" "${raw_cmd[@]}" write-files "$stage" "$BOOT_AFTER"
	rc=$?
	rm -rf "$stage"
	return "$rc"
}

# Interactive Backup Manager (menu [9]): browse timestamped dumps, verify SHA256SUMS,
# stage or flash a single image, switch active dump folder, or delete old dumps safely.
backup_manager_menu() {
	local -a folders=()
	local d stats cnt bytes sums label active_tag i pick sel act f sz latest
	local cur_real="" d_real="" seen=0

	if [[ -n ${DUMP_ROOT:-} && -d $DUMP_ROOT ]]; then
		mapfile -t folders < <(storage_list_dump_dirs "$DUMP_ROOT")
	fi
	if [[ -d $DUMP_DIR ]]; then
		cur_real=$(cd "$DUMP_DIR" 2>/dev/null && pwd -P || printf '%s' "$DUMP_DIR")
		for d in "${folders[@]}"; do
			d_real=$(cd "$d" 2>/dev/null && pwd -P || printf '%s' "$d")
			[[ $d_real == "$cur_real" ]] && { seen=1; break; }
		done
		if (( ! seen )) && { compgen -G "$DUMP_DIR/*.img" >/dev/null 2>&1 || [[ -f $DUMP_DIR/meta/SHA256SUMS ]]; }; then
			folders+=("$DUMP_DIR")
		fi
	fi

	if (( ${#folders[@]} == 0 )); then
		echo "No dump folders found yet (${DUMP_ROOT:-$DUMP_DIR})."
		echo "Use menu [1] to dump partitions first."
		return 0
	fi

	echo "${C_BOLD:-}Backup Manager${C_RESET:-} (${DUMP_ROOT:-$DUMP_DIR})"
	for (( i = 0; i < ${#folders[@]}; i++ )); do
		d=${folders[i]}
		stats=$(dump_folder_stats "$d")
		IFS=$'\t' read -r cnt bytes sums <<<"$stats"
		label=$(basename -- "$d")
		active_tag=""
		[[ $d == "$DUMP_DIR" ]] && active_tag=" [active]"
		printf '  [%d] %-22s %3d img  %8s  (%s)%s\n' \
			"$((i + 1))" "$label" "$cnt" "$(fmt_size "$bytes")" "$sums" "$active_tag"
	done
	echo "  [0] Back"
	read -r -p "Pick dump folder [1]: " pick
	pick=$(trim_ws "${pick:-}")
	[[ $pick == 0 ]] && return 0
	pick=${pick:-1}
	if [[ ! $pick =~ ^[0-9]+$ ]] || (( 10#$pick < 1 || 10#$pick > ${#folders[@]} )); then
		echo "Not a choice."
		return 1
	fi
	sel=${folders[10#$pick - 1]}

	while true; do
		stats=$(dump_folder_stats "$sel")
		IFS=$'\t' read -r cnt bytes sums <<<"$stats"
		echo
		echo "${C_BOLD:-}Dump:${C_RESET:-} $sel  ($cnt img, $(fmt_size "$bytes"), $sums)"
		echo "  [1] List images & byte sizes"
		echo "  [2] Verify SHA256SUMS"
		echo "  [3] Stage one image to flash folder ($INPUT_DIR)"
		echo "  [4] Copy all images to flash folder ($INPUT_DIR)"
		echo "  [5] Flash a single image directly from this dump"
		echo "  [6] Set as active dump folder"
		echo "  [7] Delete this dump folder"
		echo "  [0] Back"
		read -r -p "Action: " act
		act=$(trim_ws "${act:-}")
		case $act in
			0|'') return 0 ;;
			1)
				local had_ng=0
				shopt -q nullglob && had_ng=1
				shopt -s nullglob
				for f in "$sel"/*.img; do
					[[ -f $f ]] || continue
					sz=$(stat -L -c %s "$f" 2>/dev/null || echo 0)
					printf '  %-28s %8s (%s bytes)\n' "$(basename -- "$f")" "$(fmt_size "$sz")" "$sz"
				done
				(( had_ng )) || shopt -u nullglob
				;;
			2) verify_dump_sha256 "$sel" || true ;;
			3) backup_flash_single_image "$sel" stage || true ;;
			4) ( DUMP_DIR=$sel; promote_dump_action ) || true ;;
			5) backup_flash_single_image "$sel" flash || true ;;
			6)
				DUMP_DIR=$sel
				load_parts_state >/dev/null 2>&1 || true
				echo "Active dump folder is now: $DUMP_DIR (slot: ${ACTIVE_SLOT:-unknown})"
				;;
			7)
				if [[ -z $sel || $sel == "/" || $sel == "$HOME" || $sel == "${DUMP_ROOT:-}" ]]; then
					echo "Refusing to delete protected path: $sel" >&2
					continue
				fi
				echo "About to permanently delete $sel ($cnt images, $(fmt_size "$bytes"))."
				if confirm_action "type yes to delete this dump folder: "; then
					rm -rf -- "$sel" || { echo "Failed to delete $sel." >&2; continue; }
					echo "Deleted $sel."
					if [[ $DUMP_DIR == "$sel" ]]; then
						latest=$(storage_latest_dump_dir "${DUMP_ROOT:-}" 2>/dev/null || true)
						DUMP_DIR=${latest:-${DUMP_ROOT:-$DUMP_DIR_PKG}}
						load_parts_state >/dev/null 2>&1 || ACTIVE_SLOT=""
					fi
					return 0
				fi
				;;
			*) echo "Not a choice." ;;
		esac
	done
}

restore_image_names() {
	local dir=$1 bin
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	"$bin" images list "$dir" 2>/dev/null | cut -f1
}

restore_backup_menu() {
	local -a names=() files=() dump_dirs=() raw_cmd=()
	local cmd slot bin pn fn i sz target_dir=$DUMP_DIR pick stats cnt bytes sums sums_rel=""
	need_loaders || return

	if [[ -z ${DUMP_DIR_FROM_ENV:-} && -n ${DUMP_ROOT:-} && -d $DUMP_ROOT ]]; then
		mapfile -t dump_dirs < <(storage_list_dump_dirs "$DUMP_ROOT")
	fi
	if (( ${#dump_dirs[@]} > 1 )) || { (( ${#dump_dirs[@]} == 1 )) && [[ $target_dir == "${DUMP_ROOT:-}" ]]; }; then
		echo "Select dump folder to restore (newest first):"
		for (( i = 0; i < ${#dump_dirs[@]}; i++ )); do
			stats=$(dump_folder_stats "${dump_dirs[i]}")
			IFS=$'\t' read -r cnt bytes sums <<<"$stats"
			printf '  [%d] %-22s %3d img  %8s  (%s)\n' \
				"$((i + 1))" "$(basename -- "${dump_dirs[i]}")" "$cnt" "$(fmt_size "$bytes")" "$sums"
		done
		echo "  [0] Back"
		read -r -p "Dump folder [1]: " pick
		pick=$(trim_ws "${pick:-}")
		[[ $pick == 0 ]] && { echo "Cancelled."; return 1; }
		pick=${pick:-1}
		if [[ ! $pick =~ ^[0-9]+$ ]] || (( 10#$pick < 1 || 10#$pick > ${#dump_dirs[@]} )); then
			echo "Invalid selection. Cancelled." >&2
			return 1
		fi
		target_dir=${dump_dirs[10#$pick - 1]}
	fi

	if [[ ! -d $target_dir ]]; then
		echo "No backup directory $target_dir."
		return 1
	fi
	require_spdhost_cap images-list "images list" || return 1
	bin=$(resolve_spdhost_bin) || return 1
	while IFS=$'\t' read -r pn fn _; do
		[[ -n $pn && -n $fn ]] || continue
		names+=("$pn")
		files+=("$fn")
	done < <("$bin" images list "$target_dir" 2>/dev/null)
	if (( ${#names[@]} == 0 )); then
		echo "No partition images in $target_dir. Dump first (menu [1])."
		return 1
	fi
	echo "Restore these images from $target_dir, then $BOOT_AFTER:"
	for (( i = 0; i < ${#names[@]}; i++ )); do
		sz=$(stat -L -c %s "$target_dir/${files[i]}" 2>/dev/null || echo 0)
		printf '  %-24s %8s (%s bytes)\n' "${names[i]}" "$(fmt_size "$sz")" "$sz"
	done
	if [[ $INPUT_DIR == "$target_dir" ]]; then
		echo "note: flash and dump share this folder, so images placed for [6] are included."
	fi
	if [[ -f $target_dir/meta/SHA256SUMS ]]; then
		sums_rel="meta/SHA256SUMS"
	elif [[ -f $target_dir/SHA256SUMS ]]; then
		sums_rel="SHA256SUMS"
	fi
	if [[ -n $sums_rel ]]; then
		if ask_yn "Verify $sums_rel before restoring? [y/N]: "; then
			if ! ( cd "$target_dir" && sha256sum -c "$sums_rel" ); then
				echo "SHA-256 mismatch in $target_dir/$sums_rel; refusing to restore." >&2
				return 1
			fi
			echo "SHA-256 OK."
		fi
	fi
	echo "Active-slot images are restored (inactive _a/_b skipped); empty/oversized images abort."
	echo "super.img without metadata.img erases metadata. Ending: $BOOT_AFTER."
	confirm_action "type yes to restore this backup: " || return 1
	read -r -p "Restore to slot [Enter] as backup's misc says / [a] / [b]: " slot
	slot=$(trim_ws "${slot:-}")
	case $slot in
		a|A) cmd=write-parts-a ;;
		b|B) cmd=write-parts-b ;;
		'')  cmd=write-parts ;;
		*)
			echo "Invalid slot '$slot' (expected a, b, or Enter). Cancelled." >&2
			return 1
			;;
	esac
	echo "Using $cmd (${slot:+forced slot ${slot,,}; }the other slot's images are skipped)."
	echo "spdhost asks once more on the terminal before writing."
	local parts_dir=$target_dir
	if [[ ! -s $parts_dir/meta/partition_list.txt && -s $DUMP_DIR/meta/partition_list.txt ]]; then
		parts_dir=$DUMP_DIR
	fi
	local DUMP_DIR=$parts_dir
	require_parts_verified "folder restore" || return 1
	ready || return 1
	if [[ ${RAWDATA_MODE:-0} == 1 || ${RAWDATA_MODE:-0} == 2 ]]; then
		raw_cmd=(rawdata "$RAWDATA_MODE")
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" "${raw_cmd[@]}" "$cmd" "$target_dir" "$BOOT_AFTER"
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
