# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

MISC_CONFIRM_TOKEN=

# sha256 of the 2048-byte BCB spdhost builds for reboot-recovery / reboot-fastboot.
misc_bcb_sha256() {
	if [[ $1 == reboot-fastboot ]]; then
		{ printf 'boot-recovery'; head -c $((0x40 - 13)) /dev/zero
		  printf 'recovery\n--fastboot\n'; head -c $((0x800 - 0x40 - 20)) /dev/zero; }
	else
		{ printf 'boot-recovery'; head -c $((0x800 - 13)) /dev/zero; }
	fi | sha256sum | awk '{print $1}'
}

# Require an exact typed word on a TTY. Never allows silent confirmation.
confirm_typed_word() {
	local word=$1 prompt=$2
	local notty=${3:-"refusing without a TTY (no silent confirm)"}
	local fail=${4:-"menu: not confirmed"}
	local reply
	if [[ ! -t 0 ]]; then
		echo "$notty" >&2
		return 1
	fi
	read -r -p "$prompt" reply || reply=
	reply=$(trim_ws "$reply")
	if [[ $reply != "$word" ]]; then
		echo "$fail"
		return 1
	fi
	return 0
}

menu_typed_yes() {
	local prompt=$1 token=$2
	MISC_CONFIRM_TOKEN=
	confirm_typed_word yes "$prompt" || return 1
	MISC_CONFIRM_TOKEN=$token
	return 0
}

confirm_action() {
	confirm_typed_word yes "$1"
}

confirm_dangerous() {
	local prompt=$1
	if [[ ! -t 0 ]]; then
		echo "DANGEROUS: refusing without a TTY. Typing yes is not accepted. Nothing sent." >&2
		return 1
	fi
	echo "DANGEROUS. The next step can leave the phone unable to boot or wipe FRP."
	echo "The word yes does nothing here."
	confirm_typed_word dangerous "$prompt" \
		"DANGEROUS: refusing without a TTY. Typing yes is not accepted. Nothing sent." \
		"menu: not confirmed; nothing sent"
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

confirm_wipe_userdata() {
	local misc=$1 digest sz
	MISC_CONFIRM_TOKEN=
	if [[ ! -t 0 ]]; then
		echo "refusing wipe-userdata without a TTY (no silent --yes)" >&2
		return 1
	fi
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
	echo "WARNING: Writes a 2048-byte recovery --wipe_data BCB to misc, then resets."
	echo "Recovery will ERASE USERDATA on next boot (does not erase persist)."
	echo "misc-wipe.bin sha256: $digest"
	menu_typed_yes "type yes to erase userdata via recovery: " "$digest"
}

confirm_reboot_cmd() {
	local kind=$1 digest
	MISC_CONFIRM_TOKEN=
	if [[ ! -t 0 ]]; then
		echo "refusing $kind without a TTY (no silent --yes)" >&2
		return 1
	fi
	digest=$(misc_bcb_sha256 "$kind")
	echo "About to run $kind: write 2048 bytes to misc, then reset."
	echo "BCB sha256: $digest"
	echo "Wrong chip/FDL or a mis-click can soft-brick the boot path."
	menu_typed_yes "type yes to continue: " "$digest"
}
