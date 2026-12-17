# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

find_misc_dir() {
	local here d
	here=$(pwd)
	for d in \
		"$MENU_SCRIPT_DIR/../misc" \
		"$here/misc" \
		"$HOME/spdhost/misc" \
		"$HOME/Spd_dump_termux/no-root/misc" \
		"$HOME/spreadtrum_flash_termux/misc"
	do
		if [[ -f $d/misc-fastbootd.bin && -f $d/misc-wipe.bin ]]; then
			(cd "$d" && pwd)
			return 0
		fi
	done
	return 1
}

MISC_DIR=""
resolve_misc_dir() {
	if [[ -n ${MISC_DIR:-} && -d $MISC_DIR ]]; then
		return 0
	fi
	MISC_DIR=$(find_misc_dir) || {
		echo "misc BCB directory not found (need misc-fastbootd.bin + misc-wipe.bin)." >&2
		return 1
	}
}

MISC_EXPECT_SHA=""

# Map reboot-recovery, reboot-fastboot, and set-active to spdhost `ops` argv.
guarded_misc_ops_argv() {
	local -a o
	case ${1:-} in
		reboot-recovery|reboot-fastboot)
			(( $# == 1 )) || return 0
			o=(ops misc-reboot "${1#reboot-}" "$DUMP_DIR")
			;;
		set-active)
			[[ ${2:-} == [ab] ]] || return 0
			o=(ops set-active "$2" "$DUMP_DIR")
			shift 2
			if (( $# == 2 )) && [[ $1 == --bcb && ( $2 == recovery || $2 == fastboot ) ]]; then
				o+=(--bcb "$2")
			elif (( $# == 1 )) && [[ $1 == reset || $1 == power-off ]]; then
				o+=(--ending "$1")
			else
				return 0
			fi
			;;
		*) return 0 ;;
	esac
	printf '%s\n' "${o[@]}"
}

# Guarded misc write in one session: backup before write, read-back verify after.
# Reboot and set-active require cap=ops-misc; wipe/restore/pack-slot use misc-backup.
guarded_misc_session() {
	local kind=$1 ts backup raw rc want sz tok=$MISC_CONFIRM_TOKEN expect=$MISC_EXPECT_SHA
	local -a backup_cmd=() ops_argv=()
	local mbytes bstate brel line ending=reset st verify endres tdir
	shift
	MISC_EXPECT_SHA=
	MISC_CONFIRM_TOKEN=
	if (( $# > 0 )); then ending=${!#}; fi
	case $ending in
		recovery|reboot-recovery) ending="reset into recovery" ;;
		fastboot|reboot-fastboot) ending="reset into fastbootd" ;;
	esac
	if [[ ! $tok =~ ^[0-9a-f]{64}$ ]]; then
		echo "menu: not confirmed ($kind: no confirm token); nothing written" >&2
		return 1
	fi
	if [[ -n $expect && ! $expect =~ ^[0-9a-f]{64}$ ]]; then
		echo "menu: bad expected misc sha256 for $kind; nothing written" >&2
		return 1
	fi
	while IFS= read -r line; do
		[[ -n $line ]] && ops_argv+=("$line")
	done < <(guarded_misc_ops_argv "$@")
	if (( ${#ops_argv[@]} )); then
		require_spdhost_cap ops-misc "ops misc" || return 1
	fi
	ts=$(date +%Y%m%d-%H%M%S)
	mkdir -p "$DUMP_DIR"
	raw=$(parts_cache_path)
	if (( ${#ops_argv[@]} )); then
		backup=
		echo "misc will be backed up to $DUMP_DIR/meta/misc-before-<time>.img first; the write is skipped if that fails."
		[[ -n $expect ]] && ops_argv=("${ops_argv[@]:0:4}" --expect "$expect" "${ops_argv[@]:4}")
		set -- "${ops_argv[@]}"
	else
		backup="$(dump_meta_dir)/misc-before-$ts.img"
		echo "misc will be backed up to $backup first; the write is skipped if that fails."
		if [[ -n $expect ]]; then
			backup_cmd=(misc-backup-expect "$backup" "$expect")
		else
			backup_cmd=(misc-backup "$backup")
		fi
	fi
	ready || return 1
	st=
	if tdir=$(spd_tmpdir 2>/dev/null); then
		st=$(mktemp "$tdir/spdhost-status.XXXXXX" 2>/dev/null) || st=
	fi
	local -x SPDHOST_STATUS_FILE=$st
	run_session "--confirm-token=$tok" fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$raw" "${backup_cmd[@]}" "$@"
	rc=$?
	verify=$( [[ -n $st ]] && awk -F= '$1 == "misc-verify" { v = $2 } END { print v }' "$st" 2>/dev/null)
	mbytes=$( [[ -n $st ]] && awk -F= '$1 == "misc-bytes" { v = $2 } END { print v }' "$st" 2>/dev/null)
	endres=$( [[ -n $st ]] && awk -F= '$1 == "reset" || $1 == "power-off" { v = $2 } END { print v }' "$st" 2>/dev/null)
	brel=$( [[ -n $st ]] && awk -F= '$1 == "misc-backup" { v = $2 } END { print v }' "$st" 2>/dev/null)
	bstate=$( [[ -n $st ]] && awk -F= '$1 == "misc-backup-state" { v = $2 } END { print v }' "$st" 2>/dev/null)
	[[ -n $st ]] && rm -f "$st"
	case $verify in
		ok) echo "misc verify: OK (the whole misc was read back and matches)" ;;
		failed) echo "misc verify: FAILED (read-back mismatch; spdhost did not reset)" ;;
		not-reached) echo "misc verify: not reached (the misc write itself failed)" ;;
		*) echo "misc verify: not reached (spdhost stopped before the misc write)" ;;
	esac
	case $endres in
		ack) echo "$ending: acknowledged by the loader" ;;
		left-bus) echo "$ending: device left the bus on reset (expected)" ;;
		timeout) echo "$ending: FAILED -- no ack and the device is still connected (timeout)" ;;
		not-sent|usb-error|nack) echo "$ending: FAILED ($endres)" ;;
		*) [[ $verify == ok ]] && echo "$ending: not run" ;;
	esac
	load_parts_state >/dev/null 2>&1
	if (( ${#ops_argv[@]} )); then
		backup=${brel:+$DUMP_DIR/$brel}
		case $bstate in
			kept)
				echo "misc backup: $backup (recorded in meta/SHA256SUMS; kept)"
				echo "Restore later: write-part misc $backup reset (or menu [2] -> [6])"
				;;
			removed)
				echo "misc backup failed its read-back: the write was NOT done (spdhost removed the incomplete file)." >&2
				(( rc != 0 )) || rc=1
				;;
			*)
				echo "misc backup: not taken (spdhost stopped before it); nothing written." >&2
				(( rc != 0 )) || rc=1
				;;
		esac
	else
		if [[ $mbytes =~ ^[0-9]+$ ]] && (( mbytes > 0 )); then
			want=$mbytes
		else
			want=$(awk '$1 == "misc" { print $2; exit }' "$(parts_bytes_path)" 2>/dev/null)
			[[ $want =~ ^[0-9]+$ ]] || want=$SPD_MISC_READ_BYTES
		fi
		sz=$(stat -c %s "$backup" 2>/dev/null || echo -1)
		if (( sz == want )); then
			record_sha256 "$backup"
			echo "Restore later: write-part misc $backup reset (or menu [2] -> [6])"
		elif (( rc == 0 )); then
			echo "backup size $sz differs from the table ($want bytes). spdhost exited 0, so the write did happen. Backup kept: $backup" >&2
		elif [[ -n $verify ]]; then
			echo "misc backup is $sz bytes (expected $want); the misc write WAS attempted (verify: $verify). Backup kept: $backup" >&2
			rc=1
		else
			echo "misc backup missing or wrong size ($sz of $want bytes): the write was NOT done." >&2
			rm -f "$backup"
			rc=1
		fi
	fi
	if (( rc != 0 )); then
		if [[ -n $expect ]]; then
			echo "If spdhost said 'misc CHANGED since it was read', nothing was written; run this option again."
		fi
		if [[ $verify == ok ]]; then
			echo "$kind: misc WAS written and verified; only the $ending did not complete (exit $rc)."
			echo "Hold power (or unplug) to restart; misc already holds the change."
		else
			echo "$kind FAILED (exit $rc). No $ending happens after a failed backup or verify mismatch."
		fi
	else
		echo "$kind: misc written, read back and verified, then $ending."
	fi
	return "$rc"
}

