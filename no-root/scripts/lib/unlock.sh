# shellcheck shell=bash disable=SC2120
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Look up a per-model vendor blob strictly in the selected FDL1's own folder.
find_model_file() {
	local name=$1 fdir soc=${SOC:-} dev=${DEVICE:-} ok=0
	[[ -n ${FDL1:-} ]] || return 1
	fdir=$(cd "$(dirname "$FDL1")" 2>/dev/null && pwd) || return 1
	if [[ -n $dev ]]; then
		[[ -n $soc ]] || return 1
		case $dev in
			*/*)
				[[ $fdir == */"$soc/${dev%%/*}/alternatif/${dev#*/}" ||
					$fdir == */"$soc/${dev%%/*}/alternativ/${dev#*/}" ]] && ok=1 ;;
			*)
				[[ $fdir == */"$soc/$dev" ]] && ok=1 ;;
		esac
		(( ok )) || return 1
	fi
	[[ -f $fdir/$name ]] || return 1
	printf '%s/%s\n' "$fdir" "$name"
}

# Build spl-unlock.bin from the freshly dumped splloader using spdhost's built-in image tools.
unlock_make_spl_unlock() {
	local work=$1 spl=$2 out bin err rc legacy patched
	out=$work/spl-unlock.bin
	if ! require_spdhost_cap image-tools "gen-spl-unlock"; then
		echo "splloader was not erased." >&2
		return 1
	fi
	bin=$(resolve_spdhost_bin) || { echo "spdhost binary not found; splloader was not erased." >&2; return 1; }
	err=$("$bin" gen-spl-unlock "$spl" "$out" 2>&1 >/dev/null)
	rc=$?
	[[ -n $err ]] && printf '  %s\n' "$err"
	if (( rc != 0 )) || [[ ! -s $out ]]; then
		echo "Built-in gen-spl-unlock failed (exit $rc). splloader was not erased."
		return 1
	fi
	if [[ $err == *"patched 0 signature site"* ]]; then
		legacy=$work/spl-unlock-legacy.bin
		patched=0
		echo
		echo "The standard pattern matched nothing in this splloader."
		if ask_yn "Try the legacy algorithm as well (read-only on dump)? [y/N]: "; then
			err=$("$bin" gen-spl-unlock-legacy "$spl" "$legacy" 2>&1 >/dev/null)
			rc=$?
			[[ -n $err ]] && printf '  %s\n' "$err"
			if (( rc == 0 )) && [[ -s $legacy ]]; then
				if [[ $err == *"patched 0 signature site"* ]]; then
					echo "The legacy pattern matched nothing either."
				else
					cp -f "$legacy" "$out"
					echo "Using the legacy result."
					patched=1
				fi
			fi
		fi
		if (( ! patched )); then
			if [[ ${SPDHOST_UNLOCK_FORCE_UNPATCHED:-} == 1 ]]; then
				echo "WARNING: SPDHOST_UNLOCK_FORCE_UNPATCHED=1: continuing with an unpatched spl-unlock.bin."
			else
				rm -f "$out"
				echo "Neither pattern matched this splloader; stopping before erase (splloader was not erased)."
				echo "(Experts: SPDHOST_UNLOCK_FORCE_UNPATCHED=1.)"
				return 1
			fi
		fi
	fi
	return 0
}

