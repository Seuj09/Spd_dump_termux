# shellcheck shell=bash disable=SC2034
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Subtle ANSI palette, strictly disabled on non-TTY, NO_COLOR, or dumb terminals.
ui_init_colors() {
	if [[ -t 1 && -z ${NO_COLOR:-} && ${TERM:-dumb} != dumb ]]; then
		C_RESET=$'\033[0m'
		C_BOLD=$'\033[1m'
		C_DIM=$'\033[2m'
		C_CYAN=$'\033[36m'
		C_GREEN=$'\033[32m'
		C_YELLOW=$'\033[33m'
		C_RED=$'\033[31m'
		C_MAGENTA=$'\033[35m'
	else
		C_RESET=""
		C_BOLD=""
		C_DIM=""
		C_CYAN=""
		C_GREEN=""
		C_YELLOW=""
		C_RED=""
		C_MAGENTA=""
	fi
}
ui_init_colors

# Run a command under a wall-clock limit (uses timeout when available, else a bash watchdog).
bounded() {
	local t=$1 pid wd rc
	shift
	if command -v timeout >/dev/null 2>&1; then
		timeout "$t" "$@"
		return $?
	fi
	"$@" &
	pid=$!
	( sleep "$t"; kill -TERM "$pid" 2>/dev/null ) &
	wd=$!
	wait "$pid" 2>/dev/null
	rc=$?
	kill -TERM "$wd" 2>/dev/null
	wait "$wd" 2>/dev/null
	return $rc
}

# UI delay; always returns 0 so non-interactive stdin does not abort callers.
pause() {
	read -r -p "Press Enter to continue..." _
	return 0
}

# Interactive pause that propagates EOF as non-zero (for multi-step recovery flows).
pause_abortable() {
	read -r -p "Press Enter to continue..." _
}

cls() {
	printf '\033[2J\033[H'
}

# Strip leading and trailing whitespace (including CR/LF).
trim_ws() {
	local s=$1
	s=${s#"${s%%[![:space:]]*}"}
	s=${s%"${s##*[![:space:]]}"}
	printf '%s' "$s"
}

# Prompt for yes/no (default No). Returns 0 on y/yes, 1 otherwise.
ask_yn() {
	local prompt=$1 reply
	read -r -p "$prompt" reply || reply=
	reply=$(trim_ws "$reply")
	case ${reply,,} in
		y|yes) return 0 ;;
	esac
	return 1
}

fmt_size() {
	local n=$1 i=0 d=1 t
	local -a u=(B K M G T)
	if [[ ! $n =~ ^[0-9]+$ ]]; then
		printf '%s' "$n"
		return
	fi
	while (( i < 4 && n >= d * 1024 )); do
		d=$((d * 1024))
		i=$((i + 1))
	done
	if (( i == 0 )); then
		printf '%dB' "$n"
	elif (( n % d == 0 )); then
		printf '%d%s' $((n / d)) "${u[i]}"
	else
		t=$(( (n * 10 + d / 2) / d ))
		printf '%d.%d%s' $((t / 10)) $((t % 10)) "${u[i]}"
	fi
}

# Query `spdhost --dry-run caps` (never opens USB).
spdhost_caps() {
	local bin out
	bin=$(resolve_spdhost_bin 2>/dev/null) || return 1
	[[ -n $bin ]] || return 1
	out=$("$bin" --dry-run caps 2>/dev/null) || return 1
	[[ $out == caps_format=1$'\n'* && $out == *$'\n'end ]] || return 1
	printf '%s\n' "$out"
}

spdhost_has_cap() {
	local out
	out=$(spdhost_caps) || return 1
	[[ $'\n'$out$'\n' == *$'\n'"cap=$1"$'\n'* ]]
}

require_spdhost_cap() {
	local cap=$1 label=${2:-$1}
	spdhost_has_cap "$cap" && return 0
	echo "This spdhost binary does not support '$label' (missing cap=$cap)." >&2
	echo "Upgrade or rebuild spdhost (make -C no-root) and try again." >&2
	return 1
}

spdhost_has_image_tools() {
	spdhost_has_cap image-tools
}

spdhost_has_unpac() {
	spdhost_has_cap unpac
}

resolve_spdhost_bin() {
	local cand
	if [[ -n ${SPDHOST_BIN:-} ]]; then
		[[ -f $SPDHOST_BIN && -x $SPDHOST_BIN ]] || return 1
		(cd "$(dirname "$SPDHOST_BIN")" && printf '%s/%s\n' "$(pwd)" "$(basename "$SPDHOST_BIN")")
		return 0
	fi
	for cand in \
		"$MENU_SCRIPT_DIR/../spdhost" \
		"$PWD/spdhost" \
		"$PWD/../spdhost" \
		"$(type -P spdhost 2>/dev/null || true)"
	do
		[[ -n $cand && -x $cand && -f $cand ]] || continue
		(cd "$(dirname "$cand")" && printf '%s/%s\n' "$(pwd)" "$(basename "$cand")")
		return 0
	done
	return 1
}

spd_tmpdir() {
	local d
	for d in "${TMPDIR:-}" "${PREFIX:+$PREFIX/tmp}" /tmp; do
		[[ -n $d && -d $d && -w $d ]] && { printf '%s\n' "$d"; return 0; }
	done
	return 1
}
