# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

hex_mode_menu() {
	local cur alt
	cur=$(exec_addr_value || true)
	echo "exec_addr now: ${cur:-disabled}."
	# G3: the two stubs belong to a chip. With none picked (manual loaders,
	# "[4] another chip: no exec stub") EXEC_ADDR_DEFAULT/ALT are still the
	# ums9230 globals, and toggling would save ums9230's BootROM stub for
	# whatever phone this is. Nothing is changed or saved.
	if [[ -z ${SOC:-} ]]; then
		echo "No chip picked (option 3), so there is no stub to toggle. Nothing changed."
		echo "Pick the chip in option 3 first; hex mode only switches between that chip's two stubs."
		return 1
	fi
	echo "Chip $SOC: primary stub $EXEC_ADDR_DEFAULT, second $EXEC_ADDR_ALT."
	echo "The second file is custom_exec_no_verify_$(printf '%x' "$((EXEC_ADDR_ALT))").bin."
	if exec_stub_present "$EXEC_ADDR_ALT"; then
		alt=$EXEC_ADDR_ALT
		if [[ ${cur,,} == "${alt,,}" ]]; then
			EXEC_ADDR=$EXEC_ADDR_DEFAULT
		else
			EXEC_ADDR=$alt
		fi
		save_config
		echo "exec_addr is now $(exec_addr_value)."
	else
		echo "Second stub is not on disk. Staying on $EXEC_ADDR_DEFAULT."
		# A saved alt address with no stub would fail every later session.
		if [[ ${cur,,} == "${EXEC_ADDR_ALT,,}" ]]; then
			EXEC_ADDR=$EXEC_ADDR_DEFAULT
			save_config
			echo "Saved exec_addr $EXEC_ADDR_DEFAULT."
		fi
	fi
}

verity_menu() {
	local which
	echo "DANGEROUS: dm-verity, the same byte spd_dump writes."
	echo "Offset 0x7B is the low byte of the AVB header's flags word (big-endian, 0x78-0x7B):"
	echo "bit0 = hashtree (dm-verity) disabled, bit1 = verification disabled."
	echo "verity 0 writes 0x01 at 0x7B of vbmeta (the active slot name): dm-verity off."
	echo "verity 1 writes 0x00 at 0x7B of vbmeta, vbmeta_system, vbmeta_vendor,"
	echo "vbmeta_system_ext, vbmeta_product, and vbmeta_odm. A missing name is skipped."
	echo "WARNING: the flags are inside the signed vbmeta header. A patched vbmeta boots"
	echo "only with an UNLOCKED bootloader; on a locked one the phone refuses to boot"
	echo "until verity 1 (or the saved original) is written back."
	echo "Each partition must start with the AVB0 magic or it is not touched. The original"
	echo "is saved to $DUMP_DIR/meta/vbmeta-before-<name>-<time>.img (sha256 in SHA256SUMS)"
	echo "before the whole partition is rewritten. Over 64MB is refused."
	echo "[1] disable (verity 0)"
	echo "[2] enable (verity 1)"
	echo "[0] Back"
	read -r -p "Choice: " which
	case $which in
		0) echo "Back to the menu."; return 0 ;;
		1) which=0 ;;
		2) which=1 ;;
		*) echo "Unchanged. Nothing sent."; return 1 ;;
	esac
	continue_choice "verity $which" || return
	if ! confirm_dangerous "type dangerous to run verity $which: "; then
		return 1
	fi
	need_loaders || return 1
	echo "spdhost asks for the word dangerous again before it patches vbmeta."
	echo "Then: reset."
	ready || return 1
	local vmeta mark rc f
	vmeta=$(dump_meta_dir) || { echo "Cannot create $DUMP_DIR/meta for the vbmeta backup. Nothing sent."; return 1; }
	mark=$(mktemp "$(spd_tmpdir)/spdhost-verity.XXXXXX") || mark=
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" verity "$which" "$vmeta" reset
	rc=$?
	# V1: every original this session saved gets a SHA256SUMS line, whether or
	# not the write after it went through. Look in meta/ (new) and DUMP_DIR (legacy).
	if [[ -n $mark ]]; then
		while IFS= read -r f; do
			[[ -s $f ]] && { echo "Original vbmeta saved: $f"; record_sha256 "$f" || true; }
		done < <(find "$vmeta" "$DUMP_DIR" -maxdepth 1 -name 'vbmeta-before-*.img' -newer "$mark" 2>/dev/null)
		rm -f "$mark"
	fi
	return $rc
}

