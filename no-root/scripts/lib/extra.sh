# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

hex_mode_menu() {
	local cur alt
	cur=$(exec_addr_value || true)
	echo "exec_addr now: ${cur:-disabled}."
	if [[ -z ${SOC:-} ]]; then
		echo "No chip picked (option 3), so there is no stub to toggle. Nothing changed."
		echo "Pick the chip in option 3 first; hex mode only switches between that chip's two stubs."
		return 1
	fi
	echo "Chip $SOC: primary stub $EXEC_ADDR_DEFAULT, second $EXEC_ADDR_ALT."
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
		if [[ ${cur,,} == "${EXEC_ADDR_ALT,,}" ]]; then
			EXEC_ADDR=$EXEC_ADDR_DEFAULT
			save_config
			echo "Saved exec_addr $EXEC_ADDR_DEFAULT."
		fi
	fi
}

verity_menu() {
	local which vmeta mark="" tdir rc f
	echo "DANGEROUS: dm-verity — patches byte 0x7B of the AVB header's flags word (big-endian, 0x78-0x7B)."
	echo "WARNING: patched vbmeta boots only with an UNLOCKED bootloader. Originals are backed up to $DUMP_DIR/meta/."
	echo "[1] disable (verity 0)"
	echo "[2] enable (verity 1)"
	echo "[0] Back"
	read -r -p "Choice: " which
	which=$(trim_ws "${which:-}")
	case $which in
		0) echo "Back to the menu."; return 0 ;;
		1) which=0 ;;
		2) which=1 ;;
		*) echo "Unchanged. Nothing sent."; return 1 ;;
	esac
	confirm_dangerous "type dangerous to run verity $which: " || return 1
	need_loaders || return 1
	echo "spdhost asks for 'dangerous' again before patching vbmeta, then reset."
	ready || return 1
	vmeta=$(dump_meta_dir) || { echo "Cannot create $DUMP_DIR/meta for the vbmeta backup. Nothing sent."; return 1; }
	if tdir=$(spd_tmpdir 2>/dev/null); then
		mark=$(mktemp "$tdir/spdhost-verity.XXXXXX" 2>/dev/null) || mark=""
	fi
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" verity "$which" "$vmeta" reset
	rc=$?
	if [[ -n $mark ]]; then
		while IFS= read -r f; do
			[[ -s $f ]] && { echo "Original vbmeta saved: $f"; record_sha256 "$f" || true; }
		done < <(find "$vmeta" "$DUMP_DIR" -maxdepth 1 -name 'vbmeta-before-*.img' -newer "$mark" 2>/dev/null)
		rm -f "$mark"
	fi
	return "$rc"
}

frp_reset_menu() {
	local out frp_name=persist bytes has_frp=0 has_per=0 pick="" rc
	echo "DANGEROUS: Reset FRP — backs up the FRP partition, checks size, erases it, then resets."
	echo "If both frp and persist exist, you must pick which one ('getprop ro.frp.pst' or SPDHOST_FRP_PART)."
	confirm_dangerous "type dangerous to reset FRP: " || return 1
	need_loaders || return 1
	mkdir -p "$DUMP_DIR"
	load_parts_state >/dev/null 2>&1 || true
	bytes=$(parts_bytes_path 2>/dev/null) || bytes=""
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
				echo "This table has BOTH frp and persist. On the phone, 'getprop ro.frp.pst' names the right one."
				read -r -p "Which partition holds FRP? [frp/persist, anything else cancels]: " pick
				pick=$(trim_ws "${pick:-}")
				case ${pick,,} in
					frp|persist) frp_name=${pick,,} ;;
					*) echo "Cancelled; nothing sent."; return 1 ;;
				esac
			elif (( has_frp )); then
				frp_name=frp
			fi
			;;
	esac
	if [[ -n $pick || ${SPDHOST_FRP_PART:-} == frp || ${SPDHOST_FRP_PART:-} == persist ]]; then
		local -x SPDHOST_FRP_PART=$frp_name
	else
		local -x SPDHOST_FRP_PART=
	fi
	(( has_frp )) && [[ $frp_name == persist ]] &&
		echo "Note: persist is chosen although this table also has an frp row."
	out=$(dump_meta_dir)/${frp_name}-before-$(date +%Y%m%d-%H%M%S).img
	echo "Backup: $out (partition $frp_name); spdhost asks for 'dangerous' again before reading."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" frp-reset "$out" reset
	rc=$?
	if (( rc == 0 )) && [[ -s $out ]]; then
		record_sha256 "$out" || true
	fi
	return "$rc"
}