unlock_bootloader_menu() {
	local cboot unlock can_gen=0 mdir work spl uboot slotf rc erase_rc=0
	if [[ ${DEVICE:-} == universal ]]; then
		echo "DANGEROUS unlock: nothing sent."
		echo "The generic 'universal' loader set has no model-specific fdl2-cboot.bin."
		echo "Pick your phone's own brand/model in menu [3] first."
		return 1
	fi
	cboot=$(find_model_file fdl2-cboot.bin || true)
	unlock=$(find_model_file spl-unlock.bin || true)
	if [[ -n $unlock ]]; then
		echo "note: using shipped $unlock — cannot verify that a signature pattern was applied."
		echo "Prefer building from the dump when possible."
	elif spdhost_has_image_tools; then
		can_gen=1
	fi
	if [[ -z $cboot || ( -z $unlock && $can_gen == 0 ) ]]; then
		echo "DANGEROUS unlock: nothing sent."
		if [[ -z $cboot ]]; then
			echo "Missing fdl2-cboot.bin (looked only beside FDL1: $(dirname "${FDL1:-<fdl1>}")/fdl2-cboot.bin)."
			echo "Pick your phone's model in menu [3], or place its fdl2-cboot.bin beside FDL1."
		fi
		if [[ -z $unlock && $can_gen == 0 ]]; then
			echo "Missing spl-unlock.bin, and this spdhost build lacks built-in image-tools."
			echo "Upgrade/rebuild spdhost (make -C no-root) so it can build spl-unlock.bin on the phone."
		fi
		return 1
	fi
	if [[ -z $unlock ]]; then
		echo "spl-unlock.bin will be built from this run's splloader backup before any erase."
	fi
	echo "DANGEROUS: Unlock BootLoader."
	echo "Steps: back up splloader+uboot -> erase splloader_bak/splloader -> flash cboot -> run spl-unlock -> check miscdata -> restore backup."
	echo "After the erase the phone will not boot until the final restore completes."
	confirm_dangerous "type dangerous to unlock the bootloader: " || return 1
	need_loaders || return 1
	mdir=$(dump_meta_dir) || { echo "Cannot create $DUMP_DIR/meta. Nothing sent."; return 1; }
	work=$mdir/unlock-$(date +%Y%m%d-%H%M%S)
	[[ -e $work ]] && work=$work-$$
	if ! mkdir -p "$work"; then
		echo "Cannot create $work. Nothing sent."
		return 1
	fi
	spl=$work/splloader.img
	echo "Backing up splloader (256 KiB) and uboot into $work (fresh folder; nothing erased yet)."
	ready || return 1
	if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" \
		read-part splloader 0 262144 "$spl" \
		dump uboot "$work" reset; then
		echo "Backup failed. splloader was not erased. Nothing further sent."
		return 1
	fi
	if [[ ! -s $spl || $(stat -c %s "$spl" 2>/dev/null || echo -1) != 262144 ]] \
		|| ! uboot=$(unlock_pick_uboot "$work"); then
		echo "Backup files are missing or short ($spl: $(stat -c %s "$spl" 2>/dev/null || echo none) bytes)."
		echo "splloader was not erased. Nothing further sent."
		return 1
	fi
	echo "Backup: $spl and $uboot."
	unlock_preflight "$cboot" "$uboot" "$work" || return 1
	if [[ -z $unlock ]]; then
		unlock=$work/spl-unlock.bin
		echo "Building spl-unlock.bin from $spl."
		unlock_make_spl_unlock "$work" "$spl" || return 1
	fi
	echo "DANGEROUS: next session erases splloader_bak, then splloader, then reset."
	echo "Backup stays in $work."
	pause_abortable || return 1
	ready || return 1
	erase_rc=0
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		danger-erase splloader_bak danger-erase splloader reset || erase_rc=$?
	if (( erase_rc != 0 )); then
		echo "Erase session failed (exit $erase_rc)."
		echo "splloader_bak is erased first, so if that failed, splloader was never erased."
		echo "Skipping unlock loader; proceeding to restore $work."
	fi
	if (( erase_rc == 0 )); then
		echo "Next session writes $cboot onto uboot (active slot only)."
		pause_abortable || { unlock_restore_help "$spl" "$uboot"; return 1; }
		ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
		rc=0
		run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
			parts "$(parts_cache_path)" write-part-plain uboot "$cboot" reset || rc=$?
		if [[ $rc != 0 ]]; then
			echo "Modified uboot was not written (exit $rc). Skipping the unlock loader."
		else
			echo "Next session sends spl-unlock.bin as FDL1 (no FDL2; disconnect indicates success)."
			pause_abortable || { unlock_restore_help "$spl" "$uboot"; return 1; }
			ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
			run_session fdl "$unlock" "$FDL1_ADDR" || \
				echo "Unlock loader returned non-zero. Continuing to the status read."
			echo "Next session reads 64 bytes at miscdata+8192 (64 zero bytes = locked; text+hashes = unlocked)."
			pause_abortable || { unlock_restore_help "$spl" "$uboot"; return 1; }
			ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
			slotf=$work/unlock-status.bin
			run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
				read-part miscdata 8192 64 "$slotf" reset || \
				echo "Status read failed."
			unlock_describe_status "$slotf"
		fi
	fi
	echo "Last session restores splloader and $(basename "$uboot") -> $(unlock_uboot_row "$uboot"), then reset."
	pause_abortable || { unlock_restore_help "$spl" "$uboot"; return 1; }
	ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
	local st="" row wspl wub tdir
	row=$(unlock_uboot_row "$uboot")
	if tdir=$(spd_tmpdir 2>/dev/null); then
		st=$(mktemp "$tdir/spdhost-status.XXXXXX" 2>/dev/null) || st=""
	fi
	rc=0
	SPDHOST_STATUS_FILE=$st run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" \
		write-part splloader "$spl" write-part "$row" "$uboot" reset || rc=$?
	wspl=$( [[ -n $st ]] && awk -F= '$1 == "write-splloader" { v = $2 } END { print v }' "$st" 2>/dev/null)
	wub=$( [[ -n $st ]] && awk -F= -v k="write-$row" '$1 == k { v = $2 } END { print v }' "$st" 2>/dev/null)
	[[ -n $st ]] && rm -f "$st"
	if (( rc == 0 )); then
		echo "Restore: splloader written, $row written."
		return 0
	fi
	echo
	case $wspl in
		ok) echo "splloader: RESTORED (written from $spl); the phone has its loader back." ;;
		failed|started) echo "splloader: NOT restored (the write was refused or failed); it is still erased." ;;
		*) echo "splloader: NOT restored (the session stopped before that write); it is still erased." ;;
	esac
	case $wub in
		ok) echo "$row: restored from $uboot." ;;
		failed|started) echo "$row: NOT restored (the write was refused or failed)." ;;
		*) echo "$row: NOT restored (the session stopped before that write)." ;;
	esac
	if [[ $wub != ok ]]; then
		if (( erase_rc == 0 )); then
			echo "  $row may still hold $(basename "$cboot") from the unlock step, not your backup."
		else
			echo "  The unlock step never wrote $row, so it should still hold the stock image."
		fi
	fi
	if [[ $wspl != ok ]]; then
		echo
		echo "RESTORE FAILED. splloader is still erased and the phone will not boot."
		echo "Keep it in download mode and run the restore command below until it succeeds:"
	elif [[ $wub != ok ]]; then
		echo
		echo "RESTORE INCOMPLETE: only $row is left. Run the restore command below:"
	else
		echo
		echo "RESTORE: both writes succeeded (splloader and $row); only the ending failed."
		echo "The phone should boot; replug if it is still in download mode. Backups:"
	fi
	echo "  $spl"
	echo "  $uboot"
	unlock_restore_help "$spl" "$uboot"
	return 1
}

