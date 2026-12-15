# shellcheck shell=bash disable=SC2120
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Release-menu file, shipped per model: fdl/<soc>/<brand>/fdl2-cboot.bin, and
# gen_spl-unlock beside menu.sh. spl-unlock.bin is generated.
#
# The selected model's own loader directory is searched FIRST. This file is
# what unlock_bootloader_menu writes to uboot just after erasing splloader, so
# picking up another model's copy is a brick: the old order tried the
# hardcoded ums9230/infinix directory before the model's own, and a phone
# configured as ums9230/itel therefore got infinix's uboot. That directory is
# now a last resort, and only while the selection really is that same
# ums9230/infinix pair.
#
# Every directory the menu offers carries one now, but the brand-level copy
# must never stand in for an alternatif sub-model: those are different phones
# (c53 is not c31), so a lookup that crosses out of the sub-model's own folder
# is refused rather than answered with the wrong image.
find_user_file() {
	local name=$1 d base soc dev fdir
	local -a places=()
	base=$(cd "$MENU_SCRIPT_DIR" && pwd)
	soc=${SOC:-}
	dev=${DEVICE:-}
	# The model's own loader directory, then its package root.
	if [[ -n ${FDL1:-} ]]; then
		fdir=$(dirname "$FDL1")
		places+=("$fdir/$name")
		# Two levels up is the package root for the legacy layout, where the
		# loaders live at <package>/<soc>/<brand>/. From an alternatif
		# sub-model (<soc>/<brand>/alternatif/<model>/) the same hop lands on
		# <soc>/<brand>/ -- the generic brand image, which belongs to a
		# different phone. Writing that to uboot is a brick, so it is not
		# taken from inside an alternatif folder.
		if [[ $fdir != */alternatif/* && $fdir != */alternativ/* ]]; then
			places+=("$fdir/../../$name")
		fi
	fi
	# M3: once a model is chosen (DEVICE set) only its own folder counts. A
	# stray copy in the working directory or beside menu.sh belongs to no
	# model in particular, and this lookup feeds the uboot write.
	if [[ -z $dev ]]; then
		places+=(
			"$PWD/$name"
			"$base/$name"
			"$base/../$name"
		)
	fi
	# Legacy release layout: menu at the package root, loaders under
	# ums9230/infinix/. Only when no model has been chosen yet, or the chosen
	# one is that very pair — otherwise this is a different phone's file. A
	# sub-model (DEVICE=infinix/hot12pro) is not that pair either: it is its
	# own phone, so it does not get infinix's image.
	if [[ -z $dev || ( $soc == ums9230 && $dev == infinix ) ]]; then
		places+=("$PWD/ums9230/infinix/$name" "$base/ums9230/infinix/$name")
	fi
	for d in "${places[@]}"; do
		if [[ -f $d ]]; then
			(cd "$(dirname "$d")" && printf '%s/%s\n' "$(pwd)" "$(basename "$d")")
			return 0
		fi
	done
	return 1
}

# U6: a per-phone vendor blob (fdl2-cboot.bin, spl-unlock.bin) -- the file the
# unlock writes to uboot or runs as FDL1. find_user_file's fallbacks (the
# package root, ../../, $PWD, beside menu.sh, ums9230/infinix/ for any chip)
# each can answer with another phone's copy, so this looks in exactly one
# place: the folder FDL1 was loaded from. With a model picked (SOC and DEVICE
# set) that folder must be that model's own, fdl/<soc>/<brand>/ or
# fdl/<soc>/<brand>/alternatif/<model>/; anything else answers nothing. With
# loaders configured by hand (no DEVICE) the folder of the chosen FDL1 is the
# explicit choice.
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

# Release helper from the zip. These are x86-64 ELF binaries, so they run on a
# PC and cannot execute on the phone; the built-in spdhost image tools are what
# the menu prefers (see spdhost_has_image_tools). PATH, then the same places as
# the files. Named lookup because the release ships both the standard and the
# legacy spl algorithm.
find_release_tool() {
	local p
	p=$(command -v "$1" 2>/dev/null || true)
	if [[ -n $p && -x $p ]]; then
		printf '%s\n' "$p"
		return 0
	fi
	p=$(find_user_file "$1" || true)
	if [[ -n $p && -x $p ]]; then
		printf '%s\n' "$p"
		return 0
	fi
	return 1
}

find_gen_spl_unlock() {
	find_release_tool "${1:-gen_spl-unlock}"
}

# Build spl-unlock.bin from the splloader dump.
#
# Prefers the built-in tool in spdhost: it is aarch64, so it runs on the phone,
# and it never overwrites the file it is given. The release's gen_spl-unlock is
# x86-64 (PC only) and removes its INPUT and renames over it, so it gets a copy
# to destroy.
#
# The built-in reports how many signature sites it patched. Zero means the
# pattern did not match this splloader generation -- which is exactly when the
# legacy algorithm is the right answer, so offer it instead of guessing which
# SoC generation the user has.
unlock_make_spl_unlock() {
	# `out` is built from `work` on the next line rather than on this one:
	# bash expands every word of a `local` before it assigns any of them, so
	# `local work=$1 out=$work/...` would read `work` while it is still unset
	# and menu.sh runs under `set -u`. That aborted the whole unlock.
	local work=$1 spl=$2 out bin err rc reply legacy patched
	out=$work/spl-unlock.bin

	if spdhost_has_image_tools; then
		bin=$(resolve_spdhost_bin)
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
			echo "'gen-spl-unlock-legacy' targets an older layout. Trying it is"
			echo "free: the dump is only read, never modified."
			read -r -p "Try the legacy algorithm as well? [y/N] " reply
			if [[ ${reply,,} == y ]]; then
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
			# G5: an image with 0 sites patched is the stock SPL. Sending it
			# would run the whole destructive cycle (erase, cboot, restore)
			# for nothing, on exactly the SPL generation nobody has tested.
			if (( ! patched )); then
				if [[ ${SPDHOST_UNLOCK_FORCE_UNPATCHED:-} == 1 ]]; then
					echo "WARNING: SPDHOST_UNLOCK_FORCE_UNPATCHED=1: continuing with an spl-unlock.bin"
					echo "in which no signature site was patched. It is the stock SPL."
				else
					rm -f "$out"
					echo "Neither pattern matched this splloader, so spl-unlock.bin would be"
					echo "the unmodified SPL. Stopping here: splloader was not erased and"
					echo "nothing was written. (Experts: SPDHOST_UNLOCK_FORCE_UNPATCHED=1.)"
					return 1
				fi
			fi
		fi
		return 0
	fi

	bin=$(find_gen_spl_unlock || true)
	if [[ -z $bin ]]; then
		echo "Cannot build spl-unlock.bin: this spdhost has no built-in image"
		echo "tools and gen_spl-unlock was not found."
		echo "The release package ships gen_spl-unlock beside its menu.sh. It is"
		echo "an x86-64 binary, so it runs on a PC, not on the phone."
		echo "splloader was not erased."
		return 1
	fi
	echo "note: using the release's gen_spl-unlock (x86-64). It is given a copy,"
	echo "      because it deletes the file it patches. This path is PC-only."
	cp -f "$spl" "$work/splloader.bin"
	if ! ( cd "$work" && "$bin" splloader.bin ); then
		echo "gen_spl-unlock failed. splloader was not erased."
		return 1
	fi
	if [[ ! -s $out ]]; then
		echo "gen_spl-unlock did not write spl-unlock.bin. splloader was not erased."
		return 1
	fi
	# N7/G5: if the tool left an identical copy, no pattern matched.
	if cmp -s "$spl" "$out"; then
		if [[ ${SPDHOST_UNLOCK_FORCE_UNPATCHED:-} == 1 ]]; then
			echo "WARNING: SPDHOST_UNLOCK_FORCE_UNPATCHED=1: gen_spl-unlock left the SPL unchanged."
		else
			rm -f "$out"
			echo "gen_spl-unlock left spl-unlock.bin identical to the stock SPL (no pattern matched)."
			echo "Stopping here: splloader was not erased. (Experts: SPDHOST_UNLOCK_FORCE_UNPATCHED=1.)"
			return 1
		fi
	fi
	return 0
}

# Release-menu unlock. fdl2-cboot.bin ships per model for every chip+brand the
# menu offers (fdl/<soc>/<brand>/) and for the ums9230 alternatif sub-models
# (fdl/ums9230/<brand>/alternatif/<model>/, from the root release package).
# The generic ums9230 "universal" set has none: the vendor zip's file there
# was just its fdl2-dl.bin, so unlock refuses it. A missing blob, or a
# missing dump, does not continue into the erase. --dangerous is not passed.
unlock_bootloader_menu() {
	local cboot unlock can_gen=0 work spl uboot slotf rc erase_rc=0
	if [[ ${DEVICE:-} == universal ]]; then
		echo "DANGEROUS unlock: nothing sent."
		echo "The generic 'universal' loader set has no model-specific fdl2-cboot.bin"
		echo "(the vendor zip's copy was only fdl2-dl.bin under another name, which is"
		echo "not an unlock uboot). Pick your phone's own brand/model in menu [3] first."
		return 1
	fi
	cboot=$(find_model_file fdl2-cboot.bin || true)
	unlock=$(find_model_file spl-unlock.bin || true)
	if [[ -n $unlock ]]; then
		# N7: a pre-shipped spl-unlock.bin cannot be checked for applied patterns
		# here (G5 only covers the built-in / gen_spl-unlock builders).
		echo "note: using shipped $unlock — G5 cannot verify that a signature"
		echo "pattern was applied. Prefer building from the dump when possible."
	fi
	if [[ -z $unlock ]]; then
		if spdhost_has_image_tools; then
			can_gen=1
		elif find_gen_spl_unlock >/dev/null 2>&1; then
			can_gen=1
		fi
	fi
	if [[ -z $cboot || ( -z $unlock && $can_gen == 0 ) ]]; then
		echo "DANGEROUS unlock: nothing sent."
		if [[ -z $cboot ]]; then
			echo "Missing fdl2-cboot.bin."
			echo "  looked only beside the loaders: $(dirname "${FDL1:-<fdl1>}")/fdl2-cboot.bin"
			if [[ -n ${DEVICE:-} ]]; then
				echo "  (model ${SOC:-?}/$DEVICE: only fdl/${SOC:-?}/$DEVICE is searched, and the"
				echo "  loaders must come from that folder)"
			else
				echo "  (no model picked: put this phone's fdl2-cboot.bin beside the FDL1 you"
				echo "  configured, or pick the model in menu [3]; no other folder is searched)"
			fi
			echo "This is a vendor blob, one per model (fdl/<chip>/<brand>/ and"
			echo "fdl/ums9230/<brand>/alternatif/<model>/). It is not derivable from"
			echo "the other files, and another phone's copy must not be used, so"
			echo "nothing is written."
		fi
		if [[ -z $unlock && $can_gen == 0 ]]; then
			echo "Missing spl-unlock.bin, and nothing here can build it."
			echo "The release package ships gen_spl-unlock beside its menu.sh"
			echo "(x86-64, PC only). A current spdhost builds it on the phone."
		fi
		return 1
	fi
	if [[ -z $unlock ]]; then
		echo "spl-unlock.bin is missing; it is built from the backup, before the erase."
	fi
	echo "DANGEROUS: Unlock BootLoader."
	echo "This follows the release menu: back up splloader and uboot, erase splloader"
	echo "and splloader_bak, write fdl2-cboot.bin to uboot, send spl-unlock.bin as FDL1"
	echo "(no FDL2), read 64 bytes at miscdata+8192, then write the backup back."
	echo "After the erase the phone will not boot until that last write."
	echo "Hold the download-mode keys and stay in download mode between the pauses."
	if ! confirm_dangerous "type dangerous to unlock the bootloader: "; then
		return 1
	fi
	need_loaders || return 1
	# U1: the restore point is always taken in THIS run, from THIS phone, into
	# a folder of its own. An older backup_spl/ may come from another unit or
	# from the firmware before an OTA, and writing that back over an erased
	# splloader is a wrong-device flash, so nothing from an earlier run is
	# reused or restored. It is 256 KiB plus uboot, so the cost is one session.
	work=$PWD/backup_spl/unlock-$(date +%Y%m%d-%H%M%S)
	[[ -e $work ]] && work=$work-$$
	if ! mkdir -p "$work"; then
		echo "Cannot create $work. Nothing sent."
		return 1
	fi
	spl=$work/splloader.img
	echo "Backing up splloader and uboot into $work (a new folder for this run;"
	echo "an earlier backup is never reused). Nothing is erased in this session."
	echo "splloader is read as 256 KiB, the size the release menu's r splloader uses."
	ready || return 1
	if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" \
		read-part splloader 0 262144 "$spl" \
		dump uboot "$work" reset; then
		echo "Backup failed. splloader was not erased. Nothing further sent."
		return 1
	fi
	# Only a whole 256 KiB read is a usable restore point: a shorter file
	# written back over the erased loader leaves the phone unbootable.
	if [[ ! -s $spl || $(stat -c %s "$spl" 2>/dev/null || echo -1) != 262144 ]] \
		|| ! uboot=$(unlock_pick_uboot "$work"); then
		echo "Backup files are missing or short ($spl: $(stat -c %s "$spl" 2>/dev/null || echo none) bytes)."
		echo "splloader was not erased. Nothing further sent."
		return 1
	fi
	echo "Backup: $spl and $uboot."
	# G2: every refusal that depends on the table happens HERE, before the
	# erase -- not as a write refused after splloader is already gone.
	unlock_preflight "$cboot" "$uboot" "$work" || return 1
	if [[ -z $unlock ]]; then
		unlock=$work/spl-unlock.bin
		echo "Building spl-unlock.bin from $spl."
		unlock_make_spl_unlock "$work" "$spl" || return 1
	fi
	echo "DANGEROUS: next session erases splloader_bak, then splloader, then reset."
	echo "spdhost asks for the word dangerous once. That answer covers both erases."
	echo "Any other answer sends nothing."
	echo "The backup stays in $work."
	pause || return 1
	ready || return 1
	erase_rc=0
	# U2: splloader_bak first. spdhost stops the session at the first refused
	# erase, so a loader that will not erase splloader_bak now leaves
	# splloader untouched, instead of exiting after splloader is already gone.
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		danger-erase splloader_bak danger-erase splloader reset || erase_rc=$?
	if (( erase_rc != 0 )); then
		echo "Erase session failed (exit $erase_rc)."
		echo "splloader_bak is erased first, so if that erase was the one refused,"
		echo "splloader was never erased (see the session output above)."
		echo "The unlock loader is skipped. The last session still writes $work back."
	fi
	if (( erase_rc == 0 )); then
	echo "Next session writes $cboot onto uboot (the active slot name) only."
	echo "spdhost asks you to type yes for that write."
	echo "A file larger than the uboot partition is refused, and the backup is written back."
	pause || { unlock_restore_help "$spl" "$uboot"; return 1; }
	ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
	rc=0
	# G2: write-part-plain: uboot only. A NAME_bak twin (non-A/B) is never
	# given the cboot image and the table is never re-sent for it.
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" write-part-plain uboot "$cboot" reset || rc=$?
	if [[ $rc != 0 ]]; then
		echo "Modified uboot was not written (exit $rc). Skipping the unlock loader."
	else
		echo "Next session sends spl-unlock.bin as FDL1 and does not load FDL2."
		echo "The release menu treats a disconnect ('perangkat dilepas') as success."
		pause || { unlock_restore_help "$spl" "$uboot"; return 1; }
		ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
		run_session fdl "$unlock" "$FDL1_ADDR" || \
			echo "Unlock loader returned non-zero. Continuing to the status read."
		echo "Next session reads 64 bytes at miscdata offset 8192."
		echo "Release-menu note: 64 zero bytes means locked; 32 bytes of text plus two 16-byte hashes means unlocked."
		echo "This tool prints the bytes. It does not decide the lock state beyond that note."
		pause || { unlock_restore_help "$spl" "$uboot"; return 1; }
		ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
		slotf=$work/unlock-status.bin
		run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
			read-part miscdata 8192 64 "$slotf" reset || \
			echo "Status read failed."
		unlock_describe_status "$slotf"
	fi
	fi
	echo "Last session writes the dumped splloader and $(basename "$uboot") back, then reset."
	echo "The uboot copy goes to $(unlock_uboot_row "$uboot"), the row it was dumped from."
	echo "spdhost asks you to type yes for each of those writes."
	pause || { unlock_restore_help "$spl" "$uboot"; return 1; }
	ready || { unlock_restore_help "$spl" "$uboot"; return 1; }
	# This is the write that makes the phone bootable again: splloader is still
	# erased from the session above. Its failure used to fall out of the case
	# arm unchecked, so the menu moved on with the phone unbootable and said
	# nothing. Say it loudly instead, and point at the two files that fix it.
	# U4: the uboot backup goes back to the row it was dumped from (its own
	# file name: uboot_a, uboot_b or uboot), not to whatever slot is active now.
	# G2: the two writes are reported apart (SPDHOST_STATUS_FILE: one
	# write-NAME=ok|failed|started line each), so a refused uboot write is
	# not reported as "splloader is still erased" when splloader was written.
	local st row wspl wub
	row=$(unlock_uboot_row "$uboot")
	st=$(mktemp "$(spd_tmpdir 2>/dev/null || echo /tmp)/spdhost-status.XXXXXX" 2>/dev/null) || st=
	rc=0
	# N1: A/B restore uses plain write-part. On slot>0 that is the same code path
	# as write-part-plain (writecmd.c), and it works with an older spdhost that
	# does not know write-part-plain -- so the printed restore command below can
	# still bring the phone back after a version-skew erase.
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
		echo "Do not unplug. Keep it in download mode and run this session again"
		echo "until it succeeds; the backups are still on disk:"
	elif [[ $wub != ok ]]; then
		echo
		echo "RESTORE INCOMPLETE: only $row is left. Run the restore again for it;"
		echo "the backups are still on disk:"
	else
		# N6: both writes reported ok; the session exit is from the ending
		# (reset/power-off not acked). The phone has its loader back.
		echo
		echo "RESTORE: both writes succeeded (splloader and $row); only the ending"
		echo "(reset/power-off) failed. The phone should boot; replug if it is still"
		echo "in download mode. Backups are still on disk:"
	fi
	echo "  $spl"
	echo "  $uboot"
	echo "spdhost writes an image only after you type yes, so a lost USB"
	echo "connection or an aborted prompt is the usual cause, not bad files."
	unlock_restore_help "$spl" "$uboot"
	return 1
}

# G2: the unlock's checks that need the live table, run after the backup
# session read it and BEFORE the erase. Each refusal leaves the phone as it
# was: nothing erased, nothing written.
#   - the table's unit must be known (a guessed unit cannot size uboot),
#   - non-A/B (no uboot_a / uboot_b row) is refused outright: the reference's
#     non-A/B write goes through a temporary repartition (w_force) and also
#     overwrites uboot_bak, while splloader is erased, and a plain uboot write
#     has not been proven on a real non-A/B phone yet,
#   - fdl2-cboot.bin must fit the uboot row it will be written to.
unlock_preflight() {
	local cboot=$1 uboot=$2 work=$3 bytes row rowsz csz
	bytes=$(parts_bytes_path)
	if ! load_parts_state || [[ ! -s $bytes ]]; then
		echo "UNLOCK REFUSED: the backup session left no partition table, so the menu"
		echo "cannot check this phone's layout. Nothing was erased or written."
		echo "The backup stays in $work."
		return 1
	fi
	# N1: an empty PARTS_VERIFIED means the parts file has no "# spdhost-parts"
	# header -- that is a pre-G1 spdhost. Those builds also lack write-part-plain,
	# so accepting the table here would erase splloader and then fail every
	# restore write. Refuse anything that is not verified 1.
	if [[ -z $PARTS_VERIFIED || $PARTS_VERIFIED == 0 ]]; then
		if [[ -z $PARTS_VERIFIED ]]; then
			echo "UNLOCK REFUSED: the partition table has no spdhost-parts header."
			echo "That means this menu is talking to an older spdhost that cannot write"
			echo "the backup back (no write-part-plain). Rebuild spdhost (make -C no-root)"
			echo "and try again. Nothing was erased or written. The backup stays in $work."
		else
			echo "UNLOCK REFUSED: this table's size unit is a guess the device did not confirm"
			echo "(shift $PARTS_SHIFT), so the uboot size cannot be checked."
			echo "Nothing was erased or written. The backup stays in $work."
		fi
		return 1
	fi
	if ! grep -qE '^uboot_[ab][[:space:]]' "$bytes"; then
		echo "UNLOCK REFUSED: this phone is not A/B (its table has no uboot_a / uboot_b)."
		echo "On a non-A/B phone the unlock would have to write uboot while splloader is"
		echo "erased, and spd_dump does that with a temporary repartition that also"
		echo "overwrites uboot_bak. That path has not been proven on a real non-A/B"
		echo "phone, so it is not offered yet. Nothing was erased or written."
		echo "The backup stays in $work."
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
		echo "UNLOCK REFUSED: $(basename "$cboot") is $csz bytes and $row is $rowsz bytes;"
		echo "it would be refused after the erase. Nothing was erased or written."
		return 1
	fi
	return 0
}

# M4: after the erase session the phone has no splloader until the last
# session writes the backup back. Every way out of the unlock past that point
# prints the backup paths and the exact command that restores them, so a
# dropped cable, an EOF at a pause or a failed restore never leaves the user
# without the next step. The command is the menu's own restore session,
# spelled out (typed yes for each write; no --yes).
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
	echo "splloader may still be erased. An erased SPL should still drop into BootROM download mode"
	echo "(power off, hold the download-mode keys, plug in), so it is recoverable with this tool."
	echo "Backups:"
	echo "  splloader: $spl"
	echo "  uboot:     $uboot"
	echo "Restore command (from $PWD; it asks you to type yes for each write):"
	printf '  '
	printf '%q ' "${cmd[@]}"
	echo
}

# U4: the partition a uboot backup belongs to is in its file name
# (unlock_pick_uboot only returns uboot.img, uboot_a.img or uboot_b.img).
unlock_uboot_row() {
	local b
	b=$(basename "$1" .img)
	case $b in
		uboot|uboot_a|uboot_b) printf '%s\n' "$b" ;;
		*) printf 'uboot\n' ;;
	esac
}

unlock_pick_uboot() {
	local d=$1 tag name pick='' slotpick='' want other
	# L5: on A/B the bootloader runs uboot_<active slot>; that copy is the one
	# to patch. ACTIVE_SLOT comes from misc (load_parts_state).
	want=uboot_${ACTIVE_SLOT:-a}
	if [[ $want == uboot_a ]]; then other=uboot_b; else other=uboot_a; fi
	# The manifest names the image this dump actually wrote. An older
	# uboot_a.img left in the folder must not win over a new uboot.img.
	# Manifest lives in meta/ (new) or in $d (older dumps).
	local man=$d/meta/dump-manifest.txt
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
	if [[ -n $slotpick ]]; then
		printf '%s\n' "$slotpick"
		return 0
	fi
	if [[ -n $pick ]]; then
		printf '%s\n' "$pick"
		return 0
	fi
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
		echo "Release-menu note: 64 zero bytes means locked."
	elif [[ $n == 64 ]]; then
		echo "Release-menu note: 32 bytes of text plus two 16-byte hashes means unlocked."
		od -An -tx1 -N 64 "$f"
	else
		echo "Short or unexpected read. Not calling the phone locked or unlocked."
		od -An -tx1 -N 64 "$f" 2>/dev/null || true
	fi
}