chip_uid_action() {
	need_loaders || return 1
	echo "Read-only: reading chip UID as hex."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" chip-uid "$(read_only_ending)"
}

check_part_action() {
	local name
	need_loaders || return 1
	read -r -p "Partition name (boot, boot_a, misc, ...): " name
	name=$(trim_ws "${name:-}")
	if [[ -z $name ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ ! $name =~ ^[A-Za-z0-9_]+$ ]]; then
		echo "A partition name is letters, digits and _ only." >&2
		return 1
	fi
	echo "Read-only: parts, then part-size $name."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" part-size "$name" "$(read_only_ending)"
}

erase_part_action() {
	local name
	need_loaders || return 1
	echo "erase-part clears one partition permanently (persist, splloader, all, userdata refused)."
	read -r -p "Partition name to erase: " name
	name=$(trim_ws "${name:-}")
	if [[ -z $name ]]; then
		echo "Cancelled."
		return 1
	fi
	if [[ ! $name =~ ^[A-Za-z0-9_]+$ ]]; then
		echo "A partition name is letters, digits and _ only." >&2
		return 1
	fi
	case ${name,,} in
		persist|persist_a|persist_b|splloader|splloader_bak|all|erase_all)
			echo "Refusing: spdhost never erases $name." >&2
			return 1
			;;
		userdata|userdata_a|userdata_b)
			echo "Refusing: erase-part $name leaves recovery nothing to format. Use [10] -> [1] for a factory reset." >&2
			return 1
			;;
	esac
	confirm_dangerous "type dangerous to erase $name: " || return 1
	echo "spdhost asks once more on the terminal before erasing."
	ready || return 1
	run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" \
		parts "$(parts_cache_path)" erase-part "$name" "$BOOT_AFTER"
}