unlock_preflight() {
	local cboot=$1 uboot=$2 work=$3 bytes row rowsz csz
	bytes=$(parts_bytes_path)
	if ! load_parts_state || [[ ! -s $bytes ]]; then
		echo "UNLOCK REFUSED: no partition table from backup session. Nothing erased. Backup: $work."
		return 1
	fi
	if [[ -z $PARTS_VERIFIED || $PARTS_VERIFIED == 0 ]]; then
		if [[ -z $PARTS_VERIFIED ]]; then
			echo "UNLOCK REFUSED: the partition table has no spdhost-parts header."
			echo "Rebuild spdhost (make -C no-root) and try again. Nothing erased. Backup: $work."
		else
			echo "UNLOCK REFUSED: this table's size unit is a guess the device did not confirm (shift $PARTS_SHIFT)."
			echo "Nothing was erased or written. Backup stays in $work."
		fi
		return 1
	fi
	if ! grep -qE '^uboot_[ab][[:space:]]' "$bytes"; then
		echo "UNLOCK REFUSED: this phone is not A/B (its table has no uboot_a / uboot_b)."
		echo "Non-A/B unlock is not supported yet. Nothing was erased or written. Backup: $work."
		return 1
	fi
	row=$(unlock_uboot_row "$uboot")
	rowsz=$(awk -v n="$row" '$1 == n { print $2; exit }' "$bytes")
	csz=$(stat -c %s "$cboot" 2>/dev/null || echo -1)
	if [[ ! $rowsz =~ ^[0-9]+$ ]] || (( rowsz <= 0 )); then
		echo "UNLOCK REFUSED: $row is not in the live table. Nothing was erased or written."
		return 1
	fi
	if (( csz <= 0 || csz > rowsz )); then
		echo "UNLOCK REFUSED: $(basename "$cboot") is $csz bytes and $row is $rowsz bytes; nothing erased."
		return 1
	fi
	return 0
}

