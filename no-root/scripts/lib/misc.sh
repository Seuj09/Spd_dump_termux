# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Shipped BCB images under no-root/misc/ (phone data, not host ISA / not FDL).
find_misc_dir() {
	local script_dir here d
	script_dir=$(cd "$(dirname "$0")" && pwd)
	here=$(pwd)
	for d in \
		"$script_dir/../misc" \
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

# Misc write guarded in ONE session: parts (live misc size) + misc-backup
# backup/misc-before-<ts>.img (spdhost reads all of misc, writes the file,
# reads the file back; any failure ends the session BEFORE the write) + the
# write command (spdhost reads misc back and compares: written bytes equal,
# rest unchanged; mismatch -> no reset) + reset. Then the menu re-checks the
# backup size against the table and records its sha256 in SHA256SUMS.
# No --yes: the caller already took a typed "yes" (MISC_CONFIRM_TOKEN =
# sha256 of the bytes to write); it is passed once as --confirm-token and
# cleared, so it authorizes exactly this one misc write.
# P0-8: when spdhost advertises cap=ops-misc, a reboot-recovery/-fastboot or
# set-active session runs `ops misc-reboot` / `ops set-active` instead: the
# core picks DUMP_DIR/meta/misc-before-<time>.img, records it in
# meta/SHA256SUMS before the write and applies the keep rule itself (a backup
# that read back OK is never removed). The menu only reports. Other misc
# writes (restore, wipe, slot image) and an older spdhost keep the path below.
MISC_EXPECT_SHA=""
# guarded_misc_ops_argv KIND-ARGV...: prints the ops argv (one per line) for
# a misc op the core can run, or nothing.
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
				return 0 # a shape the core op does not take: the older path
			fi
			;;
		*) return 0 ;;
	esac
	printf '%s\n' "${o[@]}"
}

