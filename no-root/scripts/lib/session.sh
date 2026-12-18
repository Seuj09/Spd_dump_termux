# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

ready() {
	local ea
	ea=$(exec_addr_value) || ea=
	if [[ -n $ea ]]; then
		exec_stub_present "$ea" || return 1
	fi
	echo
	if [[ ${SPDHOST_CLI_MODE:-no-root} == root* ]]; then
		echo "Power off the target and leave it unplugged. Press Enter, then hold the download-mode keys"
		echo "and connect USB (root direct /dev/bus/usb with --wait ${SPDHOST_ROOT_WAIT:-60}s; no permission prompt)."
	else
		echo "Power off the target and leave it unplugged. Press Enter, then wait for 'Plug the target in NOW'"
		echo "before holding the download-mode keys and connecting USB (tap Allow on the permission prompt)."
	fi
	pause
}

exec_addr_value() {
	local v
	if [[ -n ${SPDHOST_EXEC_ADDR+set} ]]; then
		v=$SPDHOST_EXEC_ADDR
	elif [[ -n $EXEC_ADDR ]]; then
		v=$EXEC_ADDR
	elif [[ -n ${SOC:-} ]] && soc_known "$SOC"; then
		v=$EXEC_ADDR_DEFAULT
	else
		v=0
	fi
	case $v in
		''|0|off|OFF|0x0|0X0) return 0 ;;
	esac
	printf '%s\n' "$v"
}

exec_stub_path() {
	local ea=$1 hex name d chip here
	local -a places=()
	[[ $ea =~ ^0[xX][0-9a-fA-F]+$ ]] || return 1
	if [[ -n ${EXEC_STUB:-} ]] &&
	   [[ -z ${SPDHOST_EXEC_ADDR+set} || ${SPDHOST_EXEC_ADDR,,} == "${EXEC_ADDR,,}" ]]; then
		if [[ -f $EXEC_STUB ]]; then
			printf '%s\n' "$EXEC_STUB"
			return 0
		fi
		echo "missing custom exec stub: $EXEC_STUB (exec_addr $ea)." >&2
		echo "Pick loaders in option 3, or set SPDHOST_EXEC_ADDR=0 to use BSL EXEC." >&2
		return 1
	fi
	hex=$(printf '%x' "$((ea))" 2>/dev/null) || return 1
	name="custom_exec_no_verify_${hex}.bin"
	chip=$(exec_soc_name "$ea" "${SOC:-}")
	if [[ -z $chip ]]; then
		echo "no $name: exec_addr $ea is no shipped chip's stub address (stubs live in fdl/<chip>/)." >&2
		echo "Set SPDHOST_EXEC_ADDR=0 to use BSL EXEC, or pick the chip in option 3." >&2
		return 1
	fi
	if [[ -n ${SOC:-} && $SOC != "$chip" ]]; then
		echo "refusing: exec_addr $ea is the $chip stub but the chip is $SOC (option 3)." >&2
		return 1
	fi
	if [[ -z ${SOC:-} && -z ${SPDHOST_EXEC_ADDR+set} ]]; then
		echo "refusing: exec_addr $ea is the $chip stub, but no chip is picked (option 3)." >&2
		echo "Pick the chip in option 3, set EXEC_ADDR to 0 there, or set SPDHOST_EXEC_ADDR to override." >&2
		return 1
	fi
	if [[ -n ${FDL1_ADDR:-} && $FDL1_ADDR =~ ^0[xX][0-9a-fA-F]+$ ]] && soc_fdl1_for "$chip" >/dev/null &&
	   (( FDL1_ADDR != $(soc_fdl1_for "$chip") )); then
		echo "refusing: exec_addr $ea is the $chip stub, which goes with FDL1 at $(soc_fdl1_for "$chip"), not $FDL1_ADDR." >&2
		return 1
	fi
	here=$(cd "$MENU_SCRIPT_DIR" && pwd)
	places+=("$here/../fdl/$chip/$name" "$PWD/fdl/$chip/$name")
	if [[ -n ${RUNNER[0]:-} ]]; then
		places+=("$(dirname "${RUNNER[0]}")/../fdl/$chip/$name")
	fi
	for d in "${places[@]}"; do
		if [[ -f $d ]]; then
			printf '%s\n' "$d"
			return 0
		fi
	done
	echo "missing $name for exec_addr $ea." >&2
	echo "Put it in fdl/$chip/, or set SPDHOST_EXEC_ADDR=0 to use BSL EXEC." >&2
	return 1
}