restore_misc_menu() {
	local f reply had_ng=0 mtime i
	local -a found=() list=()
	shopt -q nullglob && had_ng=1
	shopt -s nullglob
	for f in "$DUMP_DIR/meta"/misc-before-*.img "$DUMP_DIR"/misc-before-*.img; do
		[[ -f $f ]] && found+=("$f")
	done
	(( had_ng )) || shopt -u nullglob
	if (( ${#found[@]} == 0 )); then
		echo "No $DUMP_DIR/meta/misc-before-*.img backups."
		return 1
	fi
	while IFS=$'\t' read -r _ f; do
		[[ -n $f ]] && list+=("$f")
	done < <(
		for f in "${found[@]}"; do
			mtime=$(stat -c %Y "$f" 2>/dev/null || echo 0)
			printf '%s\t%s\n' "$mtime" "$f"
		done | sort -rn -k1,1
	)
	echo "misc backups (newest first):"
	for i in "${!list[@]}"; do
		echo "  [$((i + 1))] ${list[i]}  $(stat -c %s "${list[i]}") bytes"
	done
	read -r -p "Restore which? [1]: " reply
	reply=$(trim_ws "${reply:-}")
	reply=${reply:-1}
	[[ $reply =~ ^[0-9]+$ ]] && (( 10#$reply >= 1 && 10#$reply <= ${#list[@]} )) || { echo "Unchanged."; return 1; }
	f=${list[10#$reply - 1]}
	local sumkey=$f ddir=${DUMP_DIR%/} sums sums_abs match_line=""
	[[ $sumkey == "$ddir"/* ]] && sumkey=${sumkey#"$ddir"/}
	sumkey=${sumkey#/}
	sums=$(dump_meta_file SHA256SUMS read)
	if [[ -f $sums ]]; then
		sums_abs=$(cd "$(dirname "$sums")" && printf '%s/%s' "$(pwd)" "$(basename "$sums")")
		match_line=$(awk -v k1="$sumkey" -v k2="${f##*/}" '{
			n = $0; sub(/^[0-9a-f]+  /, "", n);
			if (n == k1) { print; found = 1; exit }
			if (n == k2 && !fallback) { fallback = $0 }
		} END { if (!found && fallback) print fallback }' "$sums_abs")
	fi
	if [[ -n $match_line ]]; then
		( cd "$(dirname "$f")" && printf '%s  %s\n' "${match_line%% *}" "${f##*/}" | sha256sum -c --quiet ) || { echo "sha256 mismatch for $f; refusing." >&2; return 1; }
		echo "sha256 OK (SHA256SUMS)"
	else
		echo "note: $f has no SHA256SUMS line"
	fi
	confirm_misc_write "restore $(basename "$f")" "$f" || return 1
	guarded_misc_session "restore misc" write-part misc "$f" reset
}

wipe_userdata_action() {
	local misc
	need_loaders || return 1
	resolve_misc_dir || return 1
	misc="$MISC_DIR/misc-wipe.bin"
	if [[ ! -f $misc ]]; then
		echo "missing $misc" >&2
		return 1
	fi
	echo "Wipe userdata via shipped misc-wipe.bin + reset (BCB only; no persist erase)."
	confirm_wipe_userdata "$misc" || return 1
	guarded_misc_session wipe-userdata write-part misc "$misc" reset
}

reboot_mode() {
	local choice
	need_loaders || return
	cls
	echo "Reboot mode"
	echo "[1] system"
	echo "[2] recovery"
	echo "[3] fastbootd (Android 10+ recovery)"
	echo "[4] power off"
	echo "[5] wipe userdata (recovery BCB; destructive)"
	echo "[6] restore misc from backup ($DUMP_DIR/meta/misc-before-*.img)"
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		0) echo "Back to the menu."; pause; return ;;
		1)
			confirm_action "type yes to reboot to system: " || { pause; return; }
			ready || { pause; return; }
			if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" reset; then
				echo "The reset command failed. The phone is still in download mode."
			fi
			;;
		2)
			confirm_reboot_cmd reboot-recovery || { pause; return; }
			guarded_misc_session reboot-recovery reboot-recovery
			;;
		3)
			confirm_reboot_cmd reboot-fastboot || { pause; return; }
			guarded_misc_session reboot-fastboot reboot-fastboot
			;;
		4)
			confirm_action "type yes to power off: " || { pause; return; }
			ready || { pause; return; }
			if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" power-off; then
				echo "The power-off command failed. The phone is still in download mode; unplug it."
			fi
			;;
		5) wipe_userdata_action || { pause; return; } ;;
		6) restore_misc_menu ;;
		*) echo "Unchanged."; pause; return ;;
	esac
	pause
}