frp_reset_menu() {
	local out
	echo "DANGEROUS: Reset FRP."
	echo "Reads the whole FRP partition into a backup file, checks that file's size, then"
	echo "erases that partition, then reset. A table with only one of frp / persist uses"
	echo "that one. When it has BOTH, you are asked which one (no default): answer what"
	echo "'getprop ro.frp.pst' names on the phone (SPDHOST_FRP_PART=frp|persist skips the"
	echo "question). spdhost refuses a table with both when neither is given."
	echo "spdhost names the one it picked before it asks you to confirm."
	echo "A failed or short read does not erase. Factory reset still does not erase persist."
	echo "erase-part persist stays refused."
	echo "A persist image over 512MB is refused."
	if ! confirm_dangerous "type dangerous to reset FRP: "; then
		return 1
	fi
	need_loaders || return 1
	mkdir -p "$DUMP_DIR"
	# N3/C7: name the backup after the partition that will be erased. With
	# both frp and persist in the table and no SPDHOST_FRP_PART, ask (no
	# default) and hand the answer to spdhost, which refuses that case too.
	local frp_name=persist bytes has_frp=0 has_per=0 pick=
	bytes=$(parts_bytes_path 2>/dev/null) || bytes=
	if [[ -s ${bytes:-} ]]; then
		grep -qE '^frp(_[ab])?[[:space:]]' "$bytes" && has_frp=1
		grep -qE '^persist(_[ab])?[[:space:]]' "$bytes" && has_per=1
	fi
	case ${SPDHOST_FRP_PART:-} in
		frp|persist) frp_name=$SPDHOST_FRP_PART ;;
		*)
			if [[ -n ${SPDHOST_FRP_PART:-} ]]; then
				echo "SPDHOST_FRP_PART=$SPDHOST_FRP_PART is not frp or persist; ignoring it."
			fi
			if (( has_frp && has_per )); then
				echo "This table has BOTH frp and persist. Which one holds FRP is phone-specific;"
				echo "erasing the wrong one loses persist's keys/calibration (a backup is kept) and"
				echo "does not reset FRP. On the phone, 'getprop ro.frp.pst' names it."
				read -r -p "Which partition holds FRP? [frp/persist, anything else cancels]: " pick
				while [[ ${pick:-} == *[$' \t\r\n'] ]]; do pick=${pick%?}; done
				case ${pick,,} in
					frp|persist) frp_name=${pick,,} ;;
					*) echo "Cancelled; nothing sent."; return 1 ;;
				esac
			elif (( has_frp )); then
				frp_name=frp
			fi
			;;
	esac
	# Only an explicit choice (env or the answer above) is handed on; a
	# single-row table is spdhost's own call against the LIVE table.
	if [[ -n $pick || ${SPDHOST_FRP_PART:-} == frp || ${SPDHOST_FRP_PART:-} == persist ]]; then
		local -x SPDHOST_FRP_PART=$frp_name
	else
		local -x SPDHOST_FRP_PART=
	fi
	(( has_frp )) && [[ $frp_name == persist ]] &&
		echo "Note: persist is chosen although this table also has an frp row."
	out=$(dump_meta_dir)/${frp_name}-before-$(date +%Y%m%d-%H%M%S).img
	echo "Backup: $out (partition $frp_name)"
	echo "spdhost asks for the word dangerous again before the read."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" frp-reset "$out" reset
	local rc=$?
	# spdhost only erases persist after the read comes back whole, so a nonzero
	# exit means the backup is untrustworthy. A good one gets a SHA256SUMS line
	# like every other read in this menu.
	if (( rc == 0 )) && [[ -s $out ]]; then
		record_sha256 "$out" || true
	fi
	return $rc
}

