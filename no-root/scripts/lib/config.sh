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
SOC=$SOC
DEVICE=$DEVICE
BOOT_AFTER=$BOOT_AFTER
STORAGE=$STORAGE_MODE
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
			SOC)
				[[ $val =~ ^(ums9230|ums512|sc9863a)$ ]] && SOC=$val
				;;
			DEVICE)
				[[ $val =~ ^[A-Za-z0-9._/+-]+$ ]] && DEVICE=$val
				;;
			BOOT_AFTER)
				# Allowlist, not a free-form word: this value is passed to
				# run_session as a command argument.
				[[ $val =~ ^(reset|reboot-recovery|reboot-fastboot|power-off)$ ]] && BOOT_AFTER=$val
				;;
			STORAGE)
				# Allowlist: this picks between two path layouts, and
				# anything else is not a third one. SPDHOST_STORAGE=
				# wins over what is saved here.
				[[ -z $STORAGE_MODE_FROM_ENV && $val =~ ^(auto|shared|package)$ ]] && STORAGE_MODE=$val
				;;
		esac
	done < "$CONFIG"
	# Hex mode's second address depends on the chip. File paths stay as saved.
	# config_chip_check then repairs (or refuses) a chip/address mix.
	if [[ -n $SOC ]]; then
		soc_profile "$SOC" || true
	fi
	config_chip_check
}

