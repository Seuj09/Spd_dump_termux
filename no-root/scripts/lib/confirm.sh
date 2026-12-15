# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Brick-adjacent: never pass --yes for misc/reboot/wipe. The menu's typed
# confirm on its own TTY is THE gate. On "yes" it sets MISC_CONFIRM_TOKEN to
# the sha256 of the exact bytes spdhost will write to misc; guarded_misc_session
# passes it as --confirm-token (spdhost hashes what it is about to write and
# refuses on any mismatch). spdhost never prompts again: under termux-usb -e
# its prompt would be invisible (stderr is buffered until exit).
MISC_CONFIRM_TOKEN=

# sha256 of the 2048-byte BCB spdhost builds for reboot-recovery (kind 0) /
# reboot-fastboot (kind 1): "boot-recovery" at 0, "recovery\n--fastboot\n"
# at 0x40 for fastboot, zero elsewhere (same bytes as misc/misc-*.bin).
misc_bcb_sha256() {
	if [[ $1 == reboot-fastboot ]]; then
		{ printf 'boot-recovery'; head -c $((0x40 - 13)) /dev/zero
		  printf 'recovery\n--fastboot\n'; head -c $((0x800 - 0x40 - 20)) /dev/zero; }
	else
		{ printf 'boot-recovery'; head -c $((0x800 - 13)) /dev/zero; }
	fi | sha256sum | awk '{print $1}'
}

# Read one typed answer; "yes" with trailing CR/LF/space/tab accepted.
# Sets MISC_CONFIRM_TOKEN=$2 on yes; prints "menu: not confirmed" otherwise.
menu_typed_yes() {
	local prompt=$1 token=$2 reply
	MISC_CONFIRM_TOKEN=
	if ! read -r -p "$prompt" reply; then
		reply=
	fi
	while [[ $reply == *[$' \t\r\n'] ]]; do reply=${reply%?}; done
	if [[ $reply != yes ]]; then
		echo "menu: not confirmed"
		return 1
	fi
	MISC_CONFIRM_TOKEN=$token
	return 0
}

confirm_misc_write() {
	local kind=$1 misc=$2 digest
	MISC_CONFIRM_TOKEN=
	if [[ ! -t 0 ]]; then
		echo "refusing to write misc without a TTY (no silent --yes)" >&2
		return 1
	fi
	digest=$(sha256sum "$misc" | awk '{print $1}')
	echo "About to write $(stat -c %s "$misc") bytes to partition 'misc' ($kind), then reset."
	echo "misc image sha256: $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	menu_typed_yes "type yes to write misc: " "$digest"
}

# Louder prompt for wipe BCB (recovery --wipe_data). Does NOT erase persist/userdata partitions.
confirm_wipe_userdata() {
	local misc=$1 digest
	MISC_CONFIRM_TOKEN=
	if [[ ! -t 0 ]]; then
		echo "refusing wipe-userdata without a TTY (no silent --yes)" >&2
		return 1
	fi
	local sz
	sz=$(stat -c %s "$misc" 2>/dev/null || echo 0)
	if (( sz != 2048 )); then
		echo "refusing wipe: $misc is $sz bytes; a wipe BCB is exactly 2048." >&2
		return 1
	fi
	digest=$(sha256sum "$misc" | awk '{print $1}')
	if [[ $digest != "$MISC_WIPE_SHA" ]]; then
		echo "refusing wipe: $misc sha256 $digest is not the shipped misc-wipe.bin." >&2
		return 1
	fi
	echo "WARNING: This writes a recovery --wipe_data BCB to misc ($sz bytes), then reset."
	echo "Recovery will ERASE USERDATA on the next boot. It does not erase persist here."
	echo "misc-wipe.bin sha256: $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path and destroy user data."
	menu_typed_yes "type yes to erase userdata via recovery: " "$digest"
}

# Typed confirm for in-process reboot-recovery / reboot-fastboot.
confirm_reboot_cmd() {
	local kind=$1 digest
	MISC_CONFIRM_TOKEN=
	if [[ ! -t 0 ]]; then
		echo "refusing $kind without a TTY (no silent --yes)" >&2
		return 1
	fi
	digest=$(misc_bcb_sha256 "$kind")
	echo "About to run $kind: write exactly 2048 bytes to misc, then reset."
	echo "BCB sha256: $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	menu_typed_yes "type yes to continue: " "$digest"
}

# Navigation only. y/yes runs the option that was just picked. Enter, n, or
# anything else returns to the menu. This does not replace confirm_action
# or confirm_dangerous: those still require the full word before any write.
continue_choice() {
	local what=$1 reply
	echo "Picked: $what"
	if ! read -r -p "y = continue, n = back to the menu [n]: " reply; then
		echo "Back to the menu."
		return 1
	fi
	while [[ $reply == *[$' \t\r\n'] ]]; do reply=${reply%?}; done
	case ${reply,,} in
		y|yes) return 0 ;;
	esac
	echo "Back to the menu."
	return 1
}

# Typed yes for actions that do not write misc (system reboot, power off).
confirm_action() {
	local prompt=$1 reply
	if [[ ! -t 0 ]]; then
		echo "refusing without a TTY (no silent confirm)" >&2
		return 1
	fi
	if ! read -r -p "$prompt" reply; then
		reply=
	fi
	while [[ $reply == *[$' \t\r\n'] ]]; do reply=${reply%?}; done
	if [[ $reply != yes ]]; then
		echo "menu: not confirmed"
		return 1
	fi
}

# Unlock, verity, and FRP. The word yes is not enough. spdhost asks again.
confirm_dangerous() {
	local prompt=$1 reply
	if [[ ! -t 0 ]]; then
		echo "DANGEROUS: refusing without a TTY. Typing yes is not accepted. Nothing sent." >&2
		return 1
	fi
	echo "DANGEROUS. The next step can leave the phone unable to boot or wipe FRP."
	echo "The word yes does nothing here."
	if ! read -r -p "$prompt" reply; then
		reply=
	fi
	while [[ $reply == *[$' \t\r\n'] ]]; do reply=${reply%?}; done
	if [[ $reply != dangerous ]]; then
		echo "menu: not confirmed; nothing sent"
		return 1
	fi
}
