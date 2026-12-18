# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

save_config() {
	local dir tmp
	dir=$(dirname "$CONFIG")
	(
		umask 077
		tmp=$(mktemp "$dir/.spdhost-conf.XXXXXX") || exit 1
		if cat > "$tmp" << EOF
FDL1=$FDL1
FDL1_ADDR=$FDL1_ADDR
FDL2=$FDL2
FDL2_ADDR=$FDL2_ADDR
EXEC_ADDR=$EXEC_ADDR
EXEC_STUB=$EXEC_STUB
SOC=$SOC
DEVICE=$DEVICE
BOOT_AFTER=$BOOT_AFTER
STORAGE=$STORAGE_MODE
KICK_MODE=${KICK_MODE:-off}
RECONNECT_STAGE=${RECONNECT_STAGE:-off}
RAWDATA_MODE=${RAWDATA_MODE:-0}
EOF
		then
			mv -f "$tmp" "$CONFIG"
		else
			rm -f "$tmp"
			exit 1
		fi
	)
}

load_config() {
	local key val
	[[ -f $CONFIG ]] || return 0
	while IFS='=' read -r key val || [[ -n $key ]]; do
		case $key in
			FDL1|FDL2)
				[[ -n $val && -f $val ]] && printf -v "$key" '%s' "$val"
				;;
			FDL1_ADDR|FDL2_ADDR)
				[[ $val =~ ^0[xX][0-9a-fA-F]+$ ]] && printf -v "$key" '%s' "$val"
				;;
			EXEC_ADDR)
				[[ $val =~ ^(0[xX][0-9a-fA-F]+|0|off)$ ]] && EXEC_ADDR=$val
				;;
			EXEC_STUB)
				[[ -n $val ]] && EXEC_STUB=$val
				;;
			SOC)
				[[ $val =~ ^[A-Za-z0-9._-]+$ ]] && SOC=$val
				;;
			DEVICE)
				[[ $val =~ ^[A-Za-z0-9._/+-]+$ ]] && DEVICE=$val
				;;
			BOOT_AFTER)
				[[ $val =~ ^(reset|reboot-recovery|reboot-fastboot|power-off)$ ]] && BOOT_AFTER=$val
				;;
			STORAGE)
				[[ -z $STORAGE_MODE_FROM_ENV && $val =~ ^(auto|shared|package)$ ]] && STORAGE_MODE=$val
				;;
			KICK_MODE)
				case $val in
					off|kick) KICK_MODE=$val ;;
					kickto:*)
						if [[ ${val#kickto:} =~ ^[0-9]+$ ]] && (( 10#${val#kickto:} >= 0 && 10#${val#kickto:} <= 127 )); then
							KICK_MODE=$val
						fi
						;;
				esac
				;;
			RECONNECT_STAGE)
				[[ $val =~ ^(off|auto|1|2)$ ]] && RECONNECT_STAGE=$val
				;;
			RAWDATA_MODE)
				[[ $val =~ ^[012]$ ]] && RAWDATA_MODE=$val
				;;
		esac
	done < "$CONFIG"
	if [[ -n $SOC ]]; then
		soc_profile "$SOC" || true
	fi
	config_chip_check
}

