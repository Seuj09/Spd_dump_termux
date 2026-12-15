# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Same skips as writecmd junk_file / *_bak, so the menu does not list a file
# the tool will ignore. Prefixes are on the filename, not the stripped name.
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
		*_bak|misc-slotinfo|misc-before-*|persist-before-*|frp-before-*|vbmeta-before-*) return 1 ;;
		# C12: [14]'s pack-slot output (misc-slota.img); not a partition name.
		*-slot[ab]) return 1 ;;
	esac
	return 0
}

# Release menu option 2: every input/<partition>.img, then BOOT_AFTER.
#
# A .bin is used under its stripped name (boot.bin as boot.img) WITHOUT
# renaming it. The flash folder used to be a dedicated input/ folder, but it is
# the phone's Download folder now, so renaming every *.bin in it would rename
# files that have nothing to do with this tool. Instead the chosen files are
# gathered into a temporary staging folder as NAME.img -- symlinked when the
# filesystem allows it, copied when it does not -- and that is what is passed
# to write-files. Nothing in $INPUT_DIR is ever modified.
flash_input_menu() {
	# Parallel arrays, not "src:dst" strings: a file name is allowed to contain
	# a colon, and splitting on the first one would then cut the path in half.
	local -a names=() skipped=() stage_src=() stage_dst=()
	local f base stage="" i tdir
	need_loaders || return
	mkdir -p "$INPUT_DIR"
	# P0-7: with cap=images-list the core decides which files are images
	# (the write-parts rule); the .img/.bin staging below is unchanged.
	local -A core_ok=()
	local core_list=0 bin cf
	if spdhost_has_cap images-list && bin=$(resolve_spdhost_bin 2>/dev/null) &&
		"$bin" images list "$INPUT_DIR" >/dev/null 2>&1; then
		core_list=1
		while IFS=$'\t' read -r _ cf _; do
			core_ok[$cf]=1
		done < <("$bin" images list "$INPUT_DIR" 2>/dev/null)
	fi
	flash_candidate() { # BASE (the .img name the file is used as) FILE-BASE
		if (( core_list )); then [[ -n ${core_ok[$2]:-} ]]; else part_image_candidate "$1"; fi
	}
	shopt -s nullglob
	for f in "$INPUT_DIR"/*.img; do
		base=$(basename "$f")
		if flash_candidate "$base" "$base"; then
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
		if flash_candidate "${base%.bin}.img" "$base"; then
			names+=("${base%.bin}")
			stage_src+=("$f")
			stage_dst+=("${base%.bin}.img")
		else
			skipped+=("$base")
		fi
	done
	shopt -u nullglob
	if (( ${#names[@]} == 0 )); then
		echo "No partition images in $INPUT_DIR."
		echo "That folder is there now. Copy images into it, then choose this again."
		# True only in the shared one-folder layout. In the package layout
		# dumps are in backup/ and this sentence used to send people looking
		# in the flash folder for files that were never written there.
		if [[ -n $INPUT_DIR && -n $DUMP_DIR ]] &&
		   [[ $(cd "$INPUT_DIR" 2>/dev/null && pwd -P) == "$(cd "$DUMP_DIR" 2>/dev/null && pwd -P)" ]]; then
			echo "If you just dumped from this phone, they are already here (it is the same folder)."
		else
			echo "Dumps are in $DUMP_DIR. Menu [9] copies partition images into this folder."
		fi
		echo "Name each file after the partition: boot.img, vbmeta.img, l_fixnv1.img."
		return 1
	fi
	echo "Flash these images from $INPUT_DIR, then $BOOT_AFTER:"
	for f in "${names[@]}"; do
		echo "  $f"
	done
	if (( ${#skipped[@]} )); then
		echo "Not flashed: ${skipped[*]}"
	fi
	# Nothing below writes to $INPUT_DIR; the stage is a private view of it.
	# spd_tmpdir(), not ${TMPDIR:-/tmp}: a stock Termux has no /tmp at all,
	# only $PREFIX/tmp, and with TMPDIR unset this fell through to a path that
	# cannot be created -- menu [6] aborted with "Could not create a staging
	# folder." on exactly the phone this tool is for. The suites masked it by
	# exporting TMPDIR.
	tdir=$(spd_tmpdir) || {
		echo "no writable temp directory (set TMPDIR)" >&2
		return 1
	}
	stage=$(mktemp -d "$tdir/spdhost-flash.XXXXXX") || {
		echo "Could not create a staging folder in $tdir." >&2
		return 1
	}
	# C13 (audit6): a symlink stage needs no space, so there is no check for
	# it (the old one summed the links' own 29-byte sizes, after the copy).
	# Only a file that cannot be linked is copied, and that copy is checked
	# first against the REAL size of its source (stat -L).
	local need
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
	echo "Each file is written under its own name, including an inactive _a or _b image."
	echo "A .bin is flashed under its stripped name; the file itself is not renamed."
	echo "A name that is not on the phone is skipped. The other images are still written."
	echo "On a phone with a super partition, system/vendor/product.img are inside super.img: flash super.img."
	echo "An empty image, or one larger than its partition, aborts the flash before anything is sent."
	echo "misc.img, if present, is backed up and verified. Writing it also restores the"
	echo "slot record it was dumped with; no other file here can change the slot."
	echo "This flash does not erase metadata."
	echo "splloader.img is capped at 256 KiB (the size of a splloader dump); a larger one aborts the flash."
	echo "A misc.img that is not 2048 bytes or the whole live misc partition is skipped with a warning."
	echo "A broken l_fixnv1 image is skipped. A sparse image waits up to 100 seconds per chunk."
	echo "Then: $BOOT_AFTER. recovery/fastbootd writes a 2048-byte BCB after the images."
	echo "A same-size *_bak is written only when the device is not A/B. vbmeta flags are not edited."
	if ! confirm_action "type yes to flash these partitions: "; then
		rm -rf "$stage"
		return 1
	fi
	echo "spdhost asks once more on the terminal before it sends anything."
	if ! require_parts_verified "flash"; then
		rm -rf "$stage"
		return 1
	fi
	if ! ready; then
		rm -rf "$stage"
		return 1
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" write-files "$stage" "$BOOT_AFTER"
	local rc=$?
	rm -rf "$stage"
	return $rc
}

# A dump lands in DUMP_DIR; a flash reads INPUT_DIR. The release menu leaves
# the user to move files between them by hand (that is what the "letak file di
# folder input" step means). This copies the images one way, so a partition
# that was just read off a phone is the partition menu [6] will write, under
# the same name it was dumped with.
#
# It only ever adds files: an existing input/NAME.img of the same size is left
# alone, and one of a different size is reported and skipped, never replaced.
# That matters because input/ is also where a user keeps the images they meant
# to flash -- silently swapping one for a dump would change what gets written.
promote_dump_action() {
	local -a names=() copied=() same=() clash=()
	local n f base src dst ssz dsz
	echo "Copy dumped images from the dump folder into the flash folder."
	echo "  from: $DUMP_DIR"
	echo "  to:   $INPUT_DIR"
	echo "Only partition images are copied (the same names menu [7] restores)."
	echo "A file already in the flash folder with the same size is left alone;"
	echo "one with a different size is skipped, never overwritten."
	# In the default layout there is one folder, so menu [6] already reads
	# every dump. Say that plainly rather than reporting a no-op copy as if
	# it had done something.
	if [[ -n $INPUT_DIR && -n $DUMP_DIR ]] &&
	   [[ $(cd "$INPUT_DIR" 2>/dev/null && pwd -P) == "$(cd "$DUMP_DIR" 2>/dev/null && pwd -P)" ]]; then
		echo "The flash folder and the dump folder are the same folder:"
		echo "  $INPUT_DIR"
		echo "Menu [6] flashes the images here directly; there is nothing to copy."
		echo "This step is only needed when the two differ (STORAGE=package, or"
		echo "separate SPDHOST_INPUT_DIR / SPDHOST_DUMP_DIR)."
		return 0
	fi
	if [[ ! -d $DUMP_DIR ]]; then
		echo "No dump folder yet: $DUMP_DIR"
		return 1
	fi
	mkdir -p "$INPUT_DIR" || { echo "Could not create $INPUT_DIR" >&2; return 1; }
	# Top-level DUMP_DIR only (not meta/): before-* backups and SHA256SUMS live
	# under meta/ and must not appear as flashable images.
	local bin core_list=0
	if spdhost_has_cap images-list && bin=$(resolve_spdhost_bin 2>/dev/null) &&
		"$bin" images list "$DUMP_DIR" >/dev/null 2>&1; then
		core_list=1
		# P0-7: the core's picker list (write-parts rule); a dump is NAME.img.
		while IFS=$'\t' read -r _ base _; do
			[[ $base == *.img ]] && names+=("$base")
		done < <("$bin" images list "$DUMP_DIR" 2>/dev/null)
	fi
	local had_ng=0
	shopt -q nullglob && had_ng=1
	shopt -s nullglob
	(( core_list )) || for f in "$DUMP_DIR"/*; do
		[[ -f $f ]] || continue
		base=$(basename "$f")
		part_image_candidate "$base" || continue
		# A dump is NAME.img. A .bin kept in the dump folder is left where it
		# is: menu [6] reads .bin in either folder, so copying it here would
		# only create a second name for the same bytes.
		[[ $base == *.img ]] || continue
		names+=("$base")
	done
	(( had_ng )) || shopt -u nullglob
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
	# C4 (audit6): every copy lands in full beside its destination before it
	# is published, so the flash folder needs room for all of them.
	local need=0
	for base in "${copied[@]}"; do
		need=$((need + $(stat -L -c %s "$DUMP_DIR/$base" 2>/dev/null || echo 0)))
	done
	require_free_space "$INPUT_DIR" "$need" 64 "copy into the flash folder" || return 1
	if ! confirm_action "type yes to copy these into the flash folder: "; then
		return 1
	fi
	n=0
	for base in "${copied[@]}"; do
		src=$DUMP_DIR/$base
		dst=$INPUT_DIR/$base
		tmp=$INPUT_DIR/.${base}.tmp.$$
		# Copy beside the destination, check the size there, and only then
		# publish it. `ln` fails if the name exists, which is the atomic
		# no-clobber: a file that appeared while this was running is left
		# exactly as it is. Nothing here ever removes a file this loop did
		# not just write -- cp -n returns 0 without copying, so pairing it
		# with a fallback `rm -f "$dst"` would delete a stranger's image.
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

# Names write-parts will look at: regular files in this directory that
# part_image_candidate does not reject. Prints one name per line.
restore_image_names() {
	# Top-level dir only (not meta/): same image-only rule as menu [6]/[9].
	local dir=$1 f base bin
	# P0-7: the core lists exactly what write-parts will pick (one rule, the
	# APK picker uses the same command). Older builds: the bash filter below.
	if spdhost_has_cap images-list && bin=$(resolve_spdhost_bin 2>/dev/null) &&
		"$bin" images list "$dir" >/dev/null 2>&1; then
		"$bin" images list "$dir" 2>/dev/null | cut -f1
		return 0
	fi
	shopt -s nullglob
	for f in "$dir"/*; do
		[[ -f $f ]] || continue
		base=$(basename "$f")
		part_image_candidate "$base" || continue
		printf '%s\n' "${base%.*}"
	done
	shopt -u nullglob
}

# Release menu option 4: write_parts of the backup folder.
restore_backup_menu() {
	local -a names=()
	local cmd slot
	need_loaders || return
	if [[ ! -d $DUMP_DIR ]]; then
		echo "No backup directory $DUMP_DIR."
		return 1
	fi
	mapfile -t names < <(restore_image_names "$DUMP_DIR")
	if ((${#names[@]} == 0)); then
		echo "No partition images in $DUMP_DIR."
		echo "Dump first (menu [1]), or put partition-name.img files in that folder."
		return 1
	fi
	echo "Restore these images from $DUMP_DIR, then $BOOT_AFTER:"
	printf '  %s\n' "${names[@]}"
	echo "Skipped: *.txt, SHA256SUMS, misc-slotinfo.img, *-slota/b.img, misc-before-*.img, persist-before-*.img, frp-before-*.img, vbmeta-before-*.img, *_bak.img."
	if [[ $INPUT_DIR == "$DUMP_DIR" ]]; then
		echo "This is the same folder menu [6] flashes from, so images you put there to flash are listed here too."
	fi
	echo "A name that is not on the phone is skipped. The other images are still written."
	echo "On a phone with a super partition, system/vendor/product.img are inside super.img: flash super.img."
	echo "A broken l_fixnv1 image is skipped. An empty or oversized image aborts the restore before anything is sent."
	echo "splloader.img is capped at 256 KiB (the size of a splloader dump); a larger one aborts the restore."
	echo "A misc.img that is not 2048 bytes or the whole live misc partition is skipped with a warning; the rest is written."
	echo "userdata.img in this folder is written back. Inactive _a/_b images are skipped."
	echo "The active slot is written back after the files."
	echo "super.img without metadata.img erases metadata when that partition is on the phone."
	echo "Then: $BOOT_AFTER. recovery/fastbootd writes a 2048-byte BCB after the images."
	if ! confirm_action "type yes to restore this backup: "; then
		return 1
	fi
	# A/B phones: write-parts writes the images for the slot the backup's own
	# misc image names (offset 0x800) and drops the other slot's files, so a
	# restore after the phone was switched lands on the wrong slot. -a and -b
	# force one. Off an A/B phone there are no _a/_b names and this is ignored.
	read -r -p "Restore to slot [Enter] as the backup's misc says / [a] / [b]: " slot
	# Same trim as confirm_action. "a " must not fall through to write-parts
	# while the line below still says the slot was forced.
	while [[ ${slot:-} == *[$' \t\r\n'] ]]; do slot=${slot%?}; done
	case ${slot:-} in
		a|A) cmd=write-parts-a ;;
		b|B) cmd=write-parts-b ;;
		*) cmd=write-parts ;;
	esac
	echo "Using $cmd (${slot:+forced slot ${slot,,}; }the other slot's images are skipped)."
	echo "spdhost asks once more on the terminal before it sends anything."
	require_parts_verified "folder restore" || return 1
	# C2 (audit6): no free-space check here. A restore only READS the images
	# (write-parts streams them to the phone and stages nothing big), and
	# sizing it by the whole dump folder refused the recovery path on any
	# phone with less free space than its own dump.
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" "$cmd" "$DUMP_DIR" "$BOOT_AFTER"
}

# Same shape spd_repartition_xml accepts: one <Partitions> list, each entry
# a Partition tag with id="..." and size="...", file under 1 MiB, no NUL.
repartition_xml_preview() {
	local xml=$1 sz n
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
	# Count and list Partitions by looking at whole tags, not at lines: a
	# hand-written XML may put id="..." and size="..." on separate lines inside
	# one <Partition> tag, and that is legal. Flattening the whitespace first
	# keeps the preview in step with the C parser, which reads the tag as text.
	local flat tags
	flat=$(tr '\n\r\t' '   ' < "$xml")
	tags=$(printf '%s' "$flat" | grep -oE '<Partition[^>]*>' || true)
	n=$(printf '%s' "$tags" | grep -cE 'id="[^"]*"[^>]*size="|size="[^"]*"[^>]*id="' || true)
	if (( n < 1 )); then
		echo "No <Partition id=\"...\" size=\"...\"> entries."
		return 1
	fi
	# R2: one name twice is not a table spdhost will send; say so here too.
	local dups
	dups=$(printf '%s' "$tags" | grep -oE 'id="[^"]*"' | sort | uniq -d | tr '\n' ' ')
	if [[ -n $dups ]]; then
		echo "XML names a partition twice: $dups-- refused."
		return 1
	fi
	echo "Repartition replaces the on-device partition map ($n entries). A wrong XML can brick the phone."
	printf '%s\n' "$tags" | grep -E 'id="[^"]*"[^>]*size="|size="[^"]*"[^>]*id="' || true
}

repartition_menu() {
	local xml out
	need_loaders || return
	echo "Repartition replaces the phone's partition map from an XML:"
	echo '    <Partitions><Partition id="boot_a" size="64"/>...</Partitions>'
	echo "Size is MiB, and the last row is normally 0xffffffff (\"take the rest\")."
	echo "If you do not have one, spdhost can write the phone's current table as a"
	echo "starting point; edit that copy rather than writing one by hand."
	echo "Any path works, e.g. $DUMP_DIR/meta/repart.xml or $DUMP_DIR/meta/partition_<unixtime>.xml"
	echo "(spdhost leaves that second one in the dump folder's meta/ on every table read)."
	read -r -p "Partition XML path, or 'new' to dump the current table first: " xml
	if [[ -z ${xml:-} ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ $xml == new ]]; then
		# The XML repartition reads is the XML partition-list writes, so the
		# phone can always supply its own starting point. Timestamped, so a
		# copy the user has edited is never overwritten by the next dump.
		# C12: side files go to meta/, so the dump root stays image-only.
		out=$(dump_meta_dir)/partitions-$(date +%Y%m%d-%H%M%S).xml
		echo "Reading the table off the phone and writing $out."
		ready || return 1
		run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
			partition-list "$out" "$BOOT_AFTER" || return 1
		echo
		echo "Wrote $out. Edit a copy of it, then run this option again and give"
		echo "that path. The table itself was only read; the partition map is unchanged."
		# The ending is not a read: the release menu appends its bootmode to the
		# dump line too. reboot-recovery/reboot-fastboot add a 2048-byte BCB
		# write to misc. reset and power-off send no map write, but they do
		# take the phone out of download mode. Say which one happened.
		case $BOOT_AFTER in
			reboot-recovery|reboot-fastboot)
				echo "The ending is $BOOT_AFTER, so spdhost also wrote the 2048-byte"
				echo "BCB to misc and the phone is rebooting. Only the map is untouched."
				;;
			power-off|poweroff)
				echo "The ending is $BOOT_AFTER, so the phone powers off after the read."
				echo "Only the map is untouched."
				;;
			reset)
				echo "The ending is reset, so the phone reboots to system after the read."
				echo "Only the map is untouched."
				;;
		esac
		return 0
	fi
	repartition_xml_preview "$xml" || return 1
	# R2: spdhost refuses to send unless this same session saved the current
	# table as partition_<time>.xml first, and that copy goes to
	# SPDHOST_PART_XML_DIR. C11: run_session defaults that to DUMP_DIR/meta,
	# so check and name the same folder here. Stop if it cannot be written.
	local bkdir=${SPDHOST_PART_XML_DIR-$(dump_meta_dir)}
	if [[ -z $bkdir ]] || ! mkdir -p "$bkdir" 2>/dev/null || [[ ! -w $bkdir ]]; then
		echo "No writable folder for the pre-repartition backup of the current table"
		echo "(SPDHOST_PART_XML_DIR / dump folder: '${bkdir}'). Refused; nothing sent."
		return 1
	fi
	# C11: a new map moves super (and every row after a changed one). The old
	# super.img contents no longer match, so the phone does not boot until a
	# super.img built for THIS layout is flashed.
	echo "After a repartition, flash a super.img that matches the NEW layout (menu [6])"
	echo "before you reboot to Android: rows that moved no longer hold their old data."
	if ! confirm_action "type yes to repartition from this XML: "; then
		return 1
	fi
	echo "spdhost first saves the current table to $bkdir/partition_<time>.xml, then"
	echo "prints the XML against the live table row by row (old and new size and start)."
	echo "It refuses duplicate names, a total past the phone's capacity, or a missing"
	echo "backup. Read the diff, then answer its question on the terminal."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		repartition "$xml" "$BOOT_AFTER"
	local rc=$?
	if (( rc == 0 )); then
		echo
		echo "Reminder: flash a super.img built for this new layout (menu [6]) before"
		echo "booting Android. The pre-repartition table is in $bkdir."
	fi
	return "$rc"
}