pac_extract_action() {
	local bin pac mode dir e pick want out rc
	local target parent stage stamp listing n=0
	local -a picks=()
	bin=$(resolve_spdhost_bin) || { echo "spdhost binary not found (make)." >&2; return 1; }
	if ! spdhost_has_unpac; then
		echo "This spdhost has no built-in PAC reader (unpac), or is too old to say (no 'spdhost caps')." >&2
		echo "Rebuild it (make) and try again." >&2
		return 1
	fi
	pac=""
	for e in "$INPUT_DIR"/*.pac; do
		[[ -f $e ]] || continue
		pac=$e
		break
	done
	read -r -p "PAC file${pac:+ [$pac]}: " want
	want=$(trim_ws "${want:-}")
	pac=${want:-$pac}
	[[ -n $pac ]] || { echo "No .pac given and none in $INPUT_DIR." >&2; return 1; }
	[[ -f $pac ]] || { echo "No such file: $pac" >&2; return 1; }
	echo
	echo "== $pac =="
	"$bin" unpac list "$pac" || { echo "unpac list failed: not a PAC?" >&2; return 1; }
	echo
	echo "[1] Verify CRCs (check)"
	echo "[2] Extract every entry"
	echo "[3] Extract chosen entries"
	echo "[0] Back"
	read -r -p "Choice: " mode
	mode=$(trim_ws "${mode:-}")
	case $mode in
		0) echo "Back to the menu."; return ;;
		1)
			out=$("$bin" unpac check "$pac" 2>&1)
			rc=$?
			printf '%s\n' "$out"
			if [[ $out == *"(expected"* ]]; then
				echo "MISMATCH: this pac is corrupt or truncated." >&2
				return 1
			fi
			if (( rc != 0 )); then
				echo "unpac check failed (exit $rc)." >&2
				return 1
			fi
			echo "CRCs match."
			return
			;;
		2) pick= ;;
		3)
			read -r -p "Entries (space separated; * and ? work): " pick
			pick=$(trim_ws "${pick:-}")
			[[ -n $pick ]] || { echo "No entries given." >&2; return 1; }
			;;
		*) echo "Unchanged."; return ;;
	esac
	read -r -p "Output folder [$INPUT_DIR/extract]: " dir
	dir=$(trim_ws "${dir:-}")
	dir=${dir:-$INPUT_DIR/extract}
	while [[ $dir == */ && $dir != / ]]; do dir=${dir%/}; done
	if [[ -L $dir || -e $dir ]]; then
		if [[ ! -d $dir ]]; then
			echo "$dir exists and is not a folder; nothing extracted." >&2
			return 1
		fi
		if [[ ! -L $dir ]] && listing=$(ls -A -- "$dir" 2>/dev/null) && [[ -z $listing ]]; then
			target=$dir
		else
			stamp=$(date +%Y%m%d-%H%M%S)
			target=$dir/pac-extract-$stamp
			while [[ -e $target || -L $target ]]; do
				n=$((n + 1))
				target=$dir/pac-extract-$stamp-$n
			done
		fi
	else
		target=$dir
	fi
	parent=$(dirname -- "$target")
	[[ -d $parent ]] || mkdir -p -- "$parent" || { echo "Cannot create $parent." >&2; return 1; }
	stage=$(mktemp -d "$parent/.spdhost-pac.XXXXXX") || { echo "Cannot create staging folder in $parent." >&2; return 1; }
	[[ -n $pick ]] && read -ra picks <<< "$pick"
	if "$bin" unpac -d "$stage" extract "$pac" "${picks[@]}"; then
		if [[ -d $target && ! -L $target ]]; then
			rmdir -- "$target" 2>/dev/null || {
				echo "$target is no longer empty; entries are in $stage." >&2
				return 1
			}
		fi
		if [[ -e $target || -L $target ]] || ! mv -- "$stage" "$target"; then
			echo "Extracted, but could not rename $stage to $target." >&2
			return 1
		fi
		[[ $target == "$dir" ]] || echo "$dir already has files; nothing in it was touched."
		echo "Extracted into $target (flash from menu [6] or move into $INPUT_DIR)."
	else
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
	echo "[4] DANGEROUS: verity (vbmeta byte 0x7B)"
	echo "[5] DANGEROUS: reset FRP (backup frp or persist, then erase it)"
	echo "[6] Reboot recovery"
	echo "[7] Reboot fastbootd (Android 10+ recovery)"
	echo "[8] DANGEROUS: unlock bootloader (erases splloader until last step)"
	if [[ -n ${SOC:-} ]]; then
		echo "[9] Hex mode (exec_addr $EXEC_ADDR_DEFAULT / $EXEC_ADDR_ALT)"
	else
		echo "[9] Hex mode (pick a chip in [3] first)"
	fi
	echo "[10] Boot mode after flash / restore (now: $BOOT_AFTER)"
	echo "[11] Read chip UID (read-only)"
	echo "[12] Check one partition's live size (read-only)"
	echo "[13] DANGEROUS: erase one partition"
	echo "[14] Build slot a/b misc image from a dump (offline)"
	echo "[15] Storage folders: shared storage (/sdcard) or package"
	echo "[16] Extract a PAC firmware (offline)"
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		0) echo "Back to the menu."; return ;;
		1) wipe_userdata_action ;;
		2) set_slot_menu ;;
		3)
			need_loaders || return
			if confirm_action "type yes to power off: "; then
				ready || return
				if ! run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" power-off; then
					echo "The power-off command failed. The phone is still in download mode; unplug it."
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
		*) echo "Unchanged."; return ;;
	esac
}
