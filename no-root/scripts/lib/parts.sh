# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Dump side files (tables, XML, manifest, slotinfo, SHA256SUMS) live in
# DUMP_DIR/meta/ so the dump folder stays image-only for flash/restore.
# Older dumps that still have these files in DUMP_DIR keep working: readers
# prefer meta/, then fall back to DUMP_DIR.
dump_meta_dir() {
	mkdir -p "$DUMP_DIR/meta" || return 1
	printf '%s\n' "$DUMP_DIR/meta"
}

# Resolve a meta artifact for reading: meta/NAME if present, else DUMP_DIR/NAME
# (legacy layout). For writing, prefer the meta/ path (create the folder).
dump_meta_file() {
	local name=$1 prefer=${2:-read} meta dir
	dir=$(dump_meta_dir) || return 1
	meta=$dir/$name
	if [[ $prefer == write ]]; then
		printf '%s\n' "$meta"
		return 0
	fi
	if [[ -e $meta ]]; then
		printf '%s\n' "$meta"
	elif [[ -e $DUMP_DIR/$name ]]; then
		printf '%s\n' "$DUMP_DIR/$name"
	else
		printf '%s\n' "$meta"
	fi
}

# Cached live partition table from the last `parts` run, exactly as spdhost
# wrote it: "name units". Units are NOT bytes (KiB on eMMC); see
# parts_units_to_bytes. The byte table used for dumping is parts_bytes_path.
parts_cache_path() {
	dump_meta_file partition_list.txt write
}

parts_bytes_path() {
	dump_meta_file partition_bytes.txt write
}

# 32-byte bootloader_control from misc+0x800 (spd_dump select_ab). An older
# full misc image (>= 0x820 bytes) is still accepted by slot_from_misc.
slot_misc_path() {
	dump_meta_file misc-slotinfo.img write
}

dump_manifest_path() {
	dump_meta_file dump-manifest.txt "${1:-read}"
}

SPD_SLOT_OFF=0x800
SPD_SLOT_BYTES=32
SPD_MISC_READ_BYTES=1048576 # fallback when the table has no misc size
SPD_SPLLOADER_BYTES=262144 # spd_dump dumps splloader as 256 KiB (not in the table)
# Shipped misc/misc-wipe.bin (boot-recovery + recovery\n--wipe_data\n at 0x40).
MISC_WIPE_SHA=bd6b67e852d6072e6fb87040f2ac40216d5b661b7fa661e7024569ecf8ddb3a7
ACTIVE_SLOT=""
PARTS_SHIFT=""

