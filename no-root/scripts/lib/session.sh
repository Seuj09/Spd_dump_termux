# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

ready() {
	local ea
	# Fail before the plug-in wait. run_session checks again.
	ea=$(exec_addr_value) || ea=
	if [[ -n $ea ]]; then
		exec_stub_present "$ea" || return 1
	fi
	echo
	echo "Power the target off. Leave it unplugged. This phone is the USB host (OTG)."
	echo "Press Enter. The next step waits 90 seconds."
	echo "Only after it says 'Plug the target in NOW', hold the download-mode keys and connect the cable"
	echo "(volume down on most Unisoc phones; some use volume up, both volume keys, or a boot key)."
	echo "Tap OK on the permission dialog as soon as it appears."
	echo "The first try often misses the BootROM window. Unplug, run the same action, and plug in again."
	echo "Cold-unplug ≥5 s between sessions. Success once does not make later tries stickier without a replug."
	pause
}

# Effective exec_addr: env SPDHOST_EXEC_ADDR, else config EXEC_ADDR, else the
# chip's default -- and with no chip (SOC unset) none at all. Prints nothing
# when disabled (0/off/empty).
exec_addr_value() {
	local v
	if [[ -n ${SPDHOST_EXEC_ADDR+set} ]]; then
		v=$SPDHOST_EXEC_ADDR
	elif [[ -n $EXEC_ADDR ]]; then
		v=$EXEC_ADDR
	elif [[ -n ${SOC:-} ]]; then
		v=$EXEC_ADDR_DEFAULT
	else
		# L6: no chip chosen, no stub. The old default was ums9230's
		# 0x65015f08 whatever the phone was.
		v=0
	fi
	case $v in
		''|0|off|OFF|0x0|0X0) return 0 ;;
	esac
	printf '%s\n' "$v"
}

# custom_exec_no_verify_<hex>.bin for exec_addr, same name spdhost looks up.
# Fail here, before the plug-in wait, when the stub is not on disk or does not
# go with the chosen chip / FDL1 address. Prints the path on stdout; the
# caller passes it to spdhost as exec_addr's FILE.
exec_stub_path() {
	local ea=$1 hex name d chip here
	local -a places=()
	[[ $ea =~ ^0[xX][0-9a-fA-F]+$ ]] || return 1
	hex=$(printf '%x' "$((ea))" 2>/dev/null) || return 1
	name="custom_exec_no_verify_${hex}.bin"
	# L6: a stub is looked up only under fdl/<its chip>/. The chip is the one
	# the address belongs to; a chosen SOC that disagrees is refused (M4).
	chip=$(exec_soc_name "$ea")
	if [[ -z $chip ]]; then
		echo "no $name: exec_addr $ea is no shipped chip's stub address (stubs live in fdl/<chip>/)." >&2
		echo "Set SPDHOST_EXEC_ADDR=0 to use BSL EXEC, or pick the chip in option 3." >&2
		return 1
	fi
	if [[ -n ${SOC:-} && $SOC != "$chip" ]]; then
		echo "refusing: exec_addr $ea is the $chip stub but the chip is $SOC (option 3)." >&2
		return 1
	fi
	# G3: no chip picked means no stub. A saved EXEC_ADDR alone (hex mode used
	# to save ums9230's second stub for any FDL1 at 0x65000800, which newer
	# chips share) is not a reason to send a BootROM stub. SPDHOST_EXEC_ADDR
	# is the explicit expert override and is still honoured.
	if [[ -z ${SOC:-} && -z ${SPDHOST_EXEC_ADDR+set} ]]; then
		echo "refusing: exec_addr $ea is the $chip stub, but no chip is picked (option 3)." >&2
		echo "Pick the chip in option 3, set EXEC_ADDR to 0 there ([4] another chip), or set SPDHOST_EXEC_ADDR to send it anyway." >&2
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

# The check on its own, for callers that only want "is it there?" (hex mode,
# the package test): the path goes to /dev/null, the guidance still shows.
exec_stub_present() { exec_stub_path "$@" >/dev/null; }

run_session() {
	local -a prefix=(--timeout "${SPDHOST_TIMEOUT:-3000}")
	local ea stub
	if [[ ${SPDHOST_VERBOSE:-} == 1 ]]; then
		prefix+=(--verbose)
	fi
	# Optional chunk size (decimal or 0x hex), e.g. SPDHOST_STEP=0xf800.
	if [[ -n ${SPDHOST_STEP:-} ]]; then
		prefix+=(--step "$SPDHOST_STEP")
	fi
	# Leading --flags from the caller (e.g. --keep-going) are spdhost options.
	while [[ ${1:-} == --* ]]; do
		prefix+=("$1")
		shift
	done
	# Every BootROM fdl flow starts with FDL1: put exec_addr in front of it,
	# with the stub's own path from fdl/<chip>/ (exec_stub_path).
	if [[ ${1:-} == fdl ]]; then
		ea=$(exec_addr_value) || ea=
		if [[ -n $ea ]]; then
			stub=$(exec_stub_path "$ea") || return 1
			set -- exec_addr "$ea" "$stub" "$@"
		fi
	fi
	# spdhost leaves partition_<unixtime>.xml behind every time it reads the
	# partition table, the way spd_dump does -- but into the folder we point it
	# at, so it lands with the dumps instead of in whatever directory the menu
	# ran from. That is the file a repartition edit is made from, and having it
	# appear without asking is the point. SPDHOST_PART_XML_DIR= (empty) turns
	# the copy off for a caller that does not want it.
	# Side XML + sprdpart.bin go under DUMP_DIR/meta/ (image files stay in DUMP_DIR).
	local -x SPDHOST_PART_XML_DIR="${SPDHOST_PART_XML_DIR-$(dump_meta_dir)}"
	echo "+ ${RUNNER[*]} ${prefix[*]} $*"
	"${RUNNER[@]}" "${prefix[@]}" "$@"
	local rc=$?
	echo "exit $rc"
	return "$rc"
}

# L2: how a READ-ONLY session ends. A session that stops after its last read
# used to leave the phone sitting in FDL2 (screen on, battery draining, no way
# out but a forced restart). It now ends like every other session: with the
# configured ending when that is reset or power-off, and with power-off when
# the ending is recovery/fastbootd -- those write misc, and a read-only session
# writes nothing.
read_only_ending() {
	case $BOOT_AFTER in
		reset|power-off) printf '%s\n' "$BOOT_AFTER" ;;
		*) printf '%s\n' power-off ;;
	esac
}