unlock_restore_help() {
	local spl=$1 uboot=$2 ea stub
	local -a cmd=("${RUNNER[@]}" --timeout "${SPDHOST_TIMEOUT:-3000}")
	ea=$(exec_addr_value 2>/dev/null) || ea=
	if [[ -n $ea ]] && stub=$(exec_stub_path "$ea" 2>/dev/null); then
		cmd+=(exec_addr "$ea" "$stub")
	fi
	cmd+=(fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" parts "$(parts_cache_path)"
		write-part splloader "$spl" write-part "$(unlock_uboot_row "$uboot")" "$uboot" reset)
	echo
	echo "splloader may still be erased (an erased SPL still enters BootROM download mode)."
	echo "Backups:"
	echo "  splloader: $spl"
	echo "  uboot:     $uboot"
	echo "Restore command (asks for typed yes per write):"
	printf '  '
	printf '%q ' "${cmd[@]}"
	echo
}

unlock_uboot_row() {
	local b
	b=$(basename "$1" .img)
	case $b in
		uboot|uboot_a|uboot_b) printf '%s\n' "$b" ;;
		*) printf 'uboot\n' ;;
	esac
}

unlock_pick_uboot() {
	local d=$1 tag name pick='' slotpick='' want other man
	want=uboot_${ACTIVE_SLOT:-a}
	if [[ $want == uboot_a ]]; then other=uboot_b; else other=uboot_a; fi
	man=$d/meta/dump-manifest.txt
	[[ -f $man ]] || man=$d/dump-manifest.txt
	if [[ -f $man ]]; then
		while read -r tag name _; do
			[[ $tag == ok ]] || continue
			case $name in
				uboot|uboot_a|uboot_b)
					if [[ -s $d/$name.img ]]; then
						pick=$d/$name.img
						[[ $name == "$want" ]] && slotpick=$d/$name.img
					fi
					;;
			esac
		done < "$man"
	fi
	if [[ -n $slotpick ]]; then printf '%s\n' "$slotpick"; return 0; fi
	if [[ -n $pick ]]; then printf '%s\n' "$pick"; return 0; fi
	if [[ -s $d/uboot.img ]]; then printf '%s\n' "$d/uboot.img"; return 0; fi
	if [[ -s $d/$want.img ]]; then printf '%s\n' "$d/$want.img"; return 0; fi
	if [[ -s $d/$other.img ]]; then printf '%s\n' "$d/$other.img"; return 0; fi
	return 1
}

unlock_describe_status() {
	local f=$1 n
	if [[ ! -f $f ]]; then
		echo "No status file. Not calling the phone locked or unlocked."
		return 0
	fi
	n=$(wc -c < "$f" | tr -d ' ')
	echo "Status file: $f ($n bytes)."
	if [[ $n == 64 ]] && cmp -s "$f" <(head -c 64 /dev/zero); then
		echo "64 zero bytes = locked."
	elif [[ $n == 64 ]]; then
		echo "32 bytes text + two 16-byte hashes = unlocked."
		od -An -tx1 -N 64 "$f"
	else
		echo "Short or unexpected read."
		od -An -tx1 -N 64 "$f" 2>/dev/null || true
	fi
}