exec_stub_present() { exec_stub_path "$@" >/dev/null; }

session_opts_summary() {
	local out="" item
	local -a parts=()
	[[ ${KICK_MODE:-off} != off ]] && parts+=("kick=${KICK_MODE}")
	[[ ${RECONNECT_STAGE:-off} != off ]] && parts+=("stage=${RECONNECT_STAGE}")
	[[ ${RAWDATA_MODE:-0} != 0 ]] && parts+=("rawdata=${RAWDATA_MODE}")
	for item in "${parts[@]}"; do
		out+="${out:+, }$item"
	done
	[[ -n $out ]] && printf '%s\n' "$out"
}

run_session() {
	local -a prefix=(--timeout "${SPDHOST_TIMEOUT:-3000}")
	local ea stub has_kick=0 has_stage=0 kick_num=""
	if [[ ${SPDHOST_VERBOSE:-} == 1 ]]; then
		prefix+=(--verbose)
	fi
	if [[ -n ${SPDHOST_STEP:-} ]]; then
		prefix+=(--step "$SPDHOST_STEP")
	fi
	while [[ ${1:-} == --* ]]; do
		case $1 in
			--kick)
				has_kick=1
				prefix+=("$1")
				shift
				;;
			--kickto)
				has_kick=1
				prefix+=("$1")
				shift
				if (( $# > 0 )); then
					prefix+=("$1")
					shift
				fi
				;;
			--kickto=*)
				has_kick=1
				prefix+=("$1")
				shift
				;;
			--stage)
				has_stage=1
				prefix+=("$1")
				shift
				if (( $# > 0 )) && [[ $1 =~ ^(0|1|2|brom|fdl1|fdl2)$ ]]; then
					prefix+=("$1")
					shift
				fi
				;;
			--stage=*)
				has_stage=1
				prefix+=("$1")
				shift
				;;
			--timeout|--step|--wait|--events|--part-xml|--usb-fd|--usb-fd-sock|--confirm-token)
				prefix+=("$1")
				shift
				if (( $# > 0 )); then
					prefix+=("$1")
					shift
				fi
				;;
			*)
				prefix+=("$1")
				shift
				;;
		esac
	done
	if (( ! has_kick )); then
		case ${KICK_MODE:-off} in
			kick) prefix+=(--kick) ;;
			kickto:*)
				kick_num=${KICK_MODE#kickto:}
				if [[ $kick_num =~ ^[0-9]+$ ]] && (( 10#$kick_num >= 0 && 10#$kick_num <= 127 )); then
					prefix+=(--kickto "$kick_num")
				fi
				;;
		esac
	fi
	if (( ! has_stage )); then
		case ${RECONNECT_STAGE:-off} in
			auto) prefix+=(--stage) ;;
			1|2) prefix+=(--stage "$RECONNECT_STAGE") ;;
		esac
	fi
	if [[ ${1:-} == fdl ]]; then
		ea=$(exec_addr_value) || ea=
		if [[ -n $ea ]]; then
			stub=$(exec_stub_path "$ea") || return 1
			set -- exec_addr "$ea" "$stub" "$@"
		fi
	fi
	local -x SPDHOST_PART_XML_DIR="${SPDHOST_PART_XML_DIR-$(dump_meta_dir)}"
	echo "+ ${RUNNER[*]} ${prefix[*]} $*"
	"${RUNNER[@]}" "${prefix[@]}" "$@"
	local rc=$?
	echo "exit $rc"
	return "$rc"
}

read_only_ending() {
	case $BOOT_AFTER in
		reset|power-off) printf '%s\n' "$BOOT_AFTER" ;;
		*) printf '%s\n' power-off ;;
	esac
}