guarded_misc_session() {
	local kind=$1 ts backup raw rc want sz tok=$MISC_CONFIRM_TOKEN expect=$MISC_EXPECT_SHA
	local -a backup_cmd ops_argv=()
	local mbytes bstate brel line
	shift
	# MISC_EXPECT_SHA (one-shot, like the token): the sha256 misc had when the
	# caller read it in an EARLIER session. The backup then becomes
	# misc-backup-expect, and spdhost stops before the write if misc has
	# changed since -- the write is built from that earlier read.
	MISC_EXPECT_SHA=
	# The caller's last command is what ends the session (reset, power-off).
	# One --confirm-token authorizes exactly ONE misc write, so a caller must
	# never put a second misc-writing command (reboot-recovery, reboot-fastboot,
	# another write-part misc) behind this one: spdhost refuses it and exits.
	local ending=reset st verify endres
	if (( $# > 0 )); then ending=${!#}; fi
	case $ending in
		recovery) ending="reset into recovery" ;;
		fastboot) ending="reset into fastbootd" ;;
		reboot-recovery) ending="reset into recovery" ;;
		reboot-fastboot) ending="reset into fastbootd" ;;
	esac
	MISC_CONFIRM_TOKEN=
	if [[ ! $tok =~ ^[0-9a-f]{64}$ ]]; then
		echo "menu: not confirmed ($kind: no confirm token); nothing written" >&2
		return 1
	fi
	ts=$(date +%Y%m%d-%H%M%S)
	mkdir -p "$DUMP_DIR"
	if [[ -n $expect && ! $expect =~ ^[0-9a-f]{64}$ ]]; then
		echo "menu: bad expected misc sha256 for $kind; nothing written" >&2
		return 1
	fi
	if spdhost_has_cap ops-misc; then
		while IFS= read -r line; do ops_argv+=("$line"); done < <(guarded_misc_ops_argv "$@")
	fi
	raw=$(parts_cache_path)
	if (( ${#ops_argv[@]} )); then
		backup=
		echo "misc will be backed up to $DUMP_DIR/meta/misc-before-<time>.img first; the write is skipped if that fails."
		[[ -n $expect ]] && ops_argv=("${ops_argv[@]:0:4}" --expect "$expect" "${ops_argv[@]:4}")
		set -- "${ops_argv[@]}"
		backup_cmd=()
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
	# spdhost appends misc-verify=... and reset=/power-off=... here, so the
	# two results are reported apart (H1): a lost reset ack after a verified
	# misc is not a failed misc write, and a verified misc is not a reset.
	st=$(mktemp "$(spd_tmpdir 2>/dev/null || echo /tmp)/spdhost-status.XXXXXX" 2>/dev/null) || st=
	local -x SPDHOST_STATUS_FILE=$st
	run_session "--confirm-token=$tok" fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$raw" "${backup_cmd[@]}" "$@"
	rc=$?
	verify=$( [[ -n $st ]] && awk -F= '$1 == "misc-verify" { v = $2 } END { print v }' "$st" 2>/dev/null)
	# C10: the byte count spdhost's misc-backup actually read (a probe on an
	# unverified table, not the cached row). Older spdhost: the table row.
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
		# The core sized, verified, recorded and kept (or removed) the backup.
		backup=${brel:+$DUMP_DIR/$brel}
		case $bstate in
			kept)
				echo "misc backup: $backup (recorded in meta/SHA256SUMS; kept)"
				echo "To restore misc later (typed confirm, no --yes):"
				echo "  bash scripts/spdhost-usb fdl <fdl1> $FDL1_ADDR fdl <fdl2> $FDL2_ADDR write-part misc $backup reset"
				echo "  (or menu [2] -> [6] restore misc from a backup)"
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
			echo "To restore misc later (typed confirm, no --yes):"
			echo "  bash scripts/spdhost-usb fdl <fdl1> $FDL1_ADDR fdl <fdl2> $FDL2_ADDR write-part misc $backup reset"
			echo "  (or menu [2] -> [6] restore misc from a backup)"
		elif (( rc == 0 )); then
			echo "backup size $sz differs from the table ($want bytes). spdhost exited 0, so the write did happen. Backup kept: $backup" >&2
		elif [[ -n $verify ]]; then
			# C10: the misc write was reached (verified, failed or partial), so
			# this file may be the only copy of the old misc. Never delete it.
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
			echo "If spdhost said 'misc CHANGED since it was read', nothing was written: misc"
			echo "changed between the read session and this one. Run this option again."
		fi
		if [[ $verify == ok ]]; then
			echo "$kind: misc WAS written and verified; only the $ending did not complete (exit $rc)."
			echo "Hold power (or unplug the battery/USB) to restart; misc already holds the change."
		else
			echo "$kind FAILED (exit $rc). Read the spdhost lines above: no $ending happens after a failed backup or a misc read-back mismatch."
		fi
	else
		echo "$kind: misc written, read back and verified, then $ending."
	fi
	return "$rc"
}

# Read the whole misc partition into MISC_LIVE_IMAGE (a private temp file).
# Read-only: the session runs `parts` (misc size) and `misc-backup` (read +
# read-back check) and nothing else, so there is no write, no confirm token.
# Returns 1 and leaves no file behind on failure.
#
# Sets a global instead of printing the path because run_session writes the
# command line and its output to stdout: a $(...) caller would capture all of
# that, not just the path.
#
# The file lands in the temp dir, NOT in DUMP_DIR: write-parts restores every
# NAME.img it finds there, so a live misc image in DUMP_DIR could be written
# back by a later restore.
MISC_LIVE_IMAGE=""
read_misc_image() {
	local dir img rc
	MISC_LIVE_IMAGE=
	dir=$(spd_tmpdir) || { echo "no writable temp directory (set TMPDIR)" >&2; return 1; }
	img=$(mktemp "$dir/spdhost-misc-live.XXXXXX") || return 1
	ready || { rm -f "$img"; return 1; }
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" misc-backup "$img" "$(read_only_ending)"
	rc=$?
	if (( rc != 0 )) || [[ ! -s $img ]]; then
		echo "reading misc failed (exit $rc); nothing written." >&2
		rm -f "$img"
		return 1
	fi
	MISC_LIVE_IMAGE=$img
	return 0
}

restore_misc_menu() {
	local f reply
	local -a list=()
	mapfile -t list < <(ls -1t "$(dump_meta_dir)"/misc-before-*.img "$DUMP_DIR"/misc-before-*.img 2>/dev/null)
	if (( ${#list[@]} == 0 )); then
		echo "No $DUMP_DIR/misc-before-*.img backups."
		return 1
	fi
	echo "misc backups (newest first):"
	local i
	for i in "${!list[@]}"; do
		echo "  [$((i + 1))] ${list[i]}  $(stat -c %s "${list[i]}") bytes"
	done
	read -r -p "Restore which? [1]: " reply
	reply=${reply:-1}
	[[ $reply =~ ^[0-9]+$ ]] && (( 10#$reply >= 1 && 10#$reply <= ${#list[@]} )) || { echo "Unchanged."; return 1; }
	f=${list[10#$reply - 1]}
	local sumkey=$f sums sums_abs match_line
	[[ $sumkey == "$DUMP_DIR"/* ]] && sumkey=${sumkey#"$DUMP_DIR"/}
	sums=$(dump_meta_file SHA256SUMS read)
	match_line=""
	if [[ -f $sums ]]; then
		sums_abs=$(cd "$(dirname "$sums")" && printf '%s/%s' "$(pwd)" "$(basename "$sums")")
		match_line=$(awk -v k1="$sumkey" -v k2="${f##*/}" '{
			n = $0; sub(/^[0-9a-f]+  /, "", n);
			if (n == k1 || n == k2) { print; exit }
		}' "$sums_abs")
	fi
	if [[ -n $match_line ]]; then
		( cd "$DUMP_DIR" && printf '%s\n' "$match_line" | sha256sum -c --quiet ) || { echo "sha256 mismatch for $f; refusing." >&2; return 1; }
		echo "sha256 OK (SHA256SUMS)"
	else
		echo "note: $f has no SHA256SUMS line"
	fi
	confirm_misc_write "restore $(basename "$f")" "$f" || return 1
	guarded_misc_session "restore misc" write-part misc "$f" reset
}

# Factory reset is the recovery wipe BCB only. It does not erase persist.
# Shared by reboot menu [5] and extra [1]. Returns 1 without pausing.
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
	if ! confirm_wipe_userdata "$misc"; then
		return 1
	fi
	# No --yes: token = sha256 of misc-wipe.bin, checked by spdhost.
	guarded_misc_session wipe-userdata write-part misc "$misc" reset
}

reboot_mode() {
	local choice
	need_loaders || return
	cls
	echo "Reboot mode"
	echo "[1] system"
	echo "[2] recovery"
	echo "[3] fastbootd (needs an Android 10+ recovery)"
	echo "[4] power off"
	echo "[5] wipe userdata (via recovery BCB; destructive)"
	echo "[6] restore misc from a backup (backup/misc-before-*.img)"
	echo "misc writes ([2],[3],[5],[6]) back up misc first and verify it after."
	echo "[0] Back"
	read -r -p "Choice: " choice
	case $choice in
		0) echo "Back to the menu."; pause; return ;;
		1|2|3|4|5|6) ;;
		*) echo "Unchanged."; pause; return ;;
	esac
	case $choice in
		1) continue_choice "reboot to system" || { pause; return; } ;;
		2) continue_choice "reboot to recovery" || { pause; return; } ;;
		3) continue_choice "reboot to fastbootd" || { pause; return; } ;;
		4) continue_choice "power off" || { pause; return; } ;;
		5) continue_choice "wipe userdata" || { pause; return; } ;;
		6) continue_choice "restore misc from a backup" || { pause; return; } ;;
	esac
	case $choice in
		1)
			echo "Normal reset after the loaders."
			if ! confirm_action "type yes to reboot to system: "; then
				pause
				return
			fi
			ready || { pause; return; }
			# An unchecked reset reads as success: the user unplugs a phone
			# that is still sitting in download mode.
			if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" reset; then
				echo "The reset command failed. The phone is still in download mode."
				echo "Unplug and re-plug it, then try again."
			fi
			;;
		2)
			echo "Writes 2048-byte recovery BCB to misc via reboot-recovery, then reset."
			if ! confirm_reboot_cmd reboot-recovery; then
				pause
				return
			fi
			# No --yes: the typed confirm above sets the scoped --confirm-token.
			guarded_misc_session reboot-recovery reboot-recovery
			;;
		3)
			echo "Writes 2048-byte fastbootd BCB to misc via reboot-fastboot, then reset."
			if ! confirm_reboot_cmd reboot-fastboot; then
				pause
				return
			fi
			guarded_misc_session reboot-fastboot reboot-fastboot
			;;
		4)
			echo "Power off. The target stays off."
			if ! confirm_action "type yes to power off: "; then
				pause
				return
			fi
			ready || { pause; return; }
			if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" power-off; then
				echo "The power-off command failed. The phone is still in download mode"
				echo "and its battery is still draining; unplug it to leave that state."
			fi
			;;
		5)
			wipe_userdata_action || { pause; return; }
			;;
		6)
			restore_misc_menu
			;;
	esac
	pause
}