# spd_dump chip_uid, read-only: the BSL answer printed as hex. No write, no
# erase, no reboot, so no typed confirm is needed -- but the loaders still have
# to come up, which is the only reason this needs a phone in download mode.
# Not in the release menu (it never calls chip_uid); spdhost has had the command
# since the first build, so the menu surfaces it here.
chip_uid_action() {
	need_loaders || return 1
	echo "Read-only: spdhost asks the BootROM/FDL for the chip UID."
	echo "spd_dump prints it as a string; this prints the bytes as hex."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" chip-uid "$(read_only_ending)"
}

# Read-only: one session that refreshes the table and prints the byte size
# spdhost resolves for one name (the same table a dump or a write uses). It is
# the way to confirm the cached table still matches the phone after a
# repartition. part-size, not check-part: spd_dump's check_part prints 0/1
# ("Checks if the specified partition exists"), and the byte count is its
# separate size_part / part_size command.
check_part_action() {
	local name
	need_loaders || return 1
	read -r -p "Partition name (boot, boot_a, misc, ...): " name
	if [[ -z ${name:-} ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ ! $name =~ ^[A-Za-z0-9_]+$ ]]; then
		echo "A partition name is letters, digits and _ only." >&2
		return 1
	fi
	echo "Read-only: parts, then part-size $name. Nothing is written."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" part-size "$name" "$(read_only_ending)"
}

# erase-part clears one partition. persist, splloader, splloader_bak and all
# are refused in spdhost itself (that guard is in C and stays there, so it also
# holds for a hand-typed spdhost-usb command); everything else is real data
# loss, so it needs the typed word and the menu still passes no --yes --
# spdhost asks on the terminal as well.
erase_part_action() {
	local name
	need_loaders || return 1
	echo "erase-part clears one partition on the phone. It cannot be undone."
	echo "spdhost refuses: persist, persist_a, persist_b, splloader, splloader_bak, all."
	echo "A name without _a/_b is resolved like spd_dump: boot erases boot_a on a slot-a phone."
	echo "userdata is refused here: erasing it directly leaves recovery nothing to format."
	echo "For a factory reset use [10] -> [1] (wipe BCB via recovery)."
	read -r -p "Partition name to erase: " name
	if [[ -z ${name:-} ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ ! $name =~ ^[A-Za-z0-9_]+$ ]]; then
		echo "A partition name is letters, digits and _ only." >&2
		return 1
	fi
	# Refused in spdhost too; saying it here first means not asking anyone to
	# type "dangerous" for something that would be refused anyway.
	case $name in
		persist|persist_a|persist_b|splloader|splloader_bak|all|erase_all)
			echo "Refusing: spdhost never erases $name." >&2
			return 1
			;;
	esac
	case $name in
		userdata|userdata_a|userdata_b)
			echo "Refusing: erase-part $name leaves recovery nothing to format. Use [10] -> [1] for a factory reset." >&2
			return 1
			;;
	esac
	if ! confirm_dangerous "type dangerous to erase $name: "; then
		return 1
	fi
	echo "spdhost asks once more on the terminal before it erases."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" erase-part "$name" "$BOOT_AFTER"
}