# The saved config keeps the chip and its loader addresses as independent
# fields, but FDL1_ADDR, FDL2_ADDR and the exec stub address are all a pure
# function of the chip. A file left over from another chip can therefore name
# one chip and carry another's addresses -- ums9230 Infinix loaders with
# sc9863a's 0x5000/0x4ee8 -- which sends a loader and a stub built for
# different chips. That is a brick, so it is caught here, before any session.
#
# The loader path decides, because it is evidence: a path naming a different
# known chip than SOC is refused outright (guessing which field is stale is how
# you brick a phone -- pick option 3 instead), and when SOC is empty the path
# supplies the chip instead of leaving the question open. When the paths name
# no chip, SOC wins. Either way each address field the file got wrong is
# replaced, with a note.
CONFIG_CHIP_ERROR=""
config_chip_check() {
	local ps1 ps2 ps soc_f1 soc_f2
	CONFIG_CHIP_ERROR=""
	ps1=$(path_soc "${FDL1:-}")
	ps2=$(path_soc "${FDL2:-}")
	# Two loaders from two different chips are already a mixed pair, whether or
	# not SOC agrees with one of them. Nothing can be derived from that, so it
	# is refused the same way.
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
	ps=${ps1:-$ps2}	# the chip the paths name, if any
	if [[ -n ${SOC:-} ]]; then
		soc_profile "$SOC" || return 0 # unknown chip: leave the file's values alone
		if [[ -n $ps && $ps != "$SOC" ]]; then
			CONFIG_CHIP_ERROR="SOC=$SOC but the loaders are $ps"
			{
				echo "config $CONFIG is inconsistent:"
				echo "  SOC=$SOC"
				echo "  FDL1=${FDL1:-none}"
				echo "  FDL2=${FDL2:-none}"
				echo "The loader path says these loaders are $ps's, so using them with $SOC's addresses would send a loader and an exec stub for different chips."
				echo "Refusing all sessions until that is fixed: option 3 re-picks the loaders."
			} >&2
			return 0
		fi
	elif [[ -n $ps ]]; then
		# No chip in the config, but the loader path names one. Adopt it: the
		# addresses below are then checked against the chip the loaders really
		# are, instead of nothing being checked at all.
		soc_profile "$ps" || return 0
		SOC=$ps
		echo "config: no chip was set; the loader path says these are $ps's, so that is the chip now." >&2
	else
		return 0	# no chip anywhere: nothing to derive the addresses from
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
	# 0/off is a deliberate "no exec stub", not a stale address, so it stands.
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

# Release layout is ums9230/infinix/{fdl1-dl.bin,fdl2-dl.bin}.
# This repo keeps that pair under no-root/fdl/ums9230/infinix/.
find_infinix_dir() {
	local script_dir here d
	script_dir=$(cd "$(dirname "$0")" && pwd)
	here=$(pwd)
	for d in \
		"$script_dir/../fdl/ums9230/infinix" \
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

# Offer the shipped Infinix UMS9230 pair only after an explicit chip/model
# confirm, or when SPDHOST_ALLOW_DEFAULT_FDL=1. Never apply silently.
apply_ums9230_infinix_defaults() {
	local dir reply ps1 ps2
	# Config (or a prior confirm) already complete — leave it alone.
	if [[ -n ${FDL1:-} && -f $FDL1 && -n ${FDL1_ADDR:-} && -n ${FDL2:-} && -f $FDL2 && -n ${FDL2_ADDR:-} ]]; then
		return 0
	fi
	dir=$(find_infinix_dir) || return 0
	if [[ ${SPDHOST_ALLOW_DEFAULT_FDL:-} == 1 ]]; then
		echo "Using shipped ums9230 Infinix FDL defaults (SPDHOST_ALLOW_DEFAULT_FDL=1)" >&2
	else
		if [[ ! -t 0 ]]; then
			echo "refusing shipped Infinix ums9230 FDL defaults without a TTY;" >&2
			echo "set SPDHOST_ALLOW_DEFAULT_FDL=1 or run option 3 to choose loaders." >&2
			return 0
		fi
		echo "Found shipped FDL pair for Infinix UMS9230:"
		echo "  $dir/fdl1-dl.bin @ $FDL1_ADDR_DEFAULT"
		echo "  $dir/fdl2-dl.bin @ $FDL2_ADDR_DEFAULT"
		echo "A wrong chip or address can brick the phone."
		read -r -p "type yes if this target is Infinix UMS9230: " reply
		if [[ $reply != yes ]]; then
			echo "Defaults not applied. Use option 3 to set loaders for your chip."
			return 0
		fi
	fi
	# What goes into the session has to be one chip end to end. A loader already
	# set for a different chip must not be kept alongside the ums9230 pair, and
	# the addresses are not back-filled field by field either: SOC, the exec
	# stub and both addresses all follow from the ums9230 pair the user just
	# confirmed (select_shipped_model assigns them the same way).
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
		EXEC_ADDR=$EXEC_ADDR_DEFAULT
	fi
	CONFIG_CHIP_ERROR=""
}

# Apply the shipped "universal" set: the generic ums9230 loaders, for a phone
# whose model the user does not know. Same guard rails as select_shipped_model:
# the addresses are a function of the chip, so all five fields move together.
wizard_apply_universal() {
	local root pair=()
	root=$(pkg_fdl_root) || { echo "No fdl/ directory next to this menu." >&2; return 1; }
	mapfile -t pair < <(shipped_fdl_pair "$root" ums9230 universal || true)
	if ((${#pair[@]} != 2)); then
		echo "The universal ums9230 loaders are missing from fdl/ums9230/universal/." >&2
		return 1
	fi
	local old_fdl1=${SOC_FDL1_ADDR:-} old_fdl2=${SOC_FDL2_ADDR:-}
	local old_exec=$EXEC_ADDR_DEFAULT old_alt=$EXEC_ADDR_ALT
	soc_profile ums9230 || return 1
	if ! loaders_check_c "${pair[0]}" "$SOC_FDL1_ADDR" "${pair[1]}" "$SOC_FDL2_ADDR" ums9230 \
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
	SOC=ums9230
	DEVICE=universal
	EXEC_ADDR=$EXEC_ADDR_DEFAULT
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $SOC $DEVICE to $CONFIG"
}

# Asked once at startup, before the menu, when no loaders are configured yet.
# The user's own words: the menu starts by asking for the phone details and
# the FDLs, with the generic set offered as "universal".
#
# Silent when it must be:
#   - a complete config is already saved, so this is a first-run question only;
#   - SPDHOST_ALLOW_DEFAULT_FDL=1 asks for the old non-interactive default;
#   - stdin is not a terminal, so a piped or </dev/null run reaches the menu
#     and its "Input closed" exit instead of blocking on a prompt.
setup_wizard() {
	local choice soc
	if [[ -n ${FDL1:-} && -f $FDL1 && -n ${FDL1_ADDR:-} &&
	      -n ${FDL2:-} && -f $FDL2 && -n ${FDL2_ADDR:-} ]]; then
		return 0
	fi
	if [[ ${SPDHOST_ALLOW_DEFAULT_FDL:-} == 1 ]]; then
		apply_ums9230_infinix_defaults
		return 0
	fi
	[[ -t 0 ]] || return 0
	# G4: the chip comes first, and nothing has a default. Enter used to pick
	# [1] universal -- the ums9230 loaders and the ums9230 BootROM stub --
	# whatever the phone was; on an sc9863a or ums512 that is the wrong chip's
	# loader and stub. "universal" is now offered only once ums9230 is picked.
	echo "Phone setup. First: which chip is this phone? It decides the loaders,"
	echo "their addresses and the exec stub sent before FDL1 (a wrong one can brick it)."
	if [[ -n ${FDL1:-} || -n ${FDL2:-} ]]; then
		echo "  now: FDL1=${FDL1:-unset} FDL2=${FDL2:-unset} chip=${SOC:-unset} (${DEVICE:-no model})"
	else
		echo "  now: no loaders set"
	fi
	echo "[1] ums9230   FDL1 0x65000800"
	echo "[2] sc9863a   FDL1 0x5000"
	echo "[3] ums512    FDL1 0x5500"
	echo "[4] another chip, or I will type my own loader paths and addresses"
	echo "[0] skip for now (it asks again next time; menu [3] also sets this)"
	echo "Until a loader pair is saved, every session that needs one will ask"
	echo "for it. Set SPDHOST_ALLOW_DEFAULT_FDL=1 to apply the shipped Infinix"
	echo "pair silently instead of asking at all."
	if ! read -r -p "Chip (no default): " choice; then
		echo "Skipped (no input)."
		return 0
	fi
	case $choice in
		1) soc=ums9230 ;;
		2) soc=sc9863a ;;
		3) soc=ums512 ;;
		4) configure_loaders_manual; return 0 ;;
		0) echo "Skipped. Menu [3] sets the loaders later."; return 0 ;;
		'') echo "No chip picked; nothing loaded. Menu [3] sets the loaders later."; return 0 ;;
		*) echo "Not a choice. Skipped; menu [3] sets the loaders later."; return 0 ;;
	esac
	echo "Chip $soc. Which loaders?"
	if [[ $soc == ums9230 ]]; then
		echo "[1] universal (generic ums9230 loaders; try this if you do not know the model)"
		echo "[2] pick a shipped model by brand"
		echo "[3] type my own loader paths and addresses"
	else
		echo "[2] pick a shipped model by brand"
		echo "[3] type my own loader paths and addresses"
	fi
	echo "[0] skip for now"
	if ! read -r -p "Choice (no default): " choice; then
		echo "Skipped (no input)."
		return 0
	fi
	case $choice in
		1)
			if [[ $soc == ums9230 ]]; then
				wizard_apply_universal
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