# The --confirm-token for `set-active`: spdhost hashes the PATCH, not the misc
# image -- the line "spdhost-set-active <a|b> <BCB sha256|none>\n" -- because
# the image around the patch is whatever misc holds when the write session
# reads it. WHICH a|b, ENDING the BOOT_AFTER value.
set_active_token() {
	local which=$1 ending=$2 bcb=none
	case $ending in
		reboot-recovery|reboot-fastboot) bcb=$(misc_bcb_sha256 "$ending") ;;
	esac
	printf 'spdhost-set-active %s %s\n' "$which" "$bcb" | sha256sum | awk '{print $1}'
}

# H2: ONE session. spdhost reads misc, patches the slot block (and the BCB for
# a recovery/fastbootd ending), writes the whole misc, reads it back and
# resets. The old flow read misc in one session and wrote an image built from
# that read in a second one; anything that touched the slot block in between
# (the bootloader counting a try down, a fastboot boot) was either refused or,
# before the expect check, overwritten with stale bytes.
set_slot_menu() {
	local which digest ending rc
	local -a cmd
	need_loaders || return
	echo "Set the active A/B slot. spdhost reads misc, patches the 32-byte slot"
	echo "block at misc+0x800 (keeping the other slot's tries/successful), writes"
	echo "the whole misc back and reads it back -- all in one session."
	echo "Only for A/B phones (uboot_a and uboot_b in the table); spdhost refuses"
	echo "anything else before writing."
	echo "[1] slot a"
	echo "[2] slot b"
	echo "[0] Back"
	read -r -p "Choice: " which
	case $which in
		0) echo "Back to the menu."; return 0 ;;
		1) which=a ;;
		2) which=b ;;
		*) echo "Unchanged."; return 1 ;;
	esac
	continue_choice "set the active slot to $which" || return
	cmd=(set-active "$which")
	ending=reset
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
			echo "fastbootd lives in recovery and needs an Android 10+ recovery image."
			;;
		*)
			cmd+=(reset)
			;;
	esac
	if [[ $which == b ]]; then
		echo "note: slot b is often never flashed on these phones. spdhost checks"
		echo "boot_b/vbmeta_b before a recovery ending; with a 'super' partition,"
		echo "slot b's system may be empty and a normal boot on b can fail."
	fi
	digest=$(set_active_token "$which" "$BOOT_AFTER")
	echo "About to set the active slot to $which in partition 'misc' (whole misc rewritten, read back), then $ending."
	echo "confirm token (sha256 of the patch: slot $which, BCB for $BOOT_AFTER): $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	if [[ ! -t 0 ]]; then
		echo "refusing to write misc without a TTY (no silent --yes)" >&2
		return 1
	fi
	if ! menu_typed_yes "type yes to set the active slot to $which: " "$digest"; then
		return 1
	fi
	guarded_misc_session "set-active $which" "${cmd[@]}"
	rc=$?
	return "$rc"
}