set_active_token() {
	local which=$1 ending=$2 bcb=none
	case $ending in
		reboot-recovery|reboot-fastboot) bcb=$(misc_bcb_sha256 "$ending") ;;
	esac
	printf 'spdhost-set-active %s %s\n' "$which" "$bcb" | sha256sum | awk '{print $1}'
}

set_slot_menu() {
	local which digest ending=reset rc
	local -a cmd
	need_loaders || return
	echo "Set active A/B slot (reads, patches misc+0x800, writes, and verifies in one session)."
	echo "[1] slot a"
	echo "[2] slot b"
	echo "[0] Back"
	read -r -p "Choice: " which
	which=$(trim_ws "${which:-}")
	case $which in
		0) echo "Back to the menu."; return 0 ;;
		1) which=a ;;
		2) which=b ;;
		*) echo "Unchanged."; return 1 ;;
	esac
	cmd=(set-active "$which")
	case $BOOT_AFTER in
		power-off)
			ending=power-off
			cmd+=(power-off)
			;;
		reboot-recovery)
			ending="reset into recovery"
			cmd+=(--bcb recovery)
			echo "Ending is $BOOT_AFTER: its 2048-byte BCB is part of this one misc write."
			;;
		reboot-fastboot)
			ending="reset into fastbootd"
			cmd+=(--bcb fastboot)
			echo "Ending is $BOOT_AFTER: its 2048-byte BCB is part of this one misc write."
			;;
		*)
			cmd+=(reset)
			;;
	esac
	if [[ $which == b ]]; then
		echo "note: slot b's system/vendor may be empty on devices that only ship slot a."
	fi
	digest=$(set_active_token "$which" "$BOOT_AFTER")
	echo "About to set the active slot to $which in partition 'misc', then $ending."
	echo "confirm token (sha256 of the patch: slot $which, BCB for $BOOT_AFTER): $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	if [[ ! -t 0 ]]; then
		echo "refusing to write misc without a TTY (no silent --yes)" >&2
		return 1
	fi
	menu_typed_yes "type yes to set the active slot to $which: " "$digest" || return 1
	guarded_misc_session "set-active $which" "${cmd[@]}"
	rc=$?
	return "$rc"
}