# Offline: list, verify, and extract a PAC firmware. The release ships
# extrac.sh plus an x86-64 pacextractor, which only runs on a PC; this is the
# same job built into spdhost, so it also works on the phone. Nothing is sent
# over USB and no phone is needed.
pac_extract_action() {
	local bin pac mode dir e pick want out rc
	bin=$(resolve_spdhost_bin) || { echo "spdhost binary not found (make)." >&2; return 1; }
	if ! spdhost_has_unpac; then
		echo "This spdhost has no built-in PAC reader (unpac), or is too old to say (no 'spdhost caps')." >&2
		echo "Rebuild it (make), or use the release's extrac.sh on a PC." >&2
		return 1
	fi
	# The usual case is one .pac in the flash folder: offer it as the default.
	pac=""
	for e in "$INPUT_DIR"/*.pac; do
		[[ -f $e ]] || continue
		pac=$e
		break
	done
	read -r -p "PAC file${pac:+ [$pac]}: " want
	pac=${want:-$pac}
	[[ -n $pac ]] || { echo "No .pac given and none in $INPUT_DIR." >&2; return 1; }
	[[ -f $pac ]] || { echo "No such file: $pac" >&2; return 1; }
	echo
	echo "== $pac =="
	"$bin" unpac list "$pac" || { echo "unpac list failed: not a PAC?" >&2; return 1; }
	echo
	echo "[1] Verify the CRCs (check) - do this first; extract does not check"
	echo "[2] Extract every entry"
	echo "[3] Extract chosen entries"
	echo "[0] Back"
	read -r -p "Choice: " mode
	case ${mode:-} in
		0) echo "Back to the menu."; return ;;
		1)
			out=$("$bin" unpac check "$pac" 2>&1)
			rc=$?
			printf '%s\n' "$out"
			if (( rc != 0 )); then
				echo "unpac check failed (exit $rc)." >&2
				return 1
			fi
			# The exit status is the vendor's, and it is 0 even when the
			# stored CRC and the computed one differ, so the text is what
			# reports a bad pac. Saying so here is the whole point of
			# offering check: a silent 0 would read as "verified".
			if [[ $out == *"(expected"* ]]; then
				echo "MISMATCH: this pac is corrupt or truncated." >&2
				return 1
			fi
			echo "CRCs match."
			return
			;;
		2) pick= ;;
		3)
			read -r -p "Entries (space separated; * and ? work): " pick
			[[ -n ${pick:-} ]] || { echo "No entries given." >&2; return 1; }
			;;
		*) echo "Unchanged."; return ;;
	esac
	read -r -p "Output folder [$INPUT_DIR/extract]: " dir
	dir=${dir:-$INPUT_DIR/extract}
	# C1 (audit6): never delete or replace a folder the user named. The old
	# B1-6 code ran `rm -rf "$dir"` before the rename, so typing the flash
	# folder (or ~, or .) wiped every dump in it. Now:
	#   - $dir missing         -> extract into $dir (created at the end)
	#   - $dir an empty folder -> extract into $dir (rmdir, which only ever
	#                             removes an EMPTY folder, then rename)
	#   - anything else that is a folder (files in it, a symlink to a
	#     folder, a path with ..) -> extract into a NEW subfolder of it
	#   - a file / dangling link -> refuse
	# The staging folder is a sibling of the target, so the final rename is
	# on the same filesystem (no 2x space for a multi-GB pac) and a failed
	# extract never leaves a mix of old and new images.
	local target parent stage stamp listing n=0
	while [[ $dir == */ && $dir != / ]]; do dir=${dir%/}; done
	if [[ -L $dir || -e $dir ]]; then
		if [[ ! -d $dir ]]; then
			echo "$dir exists and is not a folder; nothing extracted." >&2
			return 1
		fi
		# An unreadable folder counts as non-empty (ls fails).
		if [[ ! -L $dir ]] && listing=$(ls -A -- "$dir" 2>/dev/null) && [[ -z $listing ]]; then
			target=$dir
		else
			stamp=$(date +%Y%m%d-%H%M%S)
			target=$dir/pac-extract-$stamp
			while [[ -e $target || -L $target ]]; do
				n=$((n + 1)); target=$dir/pac-extract-$stamp-$n
			done
		fi
	else
		target=$dir
	fi
	parent=$(dirname -- "$target")
	[[ -d $parent ]] || mkdir -p -- "$parent" || {
		echo "Cannot create $parent." >&2; return 1
	}
	stage=$(mktemp -d "$parent/.spdhost-pac.XXXXXX") || {
		echo "Cannot create a staging folder in $parent." >&2; return 1
	}
	local -a picks=()
	[[ -n $pick ]] && read -ra picks <<< "$pick"
	if "$bin" unpac -d "$stage" extract "$pac" "${picks[@]}"; then
		# Only an EMPTY target folder is ever removed, and only with rmdir.
		if [[ -d $target && ! -L $target ]]; then
			rmdir -- "$target" 2>/dev/null || {
				echo "$target is no longer empty; the entries are in $stage." >&2
				return 1
			}
		fi
		if [[ -e $target || -L $target ]] || ! mv -- "$stage" "$target"; then
			echo "Extracted, but could not rename $stage to $target." >&2
			return 1
		fi
		[[ $target == "$dir" ]] || echo "$dir already has files; nothing in it was touched."
		echo "Extracted into $target"
		echo "Flash one from menu [6], or move it into $INPUT_DIR."
	else
		# $stage is the mktemp folder made above, never a user path.
		rm -rf -- "$stage"
		echo "unpac extract failed; $dir was left unchanged (no partial mix)." >&2
		return 1
	fi
}