boot_after_menu() {
	local choice
	echo "What to do after a flash, restore, repartition, slot change, or dump."
	echo "Same four endings as the release menu."
	echo "Recovery and fastbootd put the 2048-byte BCB into misc after the other work"
	echo "(the whole misc is rewritten and read back, so the slot at misc+0x800 stays),"
	echo "then reset. A slot change with a recovery/fastbootd ending does the slot and"
	echo "the BCB in one set-active session (one confirm token = one misc write)."
	echo "fastbootd lives in recovery: it needs an Android 10+ recovery image."
	echo "Read-only sessions end with reset/power off; with a recovery/fastbootd"
	echo "ending they power off (a read-only session writes no misc)."
	echo "Now: $BOOT_AFTER"
	echo "[1] system (reset)"
	echo "[2] recovery"
	echo "[3] fastbootd (Android 10+ recovery only)"
	echo "[4] power off"
	echo "[0] Back"
	read -r -p "Choice: " choice
	local next
	case $choice in
		0) echo "Back to the menu."; return ;;
		1) next=reset ;;
		2) next=reboot-recovery ;;
		3) next=reboot-fastboot ;;
		4) next=power-off ;;
		*) echo "Unchanged ($BOOT_AFTER)."; return ;;
	esac
	continue_choice "after flash/restore: $next" || return
	BOOT_AFTER=$next
	# Persisted like the loaders and exec_addr: the main header shows this as a
	# setting, so it must not silently revert to `reset` on the next launch.
	save_config
	echo "After flash/restore/dump: $BOOT_AFTER (saved to $CONFIG)."
}

