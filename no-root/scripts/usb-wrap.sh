# shellcheck shell=bash
# Shared Termux OTG USB wrapper library for spdhost-usb and spd_dump-usb.
# Sourced, not executed. Callers set:
#   USB_WRAP_BIN            binary name (spdhost | spd_dump)
#   USB_WRAP_NAME           wrapper name (spdhost-usb | spd_dump-usb)
#   USB_WRAP_BUS_ENV        env var exported with chosen bus path
#   USB_WRAP_BUILD_HINT     one-line build hint shown if binary is missing
#   USB_WRAP_NOTIFY_DEFAULT 1 or 0 (SPD_USB_NOTIFY overrides)
#   USB_WRAP_SCRIPT_DIR     directory containing the caller wrapper
# then call: usb_wrap_main "$@"

usb_wrap_main() {
	export LC_NUMERIC=C
	local _bin_name=${USB_WRAP_BIN:?USB_WRAP_BIN required}
	local _wrap_name=${USB_WRAP_NAME:?USB_WRAP_NAME required}
	local _bus_env=${USB_WRAP_BUS_ENV:-SPD_USB_BUS}
	local _build_hint=${USB_WRAP_BUILD_HINT:-}
	local _notify_def=${USB_WRAP_NOTIFY_DEFAULT:-1}
	local _script_dir=${USB_WRAP_SCRIPT_DIR:?USB_WRAP_SCRIPT_DIR required}

	local _usb_pick=''
	if [[ -f $_script_dir/usb-pick.sh ]]; then
		_usb_pick=$_script_dir/usb-pick.sh
	elif [[ -f $_script_dir/../../scripts/usb-pick.sh ]]; then
		_usb_pick=$_script_dir/../../scripts/usb-pick.sh
	elif [[ -f $_script_dir/../share/spdhost/scripts/usb-pick.sh ]]; then
		_usb_pick=$_script_dir/../share/spdhost/scripts/usb-pick.sh
	fi
	if [[ -z $_usb_pick ]]; then
		echo "usb-pick.sh not found next to $_wrap_name" >&2
		exit 1
	fi
	# shellcheck source=usb-pick.sh
	source "$_usb_pick"

	_USB_WRAP_RUN=''
	_USB_WRAP_RCFILE=''
	_USB_WRAP_WL=0
	_usb_wrap_cleanup() {
		[[ -n ${_USB_WRAP_RUN:-} ]] && rm -f "$_USB_WRAP_RUN"
		[[ -n ${_USB_WRAP_RCFILE:-} ]] && rm -f "$_USB_WRAP_RCFILE"
		if (( ${_USB_WRAP_WL:-0} )); then
			_usb_wrap_bounded 3 termux-wake-unlock >/dev/null 2>&1 || true
		fi
	}
	trap _usb_wrap_cleanup EXIT

	if command -v timeout >/dev/null 2>&1; then
		_usb_wrap_bounded() { local t=$1; shift; timeout "$t" "$@"; }
	else
		_usb_wrap_bounded() { shift; "$@"; }
	fi

	# Monotonic-ish ms since script start (EPOCHREALTIME / %s%N / seconds*1000).
	local _usb_t0='' _usb_t0_sec=0
	_usb_wrap_init_clock() {
		if [[ -n ${EPOCHREALTIME-} ]]; then
			_usb_t0=$EPOCHREALTIME
		else
			local ns
			ns=$(date +%s%N 2>/dev/null) || ns=''
			if [[ $ns =~ ^[0-9]+$ && ${#ns} -ge 10 ]]; then
				_usb_t0=$ns
			else
				_usb_t0=0
				_usb_t0_sec=$SECONDS
			fi
		fi
	}
	_usb_wrap_now_ms() {
		if [[ -n ${EPOCHREALTIME-} ]]; then
			awk -v t="$EPOCHREALTIME" -v t0="${_usb_t0:-0}" 'BEGIN { printf "%d", (t - t0) * 1000 }'
			return
		fi
		local ns
		ns=$(date +%s%N 2>/dev/null) || ns=''
		if [[ $ns =~ ^[0-9]+$ && ${#ns} -ge 10 ]]; then
			awk -v t="$ns" -v t0="${_usb_t0:-0}" 'BEGIN { printf "%d", (t - t0) / 1e6 }'
			return
		fi
		awk -v t="$SECONDS" -v t0="${_usb_t0_sec:-0}" 'BEGIN { printf "%d", (t - t0) * 1000 }'
	}
	_usb_wrap_init_clock

	_usb_wrap_log() {
		printf 'usb: %s @%sms\n' "$*" "$(_usb_wrap_now_ms)" >&2
	}

	if ! command -v termux-usb >/dev/null 2>&1; then
		echo "termux-usb is not on PATH. Install Termux:API from F-Droid and: pkg install termux-api" >&2
		exit 1
	fi

	local notify_on=$_notify_def
	[[ ${SPD_USB_NOTIFY:-$_notify_def} == 0 ]] && notify_on=0
	[[ ${SPD_USB_NOTIFY:-$_notify_def} == 1 ]] && notify_on=1
	_usb_wrap_toast() {
		(( notify_on )) || return 0
		command -v termux-toast >/dev/null 2>&1 &&
			_usb_wrap_bounded 3 termux-toast -s "$1" >/dev/null 2>&1 || true
	}
	_usb_wrap_vibrate() {
		(( notify_on )) || return 0
		command -v termux-vibrate >/dev/null 2>&1 &&
			_usb_wrap_bounded 3 termux-vibrate -d "${1:-150}" >/dev/null 2>&1 || true
	}

	# Prefer a binary next to this package, then PATH.
	local bin='' cand
	for cand in \
		"$_script_dir/../$_bin_name" \
		"$PWD/$_bin_name" \
		"$PWD/../$_bin_name" \
		"$(type -P "$_bin_name" 2>/dev/null || true)"
	do
		[[ -n $cand && -x $cand && -f $cand ]] || continue
		bin=$(cd "$(dirname "$cand")" && printf '%s/%s\n' "$(pwd)" "$(basename "$cand")")
		break
	done
	if [[ -z $bin ]]; then
		echo "$_bin_name not found next to this tree or on PATH." >&2
		[[ -n $_build_hint ]] && echo "$_build_hint" >&2
		exit 1
	fi

	local dev=''
	if [[ ${1:-} == /dev/bus/usb/* ]]; then
		dev=$1
		shift
		if [[ ${1:-} == -- ]]; then
			shift
		fi
	fi

	if [[ $# -eq 0 ]]; then
		echo "usage: $_wrap_name [/dev/bus/usb/N/M] -- <$_bin_name commands>" >&2
		exit 2
	fi

	# B2-7.2: take the wake lock BEFORE the wait loop (off Allow->spawn critical path),
	# after binary and usage validation so errors never grab a lock.
	if [[ ${SPD_WAKE_LOCK:-1} != 0 ]] && command -v termux-wake-lock >/dev/null 2>&1; then
		_usb_wrap_bounded 3 termux-wake-lock >/dev/null 2>&1 && _USB_WRAP_WL=1 || true
	fi

	# Probe -E support once, early — before wait — so find->-e has no extra work.
	local -a envflag=()
	local usage
	usage=$(_usb_wrap_bounded 5 termux-usb -h 2>&1 || true)
	if [[ $usage =~ (^|[^A-Za-z0-9_-])-E([^A-Za-z0-9_-]|$) ]]; then
		envflag=(-E)
	fi

	# Pre-build launcher + rcfile before the wait ends.
	local tmpdir=''
	if [[ -n ${TMPDIR:-} ]]; then
		tmpdir=$TMPDIR
	elif [[ -n ${PREFIX:-} && -d $PREFIX/tmp ]]; then
		tmpdir=$PREFIX/tmp
	elif [[ -d /data/data/com.termux/files/usr/tmp ]]; then
		tmpdir=/data/data/com.termux/files/usr/tmp
	else
		tmpdir=/tmp
	fi
	mkdir -p "$tmpdir"
	_USB_WRAP_RUN=$(mktemp "$tmpdir/${_bin_name}-run.XXXXXX")
	_USB_WRAP_RCFILE=$(mktemp "$tmpdir/${_bin_name}-rc.XXXXXX")
	if [[ $_USB_WRAP_RUN == *[[:space:]]* || $_USB_WRAP_RCFILE == *[[:space:]]* ]]; then
		echo "temp directory path contains whitespace: $tmpdir (set TMPDIR to a plain path)" >&2
		exit 1
	fi
	: > "$_USB_WRAP_RCFILE"

	local bash_bin
	bash_bin=$(command -v bash)
	{
		printf '#!%s\n' "$bash_bin"
		printf 'export LC_NUMERIC=C\n'
		printf 'exec 1>&2\n'
		printf 'fd=${TERMUX_USB_FD:-${1:-}}\n'
		printf 'if [ -z "$fd" ]; then\n'
		printf '\techo "%s: termux-usb gave no file descriptor" >&2\n' "$_wrap_name"
		printf '\techo 97 > %q\n\texit 97\nfi\n' "$_USB_WRAP_RCFILE"
		printf '_t0=%q\n' "${_usb_t0}"
		printf 'if [ -n "${EPOCHREALTIME-}" ]; then\n'
		printf '\t_ms=$(awk -v t="$EPOCHREALTIME" -v t0="$_t0" '\''BEGIN { printf "%%d", (t - t0) * 1000 }'\'')\n'
		printf 'elif _ns=$(date +%%s%%N 2>/dev/null) && [[ $_ns =~ ^[0-9]+$ && ${#_ns} -ge 10 ]]; then\n'
		printf '\t_ms=$(awk -v t="$_ns" -v t0="$_t0" '\''BEGIN { printf "%%d", (t - t0) / 1e6 }'\'')\n'
		printf 'else\n'
		printf '\t_ms=$((SECONDS * 1000))\n'
		printf 'fi\n'
		printf 'echo "usb: child start fd=$fd @${_ms}ms" >&2\n'
		printf '%q --usb-fd "$fd"' "$bin"
		printf ' %q' "$@"
		printf '\n'
		printf 'rc=$?\n'
		printf 'echo "$rc" > %q\n' "$_USB_WRAP_RCFILE"
		printf 'exit "$rc"\n'
	} > "$_USB_WRAP_RUN"
	chmod +x "$_USB_WRAP_RUN"
	if ! "$bash_bin" -n "$_USB_WRAP_RUN"; then
		echo "generated launcher failed a syntax check:" >&2
		cat "$_USB_WRAP_RUN" >&2
		exit 1
	fi

	local list_to=${SPD_USB_LIST_TIMEOUT:-8}
	[[ $list_to =~ ^[0-9]+$ ]] && (( 10#$list_to >= 1 )) || list_to=8
	list_to=$((10#$list_to))

	local -a devs=()
	local list_timeouts=0
	_usb_wrap_poll_devs() {
		local out rc=0
		out=$(_usb_wrap_bounded "$list_to" termux-usb -l 2>/dev/null) || rc=$?
		if (( rc == 124 )) || { (( rc != 0 )) && [[ -z $out ]]; }; then
			list_timeouts=$((list_timeouts + 1))
			USB_PATHS=()
			# shellcheck disable=SC2034
			USB_VIDS=()
			devs=()
			return 0
		fi
		list_timeouts=0
		usb_parse_list "$out"
		devs=()
		if (( ${#USB_PATHS[@]} )); then
			devs=("${USB_PATHS[@]}")
		fi
		return 0
	}

	_usb_wrap_api_hint() {
		echo "termux-usb did not answer. Check that:" >&2
		echo "  - the Termux:API app is installed from the same source as Termux (F-Droid)" >&2
		echo "  - you opened the Termux:API app once, and battery optimisation is off for it" >&2
		echo "  - the package is installed: pkg install termux-api" >&2
	}

	local attached_grace=${SPD_USB_ATTACHED_GRACE:-0}
	[[ $attached_grace =~ ^[0-9]+$ ]] || attached_grace=0
	attached_grace=$((10#$attached_grace))

	if [[ -z $dev ]]; then
		local wait_s=${SPD_USB_WAIT:-90}
		[[ $wait_s =~ ^[0-9]+$ ]] || wait_s=90
		wait_s=$((10#$wait_s))
		echo "Waiting up to ${wait_s} seconds. Plug the target in NOW." >&2
		echo "Hold its download-mode keys (volume down on most models; some use volume up, both, or a boot key) until this line changes." >&2
		echo "When the permission dialog appears, tap OK immediately." >&2

		_usb_wrap_poll_devs
		# shellcheck disable=SC2034
		USB_BASE=("${USB_PATHS[@]+"${USB_PATHS[@]}"}")
		local -a base=("${devs[@]+"${devs[@]}"}")
		if (( ${#base[@]} > 0 )); then
			printf 'already attached (a single device with no vendor id, or the only vendor 1782, can be used): %s\n' "${base[*]}" >&2
		fi

		local start=$SECONDS deadline=$((SECONDS + wait_s)) poll_at left first_poll=1
		# shellcheck disable=SC2034
		USB_START=$start
		# shellcheck disable=SC2034
		USB_GRACE=$attached_grace
		while (( first_poll || SECONDS < deadline )); do
			first_poll=0
			poll_at=$(usb_now_ms)
			_usb_wrap_poll_devs
			if (( list_timeouts >= 3 )); then
				echo >&2
				_usb_wrap_api_hint
				exit 1
			fi
			usb_decide
			if [[ $USB_ACTION == take ]]; then
				dev=$USB_CHOSEN
				echo >&2
				case $USB_TAKE_WHY in
					unisoc)
						echo "found $dev (vendor 1782; other USB devices left alone)" >&2
						;;
					warm)
						echo "using already attached $dev" >&2
						;;
					*)
						echo "found $dev" >&2
						;;
				esac
				# Do not fire termux-vibrate/termux-toast here: any Termux:API Binder
				# IPC right before `termux-usb -r -e` races with the USB dialog.
				break
			fi
			if [[ $USB_ACTION == fail ]]; then
				usb_print_fail "$_wrap_name"
				exit 1
			fi
			(( SECONDS < deadline )) || break
			left=$((deadline - SECONDS))
			printf '\rstill waiting (%ds) ' "$left" >&2
			usb_pace_since "$poll_at" 300
		done
		echo >&2
		if [[ -z $dev ]]; then
			_usb_wrap_toast "$_bin_name: no device found"
			if (( ${#base[@]} > 1 )); then
				echo "several USB devices are attached and none is new:" >&2
				printf '  %s\n' "${base[@]}" >&2
				echo "pass the right one: $_wrap_name /dev/bus/usb/N/M -- <commands>" >&2
				if (( ${USB_SAW_OTHER:-0} )); then
					echo "A device that did appear is not vendor 1782 (not the download-mode phone)." >&2
				fi
			else
				echo "no USB device appeared. The BootROM only stays up a few seconds;" >&2
				echo "run this again and plug in while this wait is counting." >&2
				if (( ${USB_SAW_OTHER:-0} )); then
					echo "A device that did appear is not vendor 1782 (not the download-mode phone)." >&2
				fi
			fi
			exit 1
		fi
	fi

	_usb_wrap_log "listed $dev"

	export "$_bus_env=$dev"
	local -a reqflag=(-r)
	if [[ ${SPD_USB_SKIP_REQUEST:-0} == 1 ]]; then
		reqflag=()
	fi
	_usb_wrap_log "termux-usb -e start"
	local term_rc=0 rc=''
	set +e
	termux-usb ${reqflag[@]+"${reqflag[@]}"} ${envflag[@]+"${envflag[@]}"} -e "$_USB_WRAP_RUN" "$dev"
	term_rc=$?
	set -e

	rc=$(cat "$_USB_WRAP_RCFILE" 2>/dev/null || true)
	if [[ -z $rc ]]; then
		_usb_wrap_toast "$_bin_name: failed to start"
		echo "$_bin_name never started (termux-usb exit $term_rc). Look at the message above:" >&2
		echo "  Permission denied / timeout: tap OK on the dialog within 30 seconds." >&2
		echo "  No such device: the device left download mode; replug and retry." >&2
		echo "  Open device failed: replug the cable and retry." >&2
		exit 1
	fi
	if [[ $rc == 97 ]]; then
		echo "termux-usb ran the launcher without a file descriptor." >&2
		echo "Update the package: pkg upgrade termux-api" >&2
	fi
	if [[ $rc == 0 ]]; then
		_usb_wrap_vibrate 60
		_usb_wrap_toast "$_bin_name: done"
	else
		_usb_wrap_vibrate 300
		_usb_wrap_toast "$_bin_name: exited with an error"
	fi
	exit "$rc"
}
