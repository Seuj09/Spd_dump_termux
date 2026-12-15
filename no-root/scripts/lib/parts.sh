# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

dump_meta_dir() {
	mkdir -p "$DUMP_DIR/meta" || return 1
	printf '%s\n' "$DUMP_DIR/meta"
}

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

parts_cache_path() { dump_meta_file partition_list.txt write; }
parts_bytes_path() { dump_meta_file partition_bytes.txt write; }
slot_misc_path() { dump_meta_file misc-slotinfo.img write; }
dump_manifest_path() { dump_meta_file dump-manifest.txt "${1:-read}"; }

SPD_SLOT_OFF=0x800
SPD_SLOT_BYTES=32
SPD_MISC_READ_BYTES=1048576
SPD_SPLLOADER_BYTES=262144
MISC_WIPE_SHA=bd6b67e852d6072e6fb87040f2ac40216d5b661b7fa661e7024569ecf8ddb3a7
ACTIVE_SLOT=""
PARTS_SHIFT=""
PARTS_VERIFIED=""
PARTS_CORRECTED=""

# Convert raw partition table (units) to bytes using the # spdhost-parts header
# when present, falling back to spd_dump's divisor heuristic for headerless tables.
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
			while (( div > 0 && (size >> div) == 0 )); do div=$((div - 1)); done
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

# Read active A/B slot from bootloader_control at misc+0x800 (or 32-byte slice).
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

load_parts_state() {
	local raw bytes
	raw=$(dump_meta_file partition_list.txt read)
	bytes=$(parts_bytes_path)
	[[ -s $raw ]] || return 1
	parts_units_to_bytes "$raw" "$bytes" || return 1
	ACTIVE_SLOT=$(slot_from_misc "$(dump_meta_file misc-slotinfo.img read)" "$bytes")
	return 0
}

require_parts_verified() {
	local why=${1:-this write}
	if ! load_parts_state; then
		echo "REFUSED: no partition table on disk, so $why cannot check sizes."
		echo "Fetch the table (menu [4] or [1]) with a current spdhost first."
		return 1
	fi
	if [[ -z $PARTS_VERIFIED || $PARTS_VERIFIED == 0 ]]; then
		if [[ -z $PARTS_VERIFIED ]]; then
			echo "REFUSED: the partition table has no spdhost-parts header (older spdhost)."
		else
			echo "REFUSED: this table's size unit is a guess the device did not confirm (shift $PARTS_SHIFT, verified 0)."
		fi
		echo "Nothing written. Re-fetch the table with a current spdhost before $why."
		return 1
	fi
	return 0
}

require_free_space() {
	local dir=$1 need_bytes=$2 head_mib=${3:-64} avail_k need_k label=${4:-operation}
	[[ -d $dir ]] || mkdir -p "$dir" || return 1
	avail_k=$(df -Pk "$dir" 2>/dev/null | awk 'NR==2 { print $4 }')
	if [[ ! $avail_k =~ ^[0-9]+$ ]]; then
		echo "note: could not read free space for $dir; continuing without a preflight."
		return 0
	fi
	[[ $need_bytes =~ ^[0-9]+$ ]] || need_bytes=0
	need_k=$(( (need_bytes + 1023) / 1024 + head_mib * 1024 ))
	if (( avail_k < need_k )); then
		echo "REFUSED: not enough free space for $label."
		echo "  need about $need_k KiB (payload + ${head_mib} MiB headroom), have $avail_k KiB free on $dir"
		return 1
	fi
	return 0
}

# Estimate total dump bytes from the cached byte table (mirrors dumpcmd.c).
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
			total=$((total + 262144))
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
	q=${q%.img}; q=${q%.IMG}
	q=${q%.bin}; q=${q%.BIN}
	q=${q%.raw}; q=${q%.RAW}
	printf '%s' "${q,,}"
}

score_part_match() {
	local name=$1 query=$2
	local nl=${#name} ql=${#query} nlow=${name,,} i=0
	[[ -z $query || -z $nlow ]] && { printf '0'; return; }
	if [[ $nlow == "$query" ]]; then printf '1000'; return; fi
	if [[ $nlow == "${query}_${ACTIVE_SLOT:-a}" ]]; then printf '950'; return; fi
	if [[ $nlow == "${query}_a" || $nlow == "${query}_b" ]]; then printf '900'; return; fi
	if [[ $nlow == "$query"* ]]; then printf '%d' $((800 - (nl - ql))); return; fi
	if [[ $nlow == *"$query"* ]]; then printf '%d' $((500 - (nl - ql))); return; fi
	while (( i < ql && i < nl )) && [[ ${nlow:i:1} == "${query:i:1}" ]]; do
		i=$((i + 1))
	done
	if (( i >= 3 )); then
		printf '%d' $((200 + i * 10 - (nl - i)))
		return
	fi
	printf '0'
}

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
		[[ -z ${name:-} || -z ${size:-} || ! $size =~ ^[0-9]+$ ]] && continue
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
	echo "PARTITION LIST (units << ${PARTS_SHIFT:-?} = bytes):"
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
		echo "Active slot: unknown / not A/B (all_lite keeps both slots)"
	fi
	echo "Type name(s) (boot, boot_a, splloader) or one preset alone:"
	echo "  all | all_lite | imei | preset_modem | preset_resign"
}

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
		echo "note: spdhost corrected every row to shift $PARTS_SHIFT from the device's size probe."
	elif [[ $PARTS_VERIFIED == 0 ]]; then
		echo "WARNING: this table's unit is a guess the device did not confirm (shift $PARTS_SHIFT)."
		echo "Dumps size each partition from the device; unsized rows are reported UNVERIFIED."
	elif [[ -z $PARTS_VERIFIED && $PARTS_SHIFT != 10 ]]; then
		echo "WARNING: this table's unit is a guess (shift $PARTS_SHIFT, not 10)."
	fi
	return 0
}

sha256sums_path() {
	local prefer=${1:-read} sums
	sums=$(dump_meta_file SHA256SUMS "$prefer") || return 1
	if [[ $prefer == write && ! -f $sums && -f $DUMP_DIR/SHA256SUMS ]]; then
		mv "$DUMP_DIR/SHA256SUMS" "$sums" || return 1
	fi
	printf '%s\n' "$sums"
}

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
		if ! awk -v k="$key" '{ n = $0; sub(/^[0-9a-f]+  /, "", n); if (n != k) print }' "$sums" > "$tmp" ||
			! mv "$tmp" "$sums"; then
			rm -f "$tmp"
			return 1
		fi
	fi
	printf '%s  %s\n' "$digest" "$key" >> "$sums"
	echo "ok   $key $(fmt_size "$(stat -c %s "$f")") sha256 $digest"
}