# Offline: patch a dumped misc image so it names slot a or b. This is the same
# pack-slot that set_slot_menu hashes for its --confirm-token; here it only
# writes a file, nothing is sent and no phone is needed. The slot block is
# misc+0x800, so a 2048-byte image is not enough on its own -- use a full misc
# dump.
pack_slot_action() {
	local bin in out which
	bin=$(resolve_spdhost_bin) || { echo "spdhost binary not found (make)." >&2; return 1; }
	read -r -p "misc image [$DUMP_DIR/misc.img]: " in
	in=${in:-$DUMP_DIR/misc.img}
	if [[ ! -f $in ]]; then
		echo "No such file: $in" >&2
		return 1
	fi
	read -r -p "Slot to make active [a/b]: " which
	which=${which,,}
	case $which in
		a|b) ;;
		*) echo "Choose a or b." >&2; return 1 ;;
	esac
	# C12: the patched image is a side file, not a partition image, so it goes
	# to DUMP_DIR/meta/ (the dump root stays flashable images only).
	local mdir base
	mdir=$(dump_meta_dir) || { echo "Cannot create $DUMP_DIR/meta." >&2; return 1; }
	base=$(basename -- "$in")
	out=$mdir/${base%.img}-slot$which.img
	if ! "$bin" pack-slot "$which" "$in" "$out"; then
		echo "pack-slot failed; nothing usable was written." >&2
		rm -f "$out"
		return 1
	fi
	echo "Wrote $out: the image for slot $which, same size as $in."
	record_sha256 "$out" || true
	# [6] and [7] take a file's name as its partition name, so misc-slot$which.img
	# is skipped there as "not in the table" and the slot never changes (L1).
	# Write it here instead, through the same guarded misc session set-slot
	# uses: typed yes, --confirm-token for these exact bytes, backup first,
	# read-back after. The image is built from $in, so the write session also
	# checks that the phone's misc still IS $in (misc-backup-expect) and stops
	# before writing if it is not -- a stale dump never reverts newer misc.
	echo "Menus [6] and [7] cannot flash this file: they use the file name as the"
	echo "partition name, and 'misc-slot$which' is not a partition."
	echo "To change the slot on the phone, either write it now (below), or use"
	echo "[10] -> [2] Set active slot, which reads misc live and does the same."
	local ans digest in_sha ending=reset rc
	read -r -p "Write $out to misc on the phone now? [y/N]: " ans || ans=
	while [[ $ans == *[$' \t\r\n'] ]]; do ans=${ans%?}; done
	case $ans in
		y|Y|yes) ;;
		*) echo "Not written. The file stays at $out."; return 0 ;;
	esac
	# B2-5.1: same A/B guard as set-active. Writing a slot block into misc on a
	# non-A/B phone only corrupts the vendor area at misc+0x800.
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
	echo "About to write $(stat -c %s "$out") bytes to partition 'misc' (active slot $which), then $ending."
	echo "The phone's misc must still be exactly $in (sha256 $in_sha), or nothing is written."
	echo "misc image sha256: $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	if ! menu_typed_yes "type yes to write the slot $which image to misc: " "$digest"; then
		return 1
	fi
	MISC_EXPECT_SHA=$in_sha
	guarded_misc_session "slot $which image" write-part misc "$out" "$ending"
	rc=$?
	return "$rc"
}