boot_after_menu() {
	local choice next
	echo "Action after flash, restore, repartition, slot change, or dump (now: $BOOT_AFTER)."
	echo "Read-only sessions end with reset or power-off (never write a misc BCB)."
	echo "[1] system (reset)"
	echo "[2] recovery"
	echo "[3] fastbootd (Android 10+ recovery only)"
	echo "[4] power off"
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		0) echo "Back to the menu."; return ;;
		1) next=reset ;;
		2) next=reboot-recovery ;;
		3) next=reboot-fastboot ;;
		4) next=power-off ;;
		*) echo "Unchanged ($BOOT_AFTER)."; return ;;
	esac
	BOOT_AFTER=$next
	save_config
	echo "After flash/restore/dump: $BOOT_AFTER (saved to $CONFIG)."
}

pack_slot_action() {
	local bin in out which mdir base digest in_sha ending=reset rc
	bin=$(resolve_spdhost_bin) || { echo "spdhost binary not found (make)." >&2; return 1; }
	read -r -p "misc image [$DUMP_DIR/misc.img]: " in
	in=$(trim_ws "${in:-}")
	in=${in:-$DUMP_DIR/misc.img}
	if [[ ! -f $in ]]; then
		echo "No such file: $in" >&2
		return 1
	fi
	read -r -p "Slot to make active [a/b]: " which
	which=$(trim_ws "${which:-}")
	which=${which,,}
	case $which in
		a|b) ;;
		*) echo "Choose a or b." >&2; return 1 ;;
	esac
	mdir=$(dump_meta_dir) || { echo "Cannot create $DUMP_DIR/meta." >&2; return 1; }
	base=$(basename -- "$in")
	out=$mdir/${base%.img}-slot$which.img
	if ! "$bin" pack-slot "$which" "$in" "$out"; then
		echo "pack-slot failed; nothing usable was written." >&2
		rm -f "$out"
		return 1
	fi
	echo "Wrote $out (slot $which)."
	record_sha256 "$out" || true
	echo "Menus [6] and [7] cannot flash this file ('misc-slot$which' is not a partition name)."
	echo "Write it below, or use [10] -> [2] Set active slot."
	if ! ask_yn "Write $out to misc on the phone now? [y/N]: "; then
		echo "Not written. The file stays at $out."
		return 0
	fi
	if ! load_parts_state || ! grep -qE '^uboot_a[[:space:]]' "$(parts_bytes_path)" ||
	   ! grep -qE '^uboot_b[[:space:]]' "$(parts_bytes_path)"; then
		echo "Refusing: this phone is not A/B (no uboot_a/uboot_b in the table)." >&2
		echo "The file stays at $out. Use [10] -> [2] Set active slot on an A/B phone." >&2
		return 1
	fi
	need_loaders || return 1
	if [[ ! -t 0 ]]; then
		echo "refusing to write misc without a TTY (no silent --yes)" >&2
		return 1
	fi
	[[ $BOOT_AFTER == power-off ]] && ending=power-off
	in_sha=$(sha256sum "$in" | awk '{print $1}')
	digest=$(sha256sum "$out" | awk '{print $1}')
	echo "About to write $(stat -c %s "$out") bytes to 'misc' (slot $which), then $ending."
	echo "Phone misc must still match $in (sha256 $in_sha); new sha256: $digest"
	menu_typed_yes "type yes to write the slot $which image to misc: " "$digest" || return 1
	MISC_EXPECT_SHA=$in_sha
	guarded_misc_session "slot $which image" write-part misc "$out" "$ending"
	rc=$?
	return "$rc"
}

