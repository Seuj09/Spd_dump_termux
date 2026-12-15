# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.

# Run a command under a wall-clock limit.
#
# `timeout` is used when present. The fallback is a bash watchdog rather than a
# bare exec, because termux-usb -l can block forever when the Termux:API app is
# missing or was killed by battery optimisation, and a bare fallback would turn
# a diagnostic probe into an unbounded hang. Never write this as
# `command -v timeout && timeout 5 cmd || cmd`: when the bounded call is present
# but merely *fails*, that form runs the unbounded one anyway.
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

pause() {
	# Explicit return 0: this is a UI delay, not a readiness signal. Without
	# it, pause's own exit status (read's status) becomes this function's
	# implicit return value, and read fails (EOF) whenever stdin is not an
	# interactive terminal. ready() ends with a call to pause(), and every
	# session-starting function now gates on `ready || return 1` — so a
	# non-interactive stdin would make every one of those silently report
	# "not ready" and abort, even though nothing about the device or the
	# exec stub was actually checked at that point. Verified: this is what
	# took tests/menu-dump.sh from 46/47 to 12/47 passing before this line
	# was added back.
	read -r -p "Press Enter to continue..." _
	return 0
}

cls() {
	printf '\033[2J\033[H'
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
		((i++))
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

# P0-2: what the resolved spdhost can do, from `spdhost caps` (README,
# "spdhost caps"), not from its usage text. Prints the caps lines, or fails
# when the build has no caps (an spdhost older than caps) or answers anything
# but caps_format=1 ... end. --dry-run in front is belt and braces: a build
# without caps then treats `caps` as an unknown dry-run command, so even an
# old binary never opens USB for this.
spdhost_caps() {
	local bin out
	bin=$(resolve_spdhost_bin 2>/dev/null) || return 1
	[[ -n $bin ]] || return 1
	out=$("$bin" --dry-run caps 2>/dev/null) || return 1
	[[ $out == caps_format=1$'\n'* && $out == *$'\n'end ]] || return 1
	printf '%s\n' "$out"
}

# spdhost_has_cap NAME: true when `spdhost caps` lists cap=NAME. A build
# without caps has none, so the caller takes its older-build path (release
# tool fallback for the image tools, a clear refusal for unpac).
spdhost_has_cap() {
	local out
	out=$(spdhost_caps) || return 1
	[[ $'\n'$out$'\n' == *$'\n'"cap=$1"$'\n'* ]]
}

# True when the resolved spdhost has the offline image tools, so an older
# spdhost build falls back to the release binary instead of failing mid-unlock.
spdhost_has_image_tools() {
	spdhost_has_cap image-tools
}

# True when the resolved spdhost has the built-in PAC reader (caps lists
# unpac), so an older spdhost degrades to a clear message instead of failing
# in the middle of an extract.
spdhost_has_unpac() {
	spdhost_has_cap unpac
}

# Absolute path to the spdhost binary, mirroring scripts/spdhost-usb's own
# resolver, so --self-test runs the same build the wrapper would actually
# launch (not a stale PATH copy from an older install).
resolve_spdhost_bin() {
	local script_dir cand
	# Explicit override first: tests point this at the binary they built, and a
	# user can run a spdhost kept outside this tree (e.g. an older release).
	if [[ -n ${SPDHOST_BIN:-} ]]; then
		[[ -f $SPDHOST_BIN && -x $SPDHOST_BIN ]] || return 1
		(cd "$(dirname "$SPDHOST_BIN")" && printf '%s/%s\n' "$(pwd)" "$(basename "$SPDHOST_BIN")")
		return 0
	fi
	script_dir=$(cd "$(dirname "$0")" && pwd)
	for cand in \
		"$script_dir/../spdhost" \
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

# Writable temp directory, resolved the same way scripts/spdhost-usb does:
# TMPDIR, else Termux's $PREFIX/tmp, else /tmp. A stock Termux has no /tmp.
spd_tmpdir() {
	local d
	for d in "${TMPDIR:-}" "${PREFIX:+$PREFIX/tmp}" /tmp; do
		[[ -n $d && -d $d && -w $d ]] && { printf '%s\n' "$d"; return 0; }
	done
	return 1
}