# The unit of the "name units" rows. spdhost (G1) writes it as the file's first
# line, "# spdhost-parts shift S verified V [corrected 1]", from the table it
# actually read: the divisor it used, a GPT's byte sizes, or the shift its size
# probe corrected the table to. That line is the only source used when it is
# there. Without it (an older spdhost) the divisor loop below re-derives it
# like spd_dump partition_list() (common.c ~1106-1116): divisor starts at 10 and
# drops until every non-zero entry >> divisor is non-zero; bytes = units <<
# (20 - divisor). That guess halves every row of a GPT whose smallest row is
# 2 MiB, which is why the header exists.
# PARTS_VERIFIED: 1 = the sizes are known good, 0 = the unit is a guess the
# device did not confirm (spdhost's `dump` then sizes each row by the device),
# "" = no header (older spdhost; only shift 10 is a known unit).
# PARTS_CORRECTED: 1 when spdhost re-scaled the table to the probe's answer.
# RAW (units) -> OUT (bytes). Always derived from RAW, so it is idempotent.
PARTS_VERIFIED=""
PARTS_CORRECTED=""
parts_units_to_bytes() {
	local raw=$1 out=$2 name size div=10 tmp ushift="" line
	PARTS_VERIFIED=""
	PARTS_CORRECTED=""
	IFS= read -r line < "$raw" || line=
	if [[ $line =~ ^\#\ spdhost-parts\ shift\ ([0-9]+)\ verified\ ([01])(\ corrected\ 1)?[[:space:]]*$ ]] &&
		(( BASH_REMATCH[1] <= 30 )); then
		ushift=${BASH_REMATCH[1]}
		PARTS_VERIFIED=${BASH_REMATCH[2]}
		[[ -n ${BASH_REMATCH[3]} ]] && PARTS_CORRECTED=1
	else
		while read -r name size _; do
			[[ $size =~ ^[0-9]+$ ]] && (( size > 0 )) || continue
			while (( div > 0 && (size >> div) == 0 )); do ((div--)); done
		done < "$raw"
		ushift=$((20 - div))
	fi
	tmp=$(mktemp "$out.XXXXXX") || return 1
	while read -r name size _; do
		[[ -n ${name:-} && $name != \#* && $size =~ ^[0-9]+$ ]] || continue
		printf '%s %s\n' "$name" $(( size << ushift ))
	done < "$raw" > "$tmp" && mv "$tmp" "$out" || { rm -f "$tmp"; return 1; }
	PARTS_SHIFT=$ushift
}

# Active slot from misc bootloader_control at 0x800, as spd_dump select_ab():
# nb_slot (byte 0x809 & 7) must be 2; slot_info[i] is byte 0x80c+2i
# (priority:4 tries_remaining:3 successful_boot:1); ab_compare_slots(b, a) < 0
# -> b, else a. No uboot_a in the table -> not A/B (selected_ab = 0).
# Prints a, b, or nothing (unknown / not A/B).
slot_from_misc() {
	local misc=$1 table=$2 sz base=0 b nb s0 s1 p0 p1 t0 t1 ok0 ok1
	[[ -f $misc ]] || return 0
	sz=$(stat -c %s "$misc" 2>/dev/null) || return 0
	if (( sz == SPD_SLOT_BYTES )); then
		base=0
	elif (( sz >= 0x820 )); then
		base=0x800
	else
		return 0
	fi
	if [[ -f $table ]] && ! grep -qE '^uboot_a[[:space:]]' "$table"; then
		return 0
	fi
	read -r nb _ _ s0 _ s1 _ < <(od -An -v -tu1 -j $((base + 9)) -N 7 "$misc")
	[[ -n ${s1:-} ]] || return 0
	(( (nb & 7) == 2 )) || return 0
	p0=$((s0 & 15)); t0=$(((s0 >> 4) & 7)); ok0=$((s0 >> 7))
	p1=$((s1 & 15)); t1=$(((s1 >> 4) & 7)); ok1=$((s1 >> 7))
	if (( p0 != p1 )); then b=$((p0 - p1))
	elif (( ok0 != ok1 )); then b=$((ok0 - ok1))
	else b=$((t0 - t1)); fi
	if (( b < 0 )); then printf 'b'; else printf 'a'; fi
}

# Rebuild the byte table + active slot from the cached raw table and misc.
load_parts_state() {
	local raw bytes
	# Prefer meta/, fall back to DUMP_DIR for older dumps; byte table always in meta/.
	raw=$(dump_meta_file partition_list.txt read)
	bytes=$(parts_bytes_path)
	[[ -s $raw ]] || return 1
	parts_units_to_bytes "$raw" "$bytes" || return 1
	ACTIVE_SLOT=$(slot_from_misc "$(dump_meta_file misc-slotinfo.img read)" "$bytes")
	return 0
}

# B1-1: flash/restore/write-files need a verified parts unit, same as unlock.
require_parts_verified() {
	local why=${1:-this write}
	if ! load_parts_state; then
		echo "REFUSED: no partition table on disk, so $why cannot check sizes."
		echo "Fetch the table (menu dump/refresh) with a current spdhost first."
		return 1
	fi
	if [[ -z $PARTS_VERIFIED || $PARTS_VERIFIED == 0 ]]; then
		if [[ -z $PARTS_VERIFIED ]]; then
			echo "REFUSED: the partition table has no spdhost-parts header (older spdhost)."
		else
			echo "REFUSED: this table's size unit is a guess the device did not confirm"
			echo "(shift $PARTS_SHIFT, verified 0)."
		fi
		echo "Nothing written. Re-fetch the table with a current spdhost before $why."
		return 1
	fi
	return 0
}

# B1-2: require free space (KiB) on the filesystem that holds DIR.
# NEED_BYTES is the planned payload; HEADROOM_MIB (default 64) is extra.
require_free_space() {
	local dir=$1 need_bytes=$2 head_mib=${3:-64} avail_k need_k label=${4:-operation}
	[[ -d $dir ]] || mkdir -p "$dir" || return 1
	avail_k=$(df -Pk "$dir" 2>/dev/null | awk 'NR==2 { print $4 }')
	if [[ ! $avail_k =~ ^[0-9]+$ ]]; then
		echo "note: could not read free space for $dir; continuing without a preflight."
		return 0
	fi
	if [[ ! $need_bytes =~ ^[0-9]+$ ]]; then
		need_bytes=0
	fi
	need_k=$(( (need_bytes + 1023) / 1024 + head_mib * 1024 ))
	if (( avail_k < need_k )); then
		echo "REFUSED: not enough free space for $label."
		echo "  need about $need_k KiB (payload + ${head_mib} MiB headroom), have $avail_k KiB free on $dir"
		return 1
	fi
	return 0
}

# Planned dump size from the byte table for TARGET (all / all_lite / name).
# C4 (audit6): all_lite mirrors dumpcmd.c skip_bulk() exactly: it skips the
# blackbox*/cache*/userdata* rows (like all) and the INACTIVE slot's _a/_b
# rows, and it DOES read super/system/vendor/product/metadata. The old
# estimate skipped those bulk rows instead and planned 131 MiB for an 8 GiB
# dump. With no known slot, each _a/_b pair counts once, at the larger size.
planned_dump_bytes() {
	local target=$1 bytes total=0 name size base
	local -A pair=()
	bytes=$(parts_bytes_path)
	[[ -s $bytes ]] || { printf '0\n'; return 0; }
	case $target in
		all)
			while read -r name size _; do
				[[ $name == \#* || ! $size =~ ^[0-9]+$ ]] && continue
				case $name in userdata*|cache*|blackbox*) continue ;; esac
				total=$((total + size))
			done < "$bytes"
			total=$((total + 262144)) # splloader
			;;
		all_lite)
			while read -r name size _; do
				[[ $name == \#* || ! $size =~ ^[0-9]+$ ]] && continue
				case $name in userdata*|cache*|blackbox*) continue ;; esac
				case ${ACTIVE_SLOT:-} in
					a) [[ $name == *_b ]] && continue ;;
					b) [[ $name == *_a ]] && continue ;;
					*)
						if [[ $name == *_[ab] ]]; then
							base=${name%_[ab]}
							(( size > ${pair[$base]:-0} )) && pair[$base]=$size
							continue
						fi
						;;
				esac
				total=$((total + size))
			done < "$bytes"
			for base in "${!pair[@]}"; do
				total=$((total + pair[$base]))
			done
			total=$((total + 262144))
			;;
		*)
			# A slotless name dumps the active slot's row (dumpcmd resolves it).
			size=$(awk -v n="$target" -v s="${ACTIVE_SLOT:-a}" '
				$1 == n || $1 == n"_"s { print $2; found = 1; exit }
				!alt && ($1 == n"_a" || $1 == n"_b") { alt = $2 }
				END { if (!found && alt != "") print alt }' "$bytes")
			[[ $size =~ ^[0-9]+$ ]] && total=$size || total=0
			;;
	esac
	printf '%s\n' "$total"
}

normalize_part_query() {
	local q=$1
	q=${q##*/}
	q=${q%.img}
	q=${q%.IMG}
	q=${q%.bin}
	q=${q%.BIN}
	q=${q%.raw}
	q=${q%.RAW}
	# bash ${q,,} needs bash 4+; Termux has it
	printf '%s' "${q,,}"
}

# Score how well device partition NAME matches QUERY (already normalized).
# Higher is better. Exact and slot-suffixed matches beat fuzzy contains.
score_part_match() {
	local name=$1 query=$2
	local nl=${#name} ql=${#query}
	local nlow=${name,,}
	[[ -z $query || -z $nlow ]] && { printf '0'; return; }
	if [[ $nlow == "$query" ]]; then
		printf '1000'
		return
	fi
	# Active slot (from misc, like spd_dump) outranks the other one; a if unknown.
	if [[ $nlow == "${query}_${ACTIVE_SLOT:-a}" ]]; then
		printf '950'
		return
	fi
	if [[ $nlow == "${query}_a" || $nlow == "${query}_b" ]]; then
		printf '900'
		return
	fi
	if [[ $nlow == "$query"* ]]; then
		# Prefer shorter names (boot_a over boot_ab_something)
		printf '%d' $((800 - (nl - ql)))
		return
	fi
	if [[ $nlow == *"$query"* ]]; then
		printf '%d' $((500 - (nl - ql)))
		return
	fi
	# Shared prefix length (bootimg vs boot_a still gets a nudge via strip above)
	local i=0
	while (( i < ql && i < nl )) && [[ ${nlow:i:1} == "${query:i:1}" ]]; do
		((i++)) || true
	done
	if (( i >= 3 )); then
		printf '%d' $((200 + i * 10 - (nl - i)))
		return
	fi
	printf '0'
}

# Print "name bytes" for the best match against PARTS_FILE (byte table), or fail.
# Ties prefer the active slot (ACTIVE_SLOT from misc), else _a.
# "splloader" is not in the table; spd_dump reads it as 256 KiB.
resolve_part_query() {
	local query_raw=$1 parts_file=$2
	local query name size best_name="" best_size="" best_score=0 score pref=${ACTIVE_SLOT:-a}
	query=$(normalize_part_query "$query_raw")
	if [[ -z $query || $query == */* || $query == *' '* ]]; then
		echo "Name must be one word, like boot, boot.img, or boot_a." >&2
		return 1
	fi
	if [[ ! -f $parts_file ]]; then
		echo "No partition list at $parts_file" >&2
		return 1
	fi
	if [[ $query == splloader ]] && ! grep -qE '^splloader[[:space:]]' "$parts_file"; then
		printf '%s %s\n' splloader "$SPD_SPLLOADER_BYTES"
		return 0
	fi
	while read -r name size _; do
		[[ -z ${name:-} || -z ${size:-} ]] && continue
		[[ $size =~ ^[0-9]+$ ]] || continue
		(( size > 0 )) || continue
		score=$(score_part_match "$name" "$query")
		(( score <= 0 )) && continue
		if (( score > best_score )); then
			best_score=$score
			best_name=$name
			best_size=$size
		elif (( score == best_score && best_score > 0 )); then
			if [[ ${name,,} == *_$pref && ${best_name,,} != *_$pref ]]; then
				best_name=$name
				best_size=$size
			fi
		fi
	done < "$parts_file"
	if [[ -z $best_name ]]; then
		echo "No partition close to '$query_raw' in $parts_file" >&2
		return 1
	fi
	printf '%s %s\n' "$best_name" "$best_size"
}

show_parts_list() {
	local parts_file=$1 name size
	echo "PARTITION LIST (from device parts table; units << ${PARTS_SHIFT:-?} = bytes):"
	printf '%-28s %12s %14s\n' "NAME" "SIZE" "BYTES"
	echo "------------------------------------------------------------"
	if ! grep -qE '^splloader[[:space:]]' "$parts_file"; then
		printf '%-28s %12s %14s\n' "splloader (fixed)" "$(fmt_size "$SPD_SPLLOADER_BYTES")" "$SPD_SPLLOADER_BYTES"
	fi
	while read -r name size _; do
		[[ -z ${name:-} || -z ${size:-} ]] && continue
		printf '%-28s %12s %14s\n' "$name" "$(fmt_size "$size")" "$size"
	done < "$parts_file"
	echo
	if [[ -n $ACTIVE_SLOT ]]; then
		echo "Active slot (from misc): $ACTIVE_SLOT"
	else
		echo "Active slot: unknown / not A/B (all_lite keeps both slots, like spd_dump)"
	fi
	echo "Type a name (boot, boot.img, boot_a, splloader), or:"
	echo "  all       — splloader + every partition except userdata, cache, blackbox"
	echo "  all_lite  — same, and skip the inactive slot"
	echo "  imei      — miscdata, prodnv, both fixnv, both runtimenv"
	echo "  preset_modem  — spd_dump r preset_modem: every l_* and nr_* partition,"
	echo "                  plus misc when the phone is A/B"
	echo "  preset_resign — spd_dump r preset_resign: vbmeta, splloader, uboot, sml,"
	echo "                  trustos, teecfg, boot, recovery"
	echo "Several names (boot vbmeta) are dumped in one session."
	echo "all, all_lite, imei, preset_modem, and preset_resign are typed alone."
}

# One session: parts table (units) + 32 bytes at misc+0x800 for the slot.
fetch_parts_table() {
	local raw misc rc sz
	raw=$(parts_cache_path)
	misc=$(slot_misc_path)
	echo "Fetching live partition table into $raw (+ 32-byte slot record)"
	ready || return 1
	rm -f "$raw" "$misc"
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$raw" read-part misc "$SPD_SLOT_OFF" "$SPD_SLOT_BYTES" "$misc" "$(read_only_ending)"
	rc=$?
	if [[ ! -s $raw ]]; then
		echo "parts failed (exit $rc)." >&2
		return 1
	fi
	sz=$(stat -c %s "$misc" 2>/dev/null || echo 0)
	if (( sz != SPD_SLOT_BYTES )); then
		echo "note: slot read gave $sz of $SPD_SLOT_BYTES bytes; active slot unknown." >&2
		rm -f "$misc"
	fi
	load_parts_state || { echo "could not convert $raw to bytes" >&2; return 1; }
	echo "parts: units -> bytes (shift $PARTS_SHIFT${PARTS_VERIFIED:+, from spdhost}); slot: ${ACTIVE_SLOT:-unknown}"
	if [[ $PARTS_VERIFIED == 1 && $PARTS_CORRECTED == 1 ]]; then
		echo "note: the device's size probe disagreed with spd_dump's unit guess; spdhost corrected"
		echo "every row to shift $PARTS_SHIFT from the device's answer (see its 'check:' line above)."
	elif [[ $PARTS_VERIFIED == 0 ]]; then
		echo "WARNING: this table's unit is a guess the device did not confirm (shift $PARTS_SHIFT)."
		echo "The sizes shown may be off by a power of two. Dumps size each partition by asking"
		echo "the device; a partition it will not size is reported UNVERIFIED, not ok."
	elif [[ -z $PARTS_VERIFIED && $PARTS_SHIFT != 10 ]]; then
		# L1: only shift 10 (KiB rows, eMMC) is a known unit. Anything else is
		# UFS or spd_dump's heuristic lowered by a row under 1 MiB; spdhost
		# printed what its one-row check_partition probe answered above.
		echo "WARNING: this table's unit is a guess (shift $PARTS_SHIFT, not 10: UFS or a row under 1 MiB)."
		echo "Sizes may be off by a power of two; see spdhost's 'check:' line above before a full dump or restore."
	fi
	return 0
}

should_skip_bulk() {
	local name=$1 mode=$2
	local nlow=${name,,}
	# spd_dump r all/all_lite: memcmp prefix blackbox / cache / userdata.
	case $nlow in
		blackbox*|cache*|userdata*) return 0 ;;
	esac
	if [[ $mode == all_lite ]]; then
		[[ $ACTIVE_SLOT == a && $nlow == *_b ]] && return 0
		[[ $ACTIVE_SLOT == b && $nlow == *_a ]] && return 0
	fi
	return 1
}

# SHA256SUMS lives under DUMP_DIR/meta/ (image-only dump folder). Entry name is
# the path relative to DUMP_DIR. Writers always use meta/; if an older dump
# still has SHA256SUMS at the dump root, the first write moves it into meta/.
sha256sums_path() {
	local prefer=${1:-read} sums
	sums=$(dump_meta_file SHA256SUMS "$prefer") || return 1
	if [[ $prefer == write && ! -f $sums && -f $DUMP_DIR/SHA256SUMS ]]; then
		mv "$DUMP_DIR/SHA256SUMS" "$sums" || return 1
	fi
	printf '%s\n' "$sums"
}

# SHA256SUMS entry name: path relative to DUMP_DIR when inside it.
record_sha256() {
	local f=$1 sums key line digest tmp
	sums=$(sha256sums_path write) || return 1
	key=$f
	[[ $key == "$DUMP_DIR"/* ]] && key=${key#"$DUMP_DIR"/}
	line=$(sha256sum -- "$f") || return 1
	digest=${line%%[[:space:]]*}
	[[ $digest =~ ^[0-9a-f]{64}$ ]] || return 1
	if [[ -f $sums ]]; then
		tmp=$(mktemp "$sums.XXXXXX") || return 1
		# A failed filter or rename used to leave the mktemp file sitting in
		# meta/ while the new line was still appended below, so the next run's
		# `ls` would show a stray SHA256SUMS.XXXXXX. Drop it.
		if ! awk -v k="$key" '{ n = $0; sub(/^[0-9a-f]+  /, "", n); if (n != k) print }' "$sums" > "$tmp" ||
			! mv "$tmp" "$sums"; then
			rm -f "$tmp"
			return 1
		fi
	fi
	printf '%s  %s\n' "$digest" "$key" >> "$sums"
	echo "ok   $key $(fmt_size "$(stat -c %s "$f")") sha256 $digest"
}