# Safe, read-only self-check: build sanity, environment, this release's
# BootROM-hello behaviour, and — only if a device already answers
# `termux-usb -l` — a short, bounded, non-destructive check-baud probe.
# Never sends fdl/write-part/reboot-*/erase-part. Pass/fail summary at the end.
smoke_test() {
	local ok=1 spdhost_bin arch out rc

	cls
	echo "spdhost smoke test"
	echo "Read-only: no fdl, no partition writes, no reboot. Safe to run any time."
	echo

	echo "== Build =="
	spdhost_bin=$(resolve_spdhost_bin) || spdhost_bin=""
	if [[ -z $spdhost_bin ]]; then
		echo "FAIL  spdhost binary not found next to this tree or on PATH"
		echo "      From no-root/: make"
		ok=0
	else
		echo "spdhost binary: $spdhost_bin"
		arch=$(uname -m)
		echo "device arch: $arch"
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

	echo "== This release's BootROM-hello behaviour =="
	echo "  Per-try timeout ramps 250ms -> 3000ms over 6 tries, then holds at 3000ms"
	echo "  (SPDHOST_BROM_NO_RAMP=1 for the old flat-3000ms-every-try behaviour)."
	echo "  Wall is auto-computed to fit all SPDHOST_BROM_TRIES (default 15) unless"
	echo "  SPDHOST_BROM_WALL_MS is set explicitly."
	echo "  clear_halt on bulk IN+OUT now runs after line-state, on the BootROM-hello"
	echo "  path only (SPDHOST_NO_CLEAR_HALT=1 to disable)."
	echo "  SET_CONFIGURATION(1) on a device reading as config 0, and a zero-length"
	echo "  OUT packet after a full 512-byte write, are on by default too — they are"
	echo "  what the build that worked sends. SPDHOST_NO_SET_CONFIG=1 and"
	echo "  SPDHOST_NO_SEND_ZLP=1 turn each off for A/B testing on a hostile host."
	echo "  Ctrl-C during a hello, read-part, write-part or erase-part now stops"
	echo "  cleanly and releases the USB interface for the next run, instead of"
	echo "  leaving it claimed until a replug."
	echo

	echo "== Environment =="
	if command -v termux-usb >/dev/null 2>&1; then
		echo "PASS  termux-usb found"
	else
		echo "FAIL  termux-usb not found — install Termux:API (F-Droid, same source"
		echo "      as Termux) then: pkg install termux-api"
		ok=0
	fi
	if command -v termux-toast >/dev/null 2>&1 && command -v termux-vibrate >/dev/null 2>&1; then
		echo "PASS  termux-toast + termux-vibrate found (device-found/done/error"
		echo "      notifications on by default; SPD_USB_NOTIFY=0 to disable)"
	else
		echo "note  termux-toast/termux-vibrate not found — notifications silently"
		echo "      skipped, everything else still works"
	fi
	echo

	echo "== Live device probe (read-only) =="
	local devs="" probe_rc=0 tries=0
	if command -v termux-usb >/dev/null 2>&1; then
		# Always bounded (see bounded() above), and retried so a single slow
		# answer is not mistaken for "nothing plugged in". An empty list with
		# a clean exit is the normal "no device attached" case; a non-zero
		# exit means termux-usb never answered.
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
			echo "That is usually the Termux:API app missing, not yet opened, or"
			echo "killed by battery optimisation — see the notes at the end."
			echo
		fi
		echo "No USB device currently listed by termux-usb -l."
		echo "Connect one in BootROM mode and run this smoke test again to also"
		echo "check live detection — and, if you like, try pressing Ctrl-C partway"
		echo "through: this build stops cleanly instead of needing a replug."
	else
		echo "termux-usb -l lists:"
		printf '  %s\n' $devs
		echo "This will run 'ping' only (no fdl, no writes) with a short, bounded"
		echo "probe: 4 tries, 6s wall, trace on. You can press Ctrl-C at any point"
		echo "to test the clean-stop behaviour; the probe after it will confirm the"
		echo "interface wasn't left busy either way."
		local reply
		read -r -p "Run the probe now? [y/N] " reply
		if [[ ${reply,,} == y ]]; then
			echo "+ SPDHOST_BROM_TRIES=4 SPDHOST_BROM_WALL_MS=6000 SPDHOST_BROM_TRACE=1 ${RUNNER[*]} ping"
			# set -m: run this one foreground job under job control so it
			# gets its own process group and, on a real terminal, temporary
			# terminal ownership — the same thing interactive bash always
			# does for a foreground command. Otherwise a Ctrl-C meant for
			# the probe would also hit menu.sh's own process (they'd share
			# a process group), killing the whole script before the
			# follow-up busy-check below ever got to run.
			set -m
			SPDHOST_BROM_TRIES=4 SPDHOST_BROM_WALL_MS=6000 SPDHOST_BROM_TRACE=1 run_session ping
			rc=$?
			set +m
			echo
			echo "Second short probe, to confirm the interface isn't stuck busy"
			echo "(same outcome expected whether or not you interrupted the first one):"
			# Not a hardcoded /tmp: a stock Termux has no /tmp, so the redirect
			# used to fail, grep then failed on the missing file, and the check
			# below reported PASS having captured nothing at all. Skipping is
			# the honest answer when there is nowhere to write the output.
			local tdir probe2=
			if tdir=$(spd_tmpdir); then
				probe2=$(mktemp "$tdir/spdhost-smoke-probe2.XXXXXX") || probe2=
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
				echo "note  no writable temp directory (set TMPDIR); skipped the"
				echo "      follow-up busy check"
			fi
			(( rc == 0 )) || echo "note  first probe exited $rc — normal if the phone never answered hello"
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