CONFIG_CHIP_ERROR=""
config_chip_check() {
	local ps1 ps2 ps soc_f1 soc_f2
	CONFIG_CHIP_ERROR=""
	ps1=$(path_soc "${FDL1:-}")
	ps2=$(path_soc "${FDL2:-}")
	if [[ -n $ps1 && -n $ps2 && $ps1 != "$ps2" ]]; then
		CONFIG_CHIP_ERROR="FDL1 is ${ps1}'s and FDL2 is ${ps2}'s"
		{
			echo "config $CONFIG is inconsistent:"
			echo "  FDL1=$FDL1"
			echo "  FDL2=$FDL2"
			echo "The two loader paths name different chips (${ps1} and ${ps2}), so they are not a pair."
			echo "Refusing all sessions until that is fixed: option 3 re-picks the loaders."
		} >&2
		return 0
	fi
	ps=${ps1:-$ps2}
	if [[ -n ${SOC:-} ]]; then
		if [[ -n $ps && $ps != "$SOC" ]]; then
			CONFIG_CHIP_ERROR="SOC=$SOC but the loaders are $ps"
			{
				echo "config $CONFIG is inconsistent:"
				echo "  SOC=$SOC"
				echo "  FDL1=${FDL1:-none}"
				echo "  FDL2=${FDL2:-none}"
				echo "The loader path says these loaders are $ps's; refusing all sessions until option 3 re-picks the loaders."
			} >&2
			return 0
		fi
		soc_profile "$SOC" || return 0
	elif [[ -n $ps ]]; then
		soc_profile "$ps" || return 0
		SOC=$ps
		echo "config: no chip was set; the loader path says these are $ps's, so that is the chip now." >&2
	else
		return 0
	fi
	soc_f1=$SOC_FDL1_ADDR
	soc_f2=$SOC_FDL2_ADDR
	if [[ -n ${FDL1_ADDR:-} && ${FDL1_ADDR,,} != "${soc_f1,,}" ]]; then
		echo "config: FDL1_ADDR=$FDL1_ADDR is not $SOC's $soc_f1; using $soc_f1." >&2
		FDL1_ADDR=$soc_f1
	fi
	if [[ -n ${FDL2_ADDR:-} && ${FDL2_ADDR,,} != "${soc_f2,,}" ]]; then
		echo "config: FDL2_ADDR=$FDL2_ADDR is not $SOC's $soc_f2; using $soc_f2." >&2
		FDL2_ADDR=$soc_f2
	fi
	case ${EXEC_ADDR,,} in
		''|0|0x0|off) ;;
		*)
			if [[ ${EXEC_ADDR,,} != "${EXEC_ADDR_DEFAULT,,}" &&
			      ${EXEC_ADDR,,} != "${EXEC_ADDR_ALT,,}" ]]; then
				echo "config: EXEC_ADDR=$EXEC_ADDR is not $SOC's $EXEC_ADDR_DEFAULT; using $EXEC_ADDR_DEFAULT." >&2
				EXEC_ADDR=$EXEC_ADDR_DEFAULT
			fi
			;;
	esac
	return 0
}

find_infinix_dir() {
	local here d
	here=$(pwd)
	for d in \
		"$MENU_SCRIPT_DIR/../fdl/ums9230/infinix" \
		"$here/fdl/ums9230/infinix" \
		"$here/ums9230/infinix" \
		"$HOME/spdhost/fdl/ums9230/infinix" \
		"$HOME/Spd_dump_termux/no-root/fdl/ums9230/infinix" \
		"$HOME/spreadtrum_flash_termux/ums9230/infinix"
	do
		if [[ -f $d/fdl1-dl.bin && -f $d/fdl2-dl.bin ]]; then
			(cd "$d" && pwd)
			return 0
		fi
	done
	return 1
}

# Non-interactive opt-in for shipped Infinix UMS9230 defaults (SPDHOST_ALLOW_DEFAULT_FDL=1).
apply_ums9230_infinix_defaults() {
	local dir ps1 ps2
	if [[ -n ${FDL1:-} && -f $FDL1 && -n ${FDL1_ADDR:-} && -n ${FDL2:-} && -f $FDL2 && -n ${FDL2_ADDR:-} ]]; then
		return 0
	fi
	[[ ${SPDHOST_ALLOW_DEFAULT_FDL:-} == 1 ]] || return 0
	dir=$(find_infinix_dir) || return 0
	echo "Using shipped ums9230 Infinix FDL defaults (SPDHOST_ALLOW_DEFAULT_FDL=1)" >&2
	ps1=$(path_soc "${FDL1:-}")
	ps2=$(path_soc "${FDL2:-}")
	if [[ -n $ps1 && $ps1 != ums9230 ]] || [[ -n $ps2 && $ps2 != ums9230 ]]; then
		echo "${FDL1:-}/$FDL2 are ${ps1:-$ps2} loaders, not ums9230 ones." >&2
		echo "Use option 3 to set the loaders for your chip." >&2
		return 0
	fi
	[[ -n $FDL1 ]] || FDL1=$dir/fdl1-dl.bin
	[[ -n $FDL2 ]] || FDL2=$dir/fdl2-dl.bin
	FDL1_ADDR=$FDL1_ADDR_DEFAULT
	FDL2_ADDR=$FDL2_ADDR_DEFAULT
	if soc_profile ums9230; then
		SOC=ums9230
		DEVICE=infinix
		EXEC_ADDR=$EXEC_ADDR_DEFAULT
		EXEC_STUB=""
	fi
	CONFIG_CHIP_ERROR=""
}