# Both askers return 1 on EOF (Ctrl-D, or stdin that is not a terminal) instead
# of re-prompting: read leaves the variable empty at EOF, so the old loop treated
# a closed stdin as an endless run of invalid answers and spun forever.
ask_addr() {
	local prompt=$1 reply
	while true; do
		if ! read -r -p "$prompt " reply; then
			echo "Cancelled (no input)." >&2
			return 1
		fi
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
		if [[ -f $reply ]]; then
			printf '%s\n' "$reply"
			return 0
		fi
		echo "No such file: $reply" >&2
	done
}

# C3 (audit6): every refusal below used to `return 1` AFTER the globals were
# assigned, so the screen said "Nothing saved" while the same run kept the
# refused chip-mixed pair (FDL1 of one chip, FDL2 of another) and the next
# dump sent it. Snapshot everything the body can touch and put it back on
# any non-zero return, the same way select_shipped_model does.
configure_loaders_manual() {
	local _v rc
	local -A _snap=()
	for _v in FDL1 FDL1_ADDR FDL2 FDL2_ADDR SOC DEVICE EXEC_ADDR SOC_FDL1_ADDR \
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
	# N8 / B2-6.6: optional $1 is a chip already picked by the wizard (ums9230 /
	# sc9863a / ums512). When set, skip the chip question so the wizard's answer
	# is not discarded / asked twice.
	local preset=${1:-} choice ea nf1 na1 nf2 na2 ps1 ps2 who
	echo "Loader files and load addresses for this chip."
	echo "These are the same FDL1/FDL2 pair the rooted menu uses. A wrong address can brick the phone."
	# Collect into locals and commit only once all four answers are in: an
	# abort part-way (Ctrl-D) used to leave FDL1/FDL2/addresses half-updated,
	# and the save_config below then wrote that half-state over a working config.
	nf1=$(ask_file "FDL1 file:") || return 1
	na1=$(ask_addr "FDL1 address:") || return 1
	nf2=$(ask_file "FDL2 file:") || return 1
	na2=$(ask_addr "FDL2 address:") || return 1
	case $preset in
		ums9230) choice=1 ;;
		sc9863a) choice=2 ;;
		ums512) choice=3 ;;
		*)
			# L6: the chip question is mandatory when the wizard did not pass one.
			echo "Which chip are these loaders for? This picks the exec stub."
			echo "A stub from the wrong chip is sent before FDL1 and can brick the phone."
			echo "[1] ums9230 (FDL1 0x65000800)   [2] sc9863a (FDL1 0x5000)   [3] ums512 (FDL1 0x5500)"
			echo "[4] another chip: no exec stub (plain BSL EXEC)"
			while true; do
				if ! read -r -p "Choice (required): " choice; then
					echo "Cancelled (no input); nothing saved." >&2
					return 1
				fi
				case $choice in
					1|2|3|4) break ;;
					*) echo "Pick 1, 2, 3 or 4." >&2 ;;
				esac
			done
			;;
	esac
	case $choice in
		1) soc_profile ums9230 ;;
		2) soc_profile sc9863a ;;
		3) soc_profile ums512 ;;
	esac
	# M4: FDL1's address is a function of the chip; a mix is refused, not saved.
	if [[ $choice != 4 && $(( na1 )) != $(( SOC_FDL1_ADDR )) ]]; then
		echo "Refusing: FDL1 address $na1 does not go with that chip (its FDL1 loads at $SOC_FDL1_ADDR)." >&2
		echo "Nothing saved. Use option 3's shipped models, or type the chip's own address." >&2
		return 1
	fi
	# G9: FDL2's address is the chip's too (0x9efffe00 on all three shipped
	# chips); a typo there sends FDL2 to the wrong RAM address. Same refusal.
	if [[ $choice != 4 && $(( na2 )) != $(( SOC_FDL2_ADDR )) ]]; then
		echo "Refusing: FDL2 address $na2 does not go with that chip (its FDL2 loads at $SOC_FDL2_ADDR)." >&2
		echo "Nothing saved. Use option 3's shipped models, or type the chip's own address." >&2
		return 1
	fi
	# Another chip: nothing to check against, but every shipped chip uses
	# 0x9efffe00, so anything else is said out loud.
	if [[ $choice == 4 && $(( na2 )) != $(( 0x9efffe00 )) ]]; then
		echo "warning: FDL2 address $na2 is not 0x9efffe00, which every shipped chip uses." >&2
		echo "Saving it because you picked 'another chip'; check it against your phone's own flash tool." >&2
	fi
	FDL1=$nf1
	FDL1_ADDR=$na1
	FDL2=$nf2
	FDL2_ADDR=$na2
	case $choice in
		1) SOC=ums9230; EXEC_ADDR=$EXEC_ADDR_DEFAULT ;;
		2) SOC=sc9863a; EXEC_ADDR=$EXEC_ADDR_DEFAULT ;;
		3) SOC=ums512; EXEC_ADDR=$EXEC_ADDR_DEFAULT ;;
		4) SOC=""; EXEC_ADDR=0 ;;
	esac
	ea=$(exec_addr_value || true)
	# B2-6.1: same chip checks as config_chip_check, but refuse and save nothing
	# in THIS session (previously only warned; next launch refused).
	ps1=$(path_soc "$nf1")
	ps2=$(path_soc "$nf2")
	if [[ -n $ps1 && -n $ps2 && $ps1 != "$ps2" ]]; then
		echo "Refusing: $nf1 is ${ps1}'s and $nf2 is ${ps2}'s — not a pair." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	ps1=${ps1:-$ps2}
	who=$(exec_soc_name "$ea")
	if [[ -n $ps1 && -n $SOC && $SOC != "$ps1" ]]; then
		echo "Refusing: the loaders are ${ps1}'s but you picked $SOC." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	if [[ $choice == 4 && -n $ps1 ]]; then
		echo "Refusing: loaders under fdl/${ps1}/ but you picked 'another chip' (no stub)." >&2
		echo "Nothing saved. Pick that chip, or use loaders that are not under fdl/<chip>/." >&2
		return 1
	fi
	if [[ -n $ps1 && -n $who && $who != "$ps1" ]]; then
		echo "Refusing: exec_addr ${ea} is ${who}'s stub but the loaders are ${ps1}'s." >&2
		echo "Nothing saved." >&2
		return 1
	fi
	# P0-6: the core's check has the last word. A refusal returns 1 and the
	# configure_loaders_manual wrapper rolls every global back (C3).
	if ! loaders_check_c "$nf1" "$na1" "$nf2" "$na2" "${SOC:-none}" "$ea" \
		"$( [[ -n $ea ]] && exec_stub_path "$ea" 2>/dev/null )"; then
		if [[ -n $LOADERS_CHECK_REASON ]]; then
			echo "Refusing: $LOADERS_CHECK_REASON." >&2
			echo "Nothing saved." >&2
			return 1
		fi
	fi
	DEVICE=""
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $CONFIG (chip ${SOC:-unset}, exec ${ea:-disabled})"
}