smoke_test() {
	local ok=1 spdhost_bin arch out rc devs="" probe_rc=0 tries=0 tdir probe2=""
	cls
	echo "spdhost smoke test (read-only: no fdl, no writes, no reboot)"
	echo

	echo "== Build =="
	spdhost_bin=$(resolve_spdhost_bin) || spdhost_bin=""
	if [[ -z $spdhost_bin ]]; then
		echo "FAIL  spdhost binary not found next to this tree or on PATH (run make)"
		ok=0
	else
		arch=$(uname -m)
		echo "spdhost binary: $spdhost_bin ($arch)"
		if command -v file >/dev/null 2>&1; then
			echo "binary reports: $(file -b "$spdhost_bin" 2>/dev/null)"
		fi
		if out=$("$spdhost_bin" --self-test 2>&1); then
			echo "PASS  $out"
		else
			echo "FAIL  self-test: $out"
			ok=0
		fi
	fi
	echo

	echo "== Environment =="
	if command -v termux-usb >/dev/null 2>&1; then
		echo "PASS  termux-usb found"
	else
		echo "FAIL  termux-usb not found — install Termux:API (F-Droid) and: pkg install termux-api"
		ok=0
	fi
	if command -v termux-toast >/dev/null 2>&1 && command -v termux-vibrate >/dev/null 2>&1; then
		echo "PASS  termux-toast + termux-vibrate found (SPD_USB_NOTIFY=0 to disable)"
	else
		echo "note  termux-toast/termux-vibrate not found (notifications skipped)"
	fi
	echo

	echo "== Live device probe (read-only) =="
	if command -v termux-usb >/dev/null 2>&1; then
		while (( tries < 3 )); do
			devs=$(bounded 5 termux-usb -l 2>/dev/null)
			probe_rc=$?
			[[ -n $devs || $probe_rc == 0 ]] && break
			tries=$((tries + 1))
			(( tries < 3 )) && sleep 1
		done
		devs=$(printf '%s\n' "$devs" | grep -oE '/dev/bus/usb/[0-9]+/[0-9]+' || true)
	fi
	if [[ -z $devs ]]; then
		if (( probe_rc != 0 )) && command -v termux-usb >/dev/null 2>&1; then
			echo "termux-usb -l did not answer within 5s (stopped after 3 tries)."
			echo "Check that Termux:API is installed from F-Droid and exempt from battery optimisation."
		fi
		echo "No USB device currently listed by termux-usb -l."
	else
		echo "termux-usb -l lists:"
		printf '  %s\n' $devs
		if ask_yn "Run short read-only BootROM ping probe now? [y/N]: "; then
			set -m
			SPDHOST_BROM_TRIES=4 SPDHOST_BROM_WALL_MS=6000 SPDHOST_BROM_TRACE=1 run_session ping
			rc=$?
			set +m
			if tdir=$(spd_tmpdir); then
				probe2=$(mktemp "$tdir/spdhost-smoke-probe2.XXXXXX") || probe2=""
			fi
			if [[ -n $probe2 ]]; then
				SPDHOST_BROM_TRIES=2 SPDHOST_BROM_WALL_MS=3000 run_session ping >"$probe2" 2>&1
				if grep -qi "LIBUSB_ERROR_BUSY\|interface .* is busy" "$probe2"; then
					echo "FAIL  interface is busy on the follow-up probe"
					ok=0
				else
					echo "PASS  no busy interface on the follow-up probe"
				fi
				cat "$probe2"
				rm -f "$probe2"
			else
				echo "note  no writable temp directory (set TMPDIR); skipped follow-up busy check"
			fi
			(( rc == 0 )) || echo "note  first probe exited $rc (normal if phone did not answer hello)"
		else
			echo "Skipped."
		fi
	fi
	echo
	if (( ok )); then
		echo "Smoke test: PASS"
	else
		echo "Smoke test: FAIL — see above"
	fi
	pause
}