wizard_apply_universal() {
	local soc=${1:-ums9230} root pair=()
	root=$(pkg_fdl_root) || { echo "No fdl/ directory next to this menu." >&2; return 1; }
	mapfile -t pair < <(shipped_fdl_pair "$root" "$soc" universal || true)
	if (( ${#pair[@]} != 2 )); then
		echo "The universal $soc loaders are missing from fdl/$soc/universal/." >&2
		return 1
	fi
	local old_fdl1=${SOC_FDL1_ADDR:-} old_fdl2=${SOC_FDL2_ADDR:-}
	local old_exec=$EXEC_ADDR_DEFAULT old_alt=$EXEC_ADDR_ALT
	soc_profile "$soc" || return 1
	if ! loaders_check_c "${pair[0]}" "$SOC_FDL1_ADDR" "${pair[1]}" "$SOC_FDL2_ADDR" "$soc" \
		"$EXEC_ADDR_DEFAULT" && [[ -n $LOADERS_CHECK_REASON ]]; then
		echo "Refusing: $LOADERS_CHECK_REASON. Nothing changed." >&2
		SOC_FDL1_ADDR=$old_fdl1 SOC_FDL2_ADDR=$old_fdl2
		EXEC_ADDR_DEFAULT=$old_exec EXEC_ADDR_ALT=$old_alt
		return 1
	fi
	echo "  ${pair[0]} @ $SOC_FDL1_ADDR"
	echo "  ${pair[1]} @ $SOC_FDL2_ADDR"
	echo "  exec stub $EXEC_ADDR_DEFAULT"
	echo "A wrong chip or address can brick the phone."
	if ! confirm_action "type yes to use the universal loaders: "; then
		SOC_FDL1_ADDR=$old_fdl1 SOC_FDL2_ADDR=$old_fdl2
		EXEC_ADDR_DEFAULT=$old_exec EXEC_ADDR_ALT=$old_alt
		return 1
	fi
	FDL1=${pair[0]}
	FDL2=${pair[1]}
	FDL1_ADDR=$SOC_FDL1_ADDR
	FDL2_ADDR=$SOC_FDL2_ADDR
	SOC=$soc
	DEVICE=universal
	EXEC_ADDR=$EXEC_ADDR_DEFAULT
	EXEC_STUB=""
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $SOC $DEVICE to $CONFIG"
}

setup_wizard() {
	local choice soc i n other
	local -a socs=()
	if [[ -n ${FDL1:-} && -f $FDL1 && -n ${FDL1_ADDR:-} &&
	      -n ${FDL2:-} && -f $FDL2 && -n ${FDL2_ADDR:-} ]]; then
		return 0
	fi
	if [[ ${SPDHOST_ALLOW_DEFAULT_FDL:-} == 1 ]]; then
		apply_ums9230_infinix_defaults
		return 0
	fi
	[[ -t 0 ]] || return 0
	mapfile -t socs < <(soc_list)
	other=$(( ${#socs[@]} + 1 ))
	echo "Phone setup. First: which chip is this phone? (A wrong chip/address can brick it.)"
	if [[ -n ${FDL1:-} || -n ${FDL2:-} ]]; then
		echo "  now: FDL1=${FDL1:-unset} FDL2=${FDL2:-unset} chip=${SOC:-unset} (${DEVICE:-no model})"
	else
		echo "  now: no loaders set"
	fi
	n=1
	for soc in "${socs[@]}"; do
		printf '[%d] %-9s FDL1 %s\n' "$n" "$soc" "$(soc_fdl1_for "$soc")"
		n=$((n + 1))
	done
	echo "[$other] another chip, or type custom loader paths and addresses"
	echo "[0] skip for now (menu [3] sets this later)"
	if ! read -r -p "Chip (no default): " choice; then
		echo "Skipped (no input)."
		return 0
	fi
	choice=$(trim_ws "$choice")
	if [[ -z $choice ]]; then
		echo "No chip picked; nothing loaded. Menu [3] sets the loaders later."
		return 0
	elif [[ $choice == 0 ]]; then
		echo "Skipped. Menu [3] sets the loaders later."
		return 0
	elif [[ $choice == "$other" ]]; then
		configure_loaders_manual
		return 0
	elif [[ $choice =~ ^[0-9]+$ ]] && (( choice >= 1 && choice <= ${#socs[@]} )); then
		i=$((choice - 1))
		soc=${socs[$i]}
	else
		echo "Not a choice. Skipped; menu [3] sets the loaders later."
		return 0
	fi
	echo "Chip $soc. Which loaders?"
	if [[ $soc == ums9230 || $soc == ums312 ]]; then
		echo "[1] universal (generic $soc loaders; try this if you do not know the model)"
	fi
	echo "[2] pick a shipped model by brand"
	echo "[3] type my own loader paths and addresses"
	echo "[0] skip for now"
	if ! read -r -p "Choice (no default): " choice; then
		echo "Skipped (no input)."
		return 0
	fi
	choice=$(trim_ws "$choice")
	case $choice in
		1)
			if [[ $soc == ums9230 || $soc == ums312 ]]; then
				wizard_apply_universal "$soc"
			else
				echo "Not a choice for $soc. Skipped; menu [3] sets the loaders later."
			fi
			;;
		2) select_shipped_model "$soc" ;;
		3) configure_loaders_manual "$soc" ;;
		0) echo "Skipped. Menu [3] sets the loaders later." ;;
		'') echo "Nothing picked; nothing loaded. Menu [3] sets the loaders later." ;;
		*) echo "Not a choice. Skipped; menu [3] sets the loaders later." ;;
	esac
	return 0
}

ask_addr() {
	local prompt=$1 reply
	while true; do
		if ! read -r -p "$prompt " reply; then
			echo "Cancelled (no input)." >&2
			return 1
		fi
		reply=$(trim_ws "$reply")
		if [[ $reply =~ ^0[xX][0-9a-fA-F]+$ ]]; then
			printf '%s\n' "$reply"
			return 0
		fi
		echo "Address must look like 0x65000800" >&2
	done
}

ask_file() {
	local prompt=$1 reply
	while true; do
		if ! read -r -e -p "$prompt " reply; then
			echo "Cancelled (no input)." >&2
			return 1
		fi
		reply=$(trim_ws "$reply")
		if [[ -f $reply ]]; then
			printf '%s\n' "$reply"
			return 0
		fi
		echo "No such file: $reply" >&2
	done
}

# Snapshot all loader globals and roll them back if manual config is refused/cancelled.
configure_loaders_manual() {
	local _v rc
	local -A _snap=()
	for _v in FDL1 FDL1_ADDR FDL2 FDL2_ADDR SOC DEVICE EXEC_ADDR EXEC_STUB SOC_FDL1_ADDR \
		SOC_FDL2_ADDR EXEC_ADDR_DEFAULT EXEC_ADDR_ALT CONFIG_CHIP_ERROR; do
		_snap[$_v]=${!_v-}
	done
	configure_loaders_manual_body "$@"
	rc=$?
	if (( rc != 0 )); then
		for _v in "${!_snap[@]}"; do
			printf -v "$_v" '%s' "${_snap[$_v]}"
		done
	fi
	return "$rc"
}

configure_loaders_manual_body() {
	local preset=${1:-} choice ea nf1 na1 nf2 na2 nstub="" nea="" ps1 ps2 who soc i n other choices line stub_arg=""
	local -a socs=()
	mapfile -t socs < <(soc_list)
	other=$(( ${#socs[@]} + 1 ))
	echo "Loader files and load addresses for this chip (a wrong address can brick the phone)."
	nf1=$(ask_file "FDL1 file:") || return 1
	na1=$(ask_addr "FDL1 address:") || return 1
	nf2=$(ask_file "FDL2 file:") || return 1
	na2=$(ask_addr "FDL2 address:") || return 1
	soc=""
	if [[ -n $preset ]] && soc_known "$preset"; then
		soc=$preset
		choice=preset
	else
		echo "Which chip are these loaders for? This picks the BootROM exec stub."
		line=""
		n=1
		for soc in "${socs[@]}"; do
			line+="${line:+   }[$n] $soc (FDL1 $(soc_fdl1_for "$soc"))"
			n=$((n + 1))
		done
		echo "$line"
		echo "[$other] another chip (plain BSL EXEC, or optional custom exec stub)"
		choices="1"
		for (( i = 2; i < other; i++ )); do choices+=", $i"; done
		choices+=" or $other"
		soc=""
		while true; do
			if ! read -r -p "Choice (required): " choice; then
				echo "Cancelled (no input); nothing saved." >&2
				return 1
			fi
			choice=$(trim_ws "$choice")
			if [[ $choice == "$other" ]]; then
				break
			elif [[ $choice =~ ^[0-9]+$ ]] && (( choice >= 1 && choice <= ${#socs[@]} )); then
				soc=${socs[$((choice - 1))]}
				break
			fi
			echo "Pick ${choices}." >&2
		done
	fi
	if [[ -n $soc ]]; then
		soc_profile "$soc"
		if (( na1 != SOC_FDL1_ADDR )); then
			echo "Refusing: FDL1 address $na1 does not go with that chip (its FDL1 loads at $SOC_FDL1_ADDR)." >&2
			echo "Nothing saved. Use option 3's shipped models, or type the chip's own address." >&2
			return 1
		fi
		if (( na2 != SOC_FDL2_ADDR )); then
			echo "Refusing: FDL2 address $na2 does not go with that chip (its FDL2 loads at $SOC_FDL2_ADDR)." >&2
			echo "Nothing saved. Use option 3's shipped models, or type the chip's own address." >&2
			return 1
		fi
	else
		if (( na2 != 0x9efffe00 )); then
			echo "warning: FDL2 address $na2 is not 0x9efffe00, which every shipped chip uses." >&2
			echo "Saving it because you picked 'another chip'; verify it against your phone's flash tool." >&2
		fi
		echo "Optional: BootROM exec stub file (leave blank for none / plain BSL EXEC)."
		if read -r -e -p "Exec stub file [none]: " nstub; then
			nstub=$(trim_ws "$nstub")
		else
			nstub=""
		fi
		if [[ -n $nstub ]]; then
			if [[ ! -f $nstub ]]; then
				echo "No such file: $nstub. Nothing saved." >&2
				return 1
			fi
			nea=$(ask_addr "Exec stub address (e.g. 0x3ee8):") || return 1
		fi
	fi
	FDL1=$nf1
	FDL1_ADDR=$na1
	FDL2=$nf2
	FDL2_ADDR=$na2
	if [[ -n $soc ]]; then
		SOC=$soc
		EXEC_ADDR=$EXEC_ADDR_DEFAULT
		EXEC_STUB=""
	else
		SOC=""
		EXEC_STUB=$nstub
		EXEC_ADDR=${nea:-0}
	fi
	ea=$(exec_addr_value || true)
	ps1=$(path_soc "$nf1")
	ps2=$(path_soc "$nf2")
	if [[ -n $ps1 && -n $ps2 && $ps1 != "$ps2" ]]; then
		echo "Refusing: $nf1 is ${ps1}'s and $nf2 is ${ps2}'s — not a pair." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	ps1=${ps1:-$ps2}
	who=$(exec_soc_name "$ea" "${SOC:-}")
	if [[ -n $ps1 && -n $SOC && $SOC != "$ps1" ]]; then
		echo "Refusing: the loaders are ${ps1}'s but you picked $SOC." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	if [[ -z $SOC && -n $ps1 ]]; then
		echo "Refusing: loaders under fdl/${ps1}/ but you picked 'another chip' (no stub)." >&2
		echo "Nothing saved. Pick that chip, or use loaders outside fdl/<chip>/." >&2
		return 1
	fi
	if [[ -n $ps1 && -n $who && $who != "$ps1" ]] && ! soc_has_stub "$ps1" "$ea"; then
		echo "Refusing: exec_addr ${ea} is ${who}'s stub but the loaders are ${ps1}'s." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	if [[ -n $ea ]]; then
		stub_arg=${EXEC_STUB:-$(exec_stub_path "$ea" 2>/dev/null || true)}
	fi
	if ! loaders_check_c "$nf1" "$na1" "$nf2" "$na2" "${SOC:-none}" "$ea" "$stub_arg"; then
		if [[ -n $LOADERS_CHECK_REASON ]]; then
			echo "Refusing: $LOADERS_CHECK_REASON." >&2
			echo "Nothing saved." >&2
			return 1
		fi
	fi
	DEVICE=""
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $CONFIG (chip ${SOC:-unset}, exec ${ea:-disabled}${EXEC_STUB:+, stub $EXEC_STUB})"
}

select_shipped_model() {
	local soc=${1:-} root brand model choice n i label s
	local -a socs=() brands=() alts=() pair=()
	root=$(pkg_fdl_root) || { echo "No fdl/ directory next to this menu."; return 1; }
	if [[ -z $soc ]]; then
		mapfile -t socs < <(soc_list)
		echo "Pick the chip:"
		n=1
		for s in "${socs[@]}"; do
			printf '[%d] %-9s FDL1 %s\n' "$n" "$s" "$(soc_fdl1_for "$s")"
			n=$((n + 1))
		done
		echo "[0] Back"
		read -r -p "Choice: " choice
		choice=$(trim_ws "${choice:-}")
		if [[ $choice == 0 ]]; then
			echo "Back to the menu."
			return 0
		elif [[ $choice =~ ^[0-9]+$ ]] && (( choice >= 1 && choice <= ${#socs[@]} )); then
			soc=${socs[$((choice - 1))]}
		else
			echo "Unchanged."
			return 1
		fi
	fi
	mapfile -t brands < <(soc_brands "$soc")
	echo "Pick the brand ($soc):"
	n=1
	for brand in "${brands[@]}"; do
		if [[ $brand == universal ]]; then
			echo "[$n] universal (generic; try this if you do not know the model)"
		else
			echo "[$n] $brand"
		fi
		n=$((n + 1))
	done
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		0) echo "Back to the menu."; return 0 ;;
		''|*[!0-9]*) echo "Unchanged."; return 1 ;;
	esac
	i=$((choice - 1))
	if (( i < 0 || i >= ${#brands[@]} )); then
		echo "Unchanged."
		return 1
	fi
	brand=${brands[$i]}
	model=""
	mapfile -t alts < <(shipped_alt_models "$root" "$soc" "$brand" || true)
	if (( ${#alts[@]} )); then
		echo "Pick the loader pair ($soc $brand):"
		echo "[1] $brand (main pair)"
		n=2
		for label in "${alts[@]}"; do
			echo "[$n] $label"
			n=$((n + 1))
		done
		echo "[0] Back"
		read -r -p "Choice: " choice
		choice=$(trim_ws "${choice:-}")
		case $choice in
			0) echo "Back to the menu."; return 0 ;;
			1) model="" ;;
			''|*[!0-9]*) echo "Unchanged."; return 1 ;;
			*)
				i=$((choice - 2))
				if (( i < 0 || i >= ${#alts[@]} )); then
					echo "Unchanged."
					return 1
				fi
				model=${alts[$i]}
				;;
		esac
	fi
	mapfile -t pair < <(shipped_fdl_pair "$root" "$soc" "$brand" "$model" || true)
	if (( ${#pair[@]} != 2 )); then
		echo "That pair is not in fdl/."
		return 1
	fi
	local old_fdl1=${SOC_FDL1_ADDR:-} old_fdl2=${SOC_FDL2_ADDR:-}
	local old_exec=$EXEC_ADDR_DEFAULT old_alt=$EXEC_ADDR_ALT
	soc_profile "$soc" || return 1
	if ! loaders_check_c "${pair[0]}" "$SOC_FDL1_ADDR" "${pair[1]}" "$SOC_FDL2_ADDR" "$soc" \
		"$EXEC_ADDR_DEFAULT" && [[ -n $LOADERS_CHECK_REASON ]]; then
		echo "Refusing: $LOADERS_CHECK_REASON. Nothing changed."
		SOC_FDL1_ADDR=$old_fdl1
		SOC_FDL2_ADDR=$old_fdl2
		EXEC_ADDR_DEFAULT=$old_exec
		EXEC_ADDR_ALT=$old_alt
		return 1
	fi
	echo "  ${pair[0]} @ $SOC_FDL1_ADDR"
	echo "  ${pair[1]} @ $SOC_FDL2_ADDR"
	echo "  exec stub $EXEC_ADDR_DEFAULT"
	echo "A wrong chip or address can brick the phone."
	if ! confirm_action "type yes to use these loaders: "; then
		SOC_FDL1_ADDR=$old_fdl1
		SOC_FDL2_ADDR=$old_fdl2
		EXEC_ADDR_DEFAULT=$old_exec
		EXEC_ADDR_ALT=$old_alt
		return 1
	fi
	SOC=$soc
	DEVICE=${model:+$brand/$model}
	[[ -n $DEVICE ]] || DEVICE=$brand
	FDL1=${pair[0]}
	FDL2=${pair[1]}
	FDL1_ADDR=$SOC_FDL1_ADDR
	FDL2_ADDR=$SOC_FDL2_ADDR
	EXEC_ADDR=$EXEC_ADDR_DEFAULT
	EXEC_STUB=""
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $SOC $DEVICE to $CONFIG"
}

configure_loaders() {
	local choice
	echo "Loader files for this chip (a wrong address can brick the phone)."
	echo "[1] Pick a shipped model"
	echo "[2] Type your own loader paths"
	echo "[0] Back"
	read -r -p "Choice: " choice
	choice=$(trim_ws "${choice:-}")
	case $choice in
		0) echo "Back to the menu."; return 0 ;;
		1) select_shipped_model ;;
		2) configure_loaders_manual ;;
		*) echo "Unchanged." ;;
	esac
}

# Returns 0 ok, 1 refused (reason in LOADERS_CHECK_REASON), 2 not available.
LOADERS_CHECK_REASON=""
loaders_check_c() {
	local f1=$1 a1=$2 f2=$3 a2=$4 soc=$5 ea=$6 stub=${7:-} bin out rc line
	local -a args=()
	LOADERS_CHECK_REASON=""
	bin=$(resolve_spdhost_bin 2>/dev/null) || return 2
	[[ -n $bin ]] || return 2
	[[ -n $soc ]] && args+=(--soc "$soc")
	args+=(--exec "${ea:-0}")
	[[ -n $ea && -n $stub ]] && args+=(--stub "$stub")
	out=$("$bin" --dry-run loaders check "${args[@]}" -- "$f1" "$a1" "$f2" "$a2" 2>/dev/null)
	rc=$?
	[[ $out == loaders_format=1$'\n'* && $out == *$'\n'end ]] || return 2
	if (( rc == 0 )) && [[ $'\n'$out$'\n' == *$'\n'verdict=ok$'\n'* ]]; then
		while IFS= read -r line; do
			[[ $line == warning=* ]] && echo "loaders: note: ${line#warning=}" >&2
		done <<<"$out"
		return 0
	fi
	while IFS= read -r line; do
		[[ $line == reason=* ]] && { LOADERS_CHECK_REASON=${line#reason=}; break; }
	done <<<"$out"
	[[ -n $LOADERS_CHECK_REASON ]] || LOADERS_CHECK_REASON="spdhost loaders check refused this set"
	return 1
}

loaders_check_current() {
	local ea stub="" check_soc=""
	ea=$(exec_addr_value 2>/dev/null) || ea=
	if [[ -n $ea ]]; then
		if ! stub=$(exec_stub_path "$ea" 2>&1); then
			LOADERS_CHECK_REASON=${stub%%$'\n'*}
			[[ -n $LOADERS_CHECK_REASON ]] || LOADERS_CHECK_REASON="exec stub for $ea is missing or invalid"
			return 1
		fi
	fi
	if [[ -n ${SOC:-} ]]; then
		if soc_known "$SOC"; then
			check_soc=$SOC
		else
			check_soc=none
		fi
	fi
	loaders_check_c "$FDL1" "$FDL1_ADDR" "$FDL2" "$FDL2_ADDR" "$check_soc" "$ea" "$stub"
}

need_loaders() {
	if [[ -n ${CONFIG_CHIP_ERROR:-} ]]; then
		echo "Refusing: $CONFIG_CHIP_ERROR."
		echo "Option 3 re-picks the loaders; the explanation is in the config warning above."
		return 1
	fi
	if [[ -f $FDL1 && -n $FDL1_ADDR && -f $FDL2 && -n $FDL2_ADDR ]]; then
		need_loaders_c
		return
	fi
	echo "Set the loader files first."
	configure_loaders || return 1
	if [[ -f $FDL1 && -n $FDL1_ADDR && -f $FDL2 && -n $FDL2_ADDR ]]; then
		need_loaders_c
		return
	fi
	echo "Still no loader files; option 3 picks them." >&2
	return 1
}

need_loaders_c() {
	loaders_check_current
	case $? in
		1)
			echo "Refusing: $LOADERS_CHECK_REASON."
			echo "Option 3 re-picks the loaders."
			return 1
			;;
	esac
	return 0
}