select_shipped_model() {
	# An optional chip argument: the setup wizard asks for the chip first and
	# passes it here, so the brand list is that chip's.
	local soc=${1:-} root brand model choice n i label
	local -a brands=() alts=() pair=()
	root=$(pkg_fdl_root) || { echo "No fdl/ directory next to this menu."; return 1; }
	if [[ -z $soc ]]; then
		echo "Pick the chip. Addresses match the release menu."
		echo "[1] ums9230   FDL1 0x65000800"
		echo "[2] sc9863a   FDL1 0x5000"
		echo "[3] ums512    FDL1 0x5500"
		echo "[0] Back"
		read -r -p "Choice: " choice
		case $choice in
			0) echo "Back to the menu."; return 0 ;;
			1) soc=ums9230 ;;
			2) soc=sc9863a ;;
			3) soc=ums512 ;;
			*) echo "Unchanged."; return 1 ;;
		esac
	fi
	continue_choice "$soc loaders" || return
	mapfile -t brands < <(soc_brands "$soc")
	echo "Pick the brand. Uses that brand's fdl1-dl.bin and fdl2-dl.bin."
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
	continue_choice "$soc $brand" || return
	model=""
	mapfile -t alts < <(shipped_alt_models "$root" "$soc" "$brand" || true)
	if ((${#alts[@]})); then
		echo "Pick the loader pair."
		echo "[1] $brand (main pair)"
		n=2
		for label in "${alts[@]}"; do
			echo "[$n] $label"
			n=$((n + 1))
		done
		echo "[0] Back"
		read -r -p "Choice: " choice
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
		continue_choice "$soc $brand ${model:-main}" || return
	fi
	mapfile -t pair < <(shipped_fdl_pair "$root" "$soc" "$brand" "$model" || true)
	if ((${#pair[@]} != 2)); then
		echo "That pair is not in fdl/."
		return 1
	fi
	# soc_profile mutates the live chip globals (SOC_FDL1_ADDR/SOC_FDL2_ADDR/
	# EXEC_ADDR_DEFAULT/EXEC_ADDR_ALT), and it has to run before the confirm
	# below so the addresses can be shown. Declining must put them back, or the
	# menu would keep the rejected chip's exec stub live -- hex_mode_menu would
	# then toggle to it and save_config would persist it. Captured BEFORE the
	# call, and with :- because SOC_FDL*_ADDR are unset until some profile runs.
	local old_fdl1=${SOC_FDL1_ADDR:-} old_fdl2=${SOC_FDL2_ADDR:-}
	local old_exec=$EXEC_ADDR_DEFAULT old_alt=$EXEC_ADDR_ALT
	soc_profile "$soc" || return 1
	# P0-6: the core checks the pair against fdl/index before it is offered.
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
	if [[ -n $model ]]; then
		DEVICE=$brand/$model
	else
		DEVICE=$brand
	fi
	FDL1=${pair[0]}
	FDL2=${pair[1]}
	FDL1_ADDR=$SOC_FDL1_ADDR
	FDL2_ADDR=$SOC_FDL2_ADDR
	EXEC_ADDR=$EXEC_ADDR_DEFAULT
	CONFIG_CHIP_ERROR=""
	save_config
	echo "Saved $SOC $DEVICE to $CONFIG"
}

configure_loaders() {
	local choice
	echo "Loader files for this chip. The shipped set is the release menu's"
	echo "fdl1-dl.bin and fdl2-dl.bin for each model. A wrong address can brick the phone."
	echo "[1] Pick a shipped model"
	echo "[2] Type your own loader paths"
	echo "[0] Back"
	read -r -p "Choice: " choice
	case $choice in
		0) echo "Back to the menu."; return 0 ;;
		1) continue_choice "a shipped model" || return
			select_shipped_model ;;
		2) continue_choice "typed loader paths" || return
			configure_loaders_manual ;;
		*) echo "Unchanged." ;;
	esac
}

# P0-6: the chip/pair/stub check lives in the core (`spdhost loaders check`,
# README "loaders check"), shared with the app. The bash checks in this file
# still run first, so an spdhost too old to have the check (no
# loaders_format=1 answer) keeps today's behaviour. --dry-run in front: an old
# build treats `loaders` as an unknown dry-run command and never opens USB.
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

# The same check on what a session would use now: FDL1/FDL2 and their
# addresses, SOC, and the effective exec stub. A stub that cannot be found is
# left to exec_stub_path, which explains it before the plug-in wait.
loaders_check_current() {
	local ea stub=""
	ea=$(exec_addr_value 2>/dev/null) || ea=
	if [[ -n $ea ]]; then
		stub=$(exec_stub_path "$ea" 2>/dev/null) || return 2
	fi
	loaders_check_c "$FDL1" "$FDL1_ADDR" "$FDL2" "$FDL2_ADDR" "${SOC:-}" "$ea" "$stub"
}

need_loaders() {
	# A config that pairs one chip's loaders with another chip's addresses must
	# not reach a session: config_chip_check() explains what is wrong at load
	# time, and this is what stops every option until option 3 fixes it.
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
	# configure_loaders also returns 0 on its "Back" and "Unchanged." arms, so
	# its status alone is not proof the user picked anything: backing out used
	# to return 0 here and every option then built a session with an empty
	# FDL1 path ("open : No such file") instead of stopping. Re-check the four
	# fields, which is the only thing this gate actually promises.
	if [[ -f $FDL1 && -n $FDL1_ADDR && -f $FDL2 && -n $FDL2_ADDR ]]; then
		need_loaders_c
		return
	fi
	echo "Still no loader files; option 3 picks them." >&2
	return 1
}

# need_loaders' last word: the core's loaders check on the set the session
# would send (P0-6). Not available (older spdhost) -> the bash checks stand.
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