extra_menu() {
	local choice
	echo "Extra"
	echo "[1] Factory reset (recovery wipe BCB; does not erase persist)"
	echo "[2] Set active slot (a/b)"
	echo "[3] Power off"
	echo "[4] DANGEROUS: verity (vbmeta byte 0x7B; type the word dangerous)"
	echo "[5] DANGEROUS: reset FRP (backup frp or persist, then erase it)"
	echo "[6] Reboot recovery"
	echo "[7] Reboot fastbootd (Android 10+ recovery)"
	echo "[8] DANGEROUS: unlock bootloader (erases splloader until the last step)"
	echo "[9] Hex mode (exec_addr $EXEC_ADDR_DEFAULT / $EXEC_ADDR_ALT)"
	echo "[10] Boot mode after flash / restore (now: $BOOT_AFTER)"
	echo "[11] Read the chip UID (read-only; spd_dump's chip_uid)"
	echo "[12] Check one partition's live size (read-only)"
	echo "[13] DANGEROUS: erase one partition (type the word dangerous)"
	echo "[14] Build a slot a/b misc image from a dump (offline, no phone)"
	echo "[15] Storage folders: shared storage (/sdcard) or the package"
	echo "[16] Extract a PAC firmware (offline, no phone)"
	echo "[0] Back"
	read -r -p "Choice: " choice
	case $choice in
		0) echo "Back to the menu."; return ;;
		1) continue_choice "factory reset" || return ;;
		2) continue_choice "set the active slot" || return ;;
		3) continue_choice "power off" || return ;;
		4) continue_choice "verity" || return ;;
		5) continue_choice "FRP reset" || return ;;
		6) continue_choice "reboot to recovery" || return ;;
		7) continue_choice "reboot to fastbootd" || return ;;
		8) continue_choice "unlock the bootloader" || return ;;
		9) continue_choice "hex mode" || return ;;
		10) continue_choice "boot mode after flash / restore" || return ;;
		11) continue_choice "read the chip UID" || return ;;
		12) continue_choice "check a partition's live size" || return ;;
		13) continue_choice "erase a partition" || return ;;
		14) continue_choice "build a slot image" || return ;;
		15) continue_choice "storage folders" || return ;;
		16) continue_choice "extract a PAC" || return ;;
		*) echo "Unchanged."; return ;;
	esac
	case $choice in
		1) wipe_userdata_action ;;
		2) set_slot_menu ;;
		3)
			need_loaders || return
			if confirm_action "type yes to power off: "; then
				ready || return
				if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" power-off; then
					echo "The power-off command failed. The phone is still in download mode"
					echo "and its battery is still draining; unplug it to leave that state."
				fi
			fi
			;;
		4) verity_menu ;;
		5) frp_reset_menu ;;
		6)
			need_loaders || return
			if confirm_reboot_cmd reboot-recovery; then
				guarded_misc_session reboot-recovery reboot-recovery
			fi
			;;
		7)
			need_loaders || return
			if confirm_reboot_cmd reboot-fastboot; then
				guarded_misc_session reboot-fastboot reboot-fastboot
			fi
			;;
		8) unlock_bootloader_menu ;;
		9) hex_mode_menu ;;
		10) boot_after_menu ;;
		11) chip_uid_action ;;
		12) check_part_action ;;
		13) erase_part_action ;;
		14) pack_slot_action ;;
		15) storage_switch_menu ;;
		16) pac_extract_action ;;
	esac
}
