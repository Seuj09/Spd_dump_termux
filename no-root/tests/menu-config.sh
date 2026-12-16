#!/usr/bin/env bash
# Menu config consistency (chip vs addresses) and the bounded-probe watchdog.
#
# Three defects this covers, all in scripts/menu.sh:
#
#  1. The saved config keeps SOC and the loader/exec addresses as independent
#     fields, but those addresses are a pure function of the chip. A file left
#     over from another chip -- ums9230 Infinix loaders with sc9863a's
#     0x5000/0x4ee8, the exact mix seen on this box -- used to load clean and
#     reach a session. config_chip_check() now refuses that (the loader *path*
#     is the evidence) and repairs addresses that are merely stale, and
#     need_loaders() is what stops every option until option 3 fixes it.
#  2. `[Enter]` at the manual loader prompt used to keep the previous chip's
#     SOC, which is how the mix above got written in the first place.
#  3. bounded()'s fallback: with `timeout` absent, `command -v timeout &&
#     timeout 5 cmd || cmd` runs the *unbounded* cmd -- an unbounded hang in a
#     diagnostic probe. The tests below run with `timeout` removed from PATH.
#
# Usage (from no-root/): tests/menu-config.sh
set -uo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
pass=0 fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
check() { local d=$1; shift; if "$@"; then ok "$d"; else bad "$d"; fi; }
has() { [[ $1 == *"$2"* ]]; }
lacks() { [[ $1 != *"$2"* ]]; }
# "rc=N elapsed=S" must carry an elapsed and be within LIM seconds. The
# presence test matters: an empty or truncated capture must fail, not pass by
# comparing nothing.
within() { # OUT LIM
	local e
	[[ $1 == *elapsed=* ]] || return 1
	e=${1##*elapsed=}
	[[ $e =~ ^[0-9]+$ ]] && (( e <= $2 ))
}

# Real files with chip-naming paths: load_config only accepts paths that exist.
mkdir -p "$tmp/fdl/sc9863a/itel" "$tmp/fdl/ums9230/infinix" "$tmp/plain"
printf L >"$tmp/fdl/sc9863a/itel/fdl1-dl.bin"
printf L >"$tmp/fdl/sc9863a/itel/fdl2-dl.bin"
printf L >"$tmp/fdl/ums9230/infinix/fdl1-dl.bin"
printf L >"$tmp/fdl/ums9230/infinix/fdl2-dl.bin"
printf L >"$tmp/plain/fdl1.bin"
printf L >"$tmp/plain/fdl2.bin"
SC1=$tmp/fdl/sc9863a/itel/fdl1-dl.bin
SC2=$tmp/fdl/sc9863a/itel/fdl2-dl.bin

# Source the menu (functions only) against one config, then run the snippet.
# The snippet's stdout/stderr are the caller's to capture.
menu_run() { # CONFFILE FN [ARGS...]
	local conf=$1; shift
	(
		export SPDHOST_MENU_LIB=1 SPDHOST_MENU_CONFIG=$conf
		export SPDHOST_INPUT_DIR=$tmp/input SPDHOST_DUMP_DIR=$tmp/dump
		export SPDHOST_MENU_RUNNER=$tmp/runner
		# MENU_SH moves the menu to another tree, which is how the exec-stub
		# lookup is tested against a package that ships only one stub: that
		# lookup starts at the menu's own directory.
		# shellcheck source=/dev/null
		source "${MENU_SH:-$root/scripts/menu.sh}" >/dev/null 2>&1
		load_config
		"$@"
	)
}

# Snippets (defined here, so the subshell inherits them).
show_chip_error() { printf 'CHIPERR=%s\n' "${CONFIG_CHIP_ERROR:-}"; }
show_addrs() {
	printf 'F1=%s F2=%s EX=%s SOC=%s\n' "${FDL1_ADDR:-}" "${FDL2_ADDR:-}" "${EXEC_ADDR:-}" "${SOC:-}"
}
hex_probe() { hex_mode_menu; show_addrs; }
manual_probe() {
	configure_loaders_manual
	printf 'RESULT SOC=%s EXEC_ADDR=%s\n' "$SOC" "$EXEC_ADDR"
}
backfill_probe() {
	apply_ums9230_infinix_defaults
	show_addrs
}

cat >"$tmp/runner" <<R
#!/usr/bin/env bash
echo "SESSION" >>"$tmp/ran"
exit 0
R
chmod +x "$tmp/runner"

# ------------------------------------------------- the reproduced stale mix
# SOC says ums9230, the loaders are sc9863a's, the addresses are sc9863a's.
cat >"$tmp/stale.conf" <<EOF
FDL1=$SC1
FDL1_ADDR=0x5000
FDL2=$SC2
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x4ee8
SOC=ums9230
EOF

out=$(menu_run "$tmp/stale.conf" show_chip_error 2>&1)
check "stale mix: config_chip_check records an error" has "$out" "CHIPERR=SOC=ums9230 but the loaders are sc9863a"

out=$(menu_run "$tmp/stale.conf" need_loaders 2>&1); rc=$?
check "stale mix: need_loaders refuses (rc 1)" test "$rc" = 1
check "stale mix: refusal explains itself" has "$out" "Refusing: SOC=ums9230 but the loaders are sc9863a"
check "stale mix: refusal points at option 3" has "$out" "Option 3 re-picks the loaders"
check "stale mix: refusal names both paths" has "$out" "$SC1"

# ...and the refusal must actually stop a session, not just print.
: >"$tmp/ran"
out=$(menu_run "$tmp/stale.conf" list_partitions_menu 2>&1); rc=$?
check "stale mix: list_partitions_menu returns non-zero" test "$rc" != 0
check "stale mix: no spdhost session was started" test ! -s "$tmp/ran"
check "stale mix: the user is told why" has "$out" "Refusing:"

# The loader path is the evidence, so either path naming the wrong chip refuses.
for side in FDL1 FDL2; do
	sed "s|^$side=.*|$side=$SC1|" "$tmp/stale.conf" >"$tmp/stale2.conf"
	out=$(menu_run "$tmp/stale2.conf" show_chip_error 2>&1)
	check "stale mix: $side alone disagreeing with SOC is refused" \
		has "$out" "CHIPERR=SOC=ums9230 but the loaders are sc9863a"
done

# No chip at all in the config and no chip in the paths: nothing is refused
# and nothing is derived, because there is nothing to derive from. Hand-made
# loaders the menu knows nothing about must keep working.
cat >"$tmp/nochip.conf" <<EOF
FDL1=$tmp/plain/fdl1.bin
FDL1_ADDR=0x5000
FDL2=$tmp/plain/fdl2.bin
FDL2_ADDR=0x1234
EXEC_ADDR=0x4ee8
SOC=
EOF
out=$(menu_run "$tmp/nochip.conf" show_chip_error 2>&1)
check "no chip anywhere: config_chip_check stays silent" has "$out" "CHIPERR="
out=$(menu_run "$tmp/nochip.conf" show_addrs 2>&1)
check "no chip anywhere: the typed values stand untouched" \
	has "$out" "F1=0x5000 F2=0x1234 EX=0x4ee8 SOC="

# Two loaders from two different chips: refused, with or without an SOC.
cat >"$tmp/pairmix.conf" <<EOF
FDL1=$SC1
FDL1_ADDR=0x5000
FDL2=$tmp/fdl/ums9230/infinix/fdl2-dl.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x4ee8
SOC=
EOF
out=$(menu_run "$tmp/pairmix.conf" show_chip_error 2>&1)
check "mixed pair: refused even with no SOC" \
	has "$out" "CHIPERR=FDL1 is sc9863a's and FDL2 is ums9230's"
out=$(menu_run "$tmp/pairmix.conf" need_loaders 2>&1)
check "mixed pair: need_loaders refuses" has "$out" "Refusing: FDL1 is sc9863a's and FDL2 is ums9230's"

# No SOC but a chip-named path: the path supplies the chip and the addresses
# are reconciled against it, so leaving SOC empty is not a way around the check.
cat >"$tmp/adopt.conf" <<EOF
FDL1=$SC1
FDL1_ADDR=0x65000800
FDL2=$SC2
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x65015f08
SOC=
EOF
out=$(menu_run "$tmp/adopt.conf" show_chip_error 2>&1)
check "no SOC + chip path: not an error, the path is adopted" has "$out" "CHIPERR="
out=$(menu_run "$tmp/adopt.conf" show_addrs 2>&1)
check "no SOC + chip path: ums9230's addresses become sc9863a's" \
	has "$out" "F1=0x5000 F2=0x9efffe00 EX=0x4ee8 SOC=sc9863a"
out=$(menu_run "$tmp/adopt.conf" config_chip_check 2>&1)
check "no SOC + chip path: the adoption is announced" \
	has "$out" "the loader path says these are sc9863a's, so that is the chip now"

# ------------------------------------------------------- stale addresses only
# Paths that name no chip: SOC decides, and each wrong field is replaced.
cat >"$tmp/wrongaddr.conf" <<EOF
FDL1=$tmp/plain/fdl1.bin
FDL1_ADDR=0x5000
FDL2=$tmp/plain/fdl2.bin
FDL2_ADDR=0x1234
EXEC_ADDR=0x4ee8
SOC=ums9230
EOF

out=$(menu_run "$tmp/wrongaddr.conf" show_chip_error 2>&1)
check "stale addrs: not an error, a repair" has "$out" "CHIPERR="
out=$(menu_run "$tmp/wrongaddr.conf" show_addrs 2>&1)
check "stale addrs: all three repaired to ums9230's" \
	has "$out" "F1=0x65000800 F2=0x9efffe00 EX=0x65015f08 SOC=ums9230"
out=$(menu_run "$tmp/wrongaddr.conf" config_chip_check 2>&1)
check "stale addrs: FDL1_ADDR note names the chip's value" has "$out" "is not ums9230's 0x65000800"
check "stale addrs: FDL2_ADDR note names the chip's value" has "$out" "is not ums9230's 0x9efffe00"
check "stale addrs: EXEC_ADDR note names the chip's value" has "$out" "is not ums9230's 0x65015f08"

# The alternate exec stub is this chip's too, so it must survive.
sed 's/^EXEC_ADDR=.*/EXEC_ADDR=0x65015f48/' "$tmp/wrongaddr.conf" >"$tmp/alt.conf"
out=$(menu_run "$tmp/alt.conf" show_addrs 2>&1)
check "stale addrs: the chip's alternate exec stub is kept" \
	has "$out" "EX=0x65015f48 SOC=ums9230"

# 0 / off is a deliberate "no exec stub", not a stale address.
for off in 0 off; do
	sed "s/^EXEC_ADDR=.*/EXEC_ADDR=$off/" "$tmp/wrongaddr.conf" >"$tmp/off.conf"
	out=$(menu_run "$tmp/off.conf" show_addrs 2>&1)
	check "stale addrs: EXEC_ADDR=$off stays a deliberate no-stub" \
		has "$out" "EX=$off SOC=ums9230"
done

# ------------------------------------------------- [Enter] at the chip prompt
# Previous state: ums9230 with its exec stub. Then the user types sc9863a
# loader paths and presses Enter for the chip.
cat >"$tmp/ums.conf" <<EOF
FDL1=$tmp/fdl/ums9230/infinix/fdl1-dl.bin
FDL1_ADDR=0x65000800
FDL2=$tmp/fdl/ums9230/infinix/fdl2-dl.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x65015f08
SOC=ums9230
EOF

# L6: the chip question is mandatory now. [Enter] used to mean "leave the chip
# unset and keep the stub shown" -- with no chip that was ums9230's 0x65015f08,
# sent before FDL1 on any phone. Now Enter re-asks, and running out of input
# cancels with NOTHING saved.
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9efffe00 "" |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [Enter]: re-asked, then cancelled at EOF with nothing saved" \
	bash -c '[[ $1 == *"Pick 1, 2, 3, 4 or 5."* && $1 == *"Cancelled (no input); nothing saved."* ]]' _ "$out"
saved=$(sed -n 's/^SOC=//p' "$tmp/ums.conf")
check "manual [Enter]: the saved config is untouched (SOC '$saved')" test "$saved" = ums9230
saved=$(sed -n 's/^FDL1_ADDR=//p' "$tmp/ums.conf")
check "manual [Enter]: the saved FDL1 address is untouched (got '$saved')" test "$saved" = 0x65000800

# B2-6.1: [5] with loaders under fdl/<chip>/ is refused (path names a chip).
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9efffe00 5 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [5]+fdl/chip path: refused, nothing saved" \
	bash -c '[[ $1 == *"Refusing:"* && $1 == *"Nothing saved"* ]]' _ "$out"
saved=$(sed -n 's/^EXEC_ADDR=//p' "$tmp/ums.conf")
check "manual [5]+fdl/chip path: saved EXEC_ADDR untouched (got '$saved')" test "$saved" = 0x65015f08
# [5] with plain paths (not under fdl/<chip>/) still saves "no stub".
mkdir -p "$tmp/plain"
cp "$SC1" "$tmp/plain/fdl1.bin"; cp "$SC2" "$tmp/plain/fdl2.bin"
out=$(printf '%s\n' "$tmp/plain/fdl1.bin" 0x5000 "$tmp/plain/fdl2.bin" 0x9efffe00 5 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [5] plain paths: no chip, no exec stub" has "$out" "RESULT SOC= EXEC_ADDR=0"
saved=$(sed -n 's/^EXEC_ADDR=//p' "$tmp/ums.conf")
check "manual [5] plain paths: EXEC_ADDR=0 is saved (got '$saved')" test "$saved" = 0
menu_run "$tmp/ums.conf" need_loaders >/dev/null 2>&1
check "manual [5] plain paths: reload is usable, not refused" test $? = 0

# Choosing a chip explicitly still pins that chip's addresses.
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9efffe00 2 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [2]: sc9863a's own addresses are written" \
	has "$out" "RESULT SOC=sc9863a EXEC_ADDR=0x4ee8"
check "manual [2]: no cross-chip warning for a matching pair" \
	lacks "$out" "is ums9230's stub"

# Path-vs-pick disagreement is spoken, and the picked chip wins the addresses.
# M4: picking ums512 for an FDL1 typed at sc9863a's 0x5000 is refused (ums512's
# stub goes with FDL1 at 0x5500); it used to save with a warning.
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9efffe00 3 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [3]: an FDL1 address that is not the picked chip's is refused" \
	has "$out" "Refusing: FDL1 address 0x5000 does not go with that chip (its FDL1 loads at 0x5500)"
check "manual [3]: nothing saved for the refused mix" lacks "$out" "RESULT SOC=ums512"
out=$(printf '%s\n' "$SC1" 0x5500 "$SC2" 0x9efffe00 3 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [3]: a path/chip disagreement is refused (B2-6.1)" \
	bash -c '[[ $1 == *"Refusing: the loaders are sc9863a"*"but you picked ums512"* && $1 == *"Nothing saved"* ]]' _ "$out"
check "manual [3]: nothing saved for the path/chip mix" lacks "$out" "Saved "

# C3 (audit6): a refusal must also leave THIS run's globals alone. The old
# code assigned FDL1/FDL2/SOC/EXEC_ADDR before refusing, so "Nothing saved"
# was true of the file while the next session in the same menu run sent the
# refused chip-mixed pair. Check the globals and the next session's argv.
cat >"$tmp/c3.conf" <<EOF
FDL1=$tmp/fdl/ums9230/infinix/fdl1-dl.bin
FDL1_ADDR=0x65000800
FDL2=$tmp/fdl/ums9230/infinix/fdl2-dl.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x65015f08
SOC=ums9230
EOF
cat >"$tmp/argvrunner" <<R
#!/usr/bin/env bash
printf '%s\n' "\$*" >"$tmp/c3.argv"
exit 0
R
chmod +x "$tmp/argvrunner"
c3_probe() {
	configure_loaders_manual
	printf 'RC=%s\n' "$?"
	printf 'G FDL1=%s FDL1_ADDR=%s FDL2=%s FDL2_ADDR=%s SOC=%s EXEC_ADDR=%s S1=%s ED=%s\n' \
		"$FDL1" "$FDL1_ADDR" "$FDL2" "$FDL2_ADDR" "$SOC" "$EXEC_ADDR" "$SOC_FDL1_ADDR" "$EXEC_ADDR_DEFAULT"
	local -a RUNNER=("$tmp/argvrunner")
	need_loaders && run_session fdl "$FDL1" "$FDL1_ADDR" fdl "$FDL2" "$FDL2_ADDR" check-baud
}
c3_want="G FDL1=$tmp/fdl/ums9230/infinix/fdl1-dl.bin FDL1_ADDR=0x65000800 FDL2=$tmp/fdl/ums9230/infinix/fdl2-dl.bin FDL2_ADDR=0x9efffe00 SOC=ums9230 EXEC_ADDR=0x65015f08 S1=0x65000800 ED=0x65015f08"
# (a) ums9230 FDL1 + sc9863a FDL2, chip 1: "not a pair".
rm -f "$tmp/c3.argv"
out=$(printf '%s\n' "$tmp/fdl/ums9230/infinix/fdl1-dl.bin" 0x65000800 "$SC2" 0x9efffe00 1 |
	menu_run "$tmp/c3.conf" c3_probe 2>&1)
check "C3 manual: a chip-mixed pair is refused" has "$out" "not a pair"
check "C3 manual: ...and every global is back to the previous pair" has "$out" "$c3_want"
check "C3 manual: ...and the next session sends the previous FDL2, not the refused one" \
	bash -c '[[ -s $1 ]] && grep -q -- "fdl $2 0x9efffe00" "$1" && ! grep -q sc9863a "$1"' _ "$tmp/c3.argv" "$tmp/fdl/ums9230/infinix/fdl2-dl.bin"
# (b) sc9863a pair at its own addresses, chip 1 (ums9230): the M4 refusal,
# which runs after soc_profile has switched SOC_FDL1_ADDR and the stubs.
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9efffe00 1 |
	menu_run "$tmp/c3.conf" c3_probe 2>&1)
check "C3 manual: the FDL1-address refusal restores the globals too" \
	bash -c '[[ $1 == *"Refusing: FDL1 address"* && $1 == *"$2"* ]]' _ "$out" "$c3_want"
# (c) the path/chip disagreement after the assignment block.
out=$(printf '%s\n' "$SC1" 0x5500 "$SC2" 0x9efffe00 3 |
	menu_run "$tmp/c3.conf" c3_probe 2>&1)
check "C3 manual: the path/chip refusal restores the globals too" \
	bash -c '[[ $1 == *"but you picked ums512"* && $1 == *"$2"* ]]' _ "$out" "$c3_want"
check "C3 manual: the config file is unchanged after all three refusals" \
	bash -c 'grep -qx "FDL2=$2" "$1" && grep -qx SOC=ums9230 "$1"' _ "$tmp/c3.conf" "$tmp/fdl/ums9230/infinix/fdl2-dl.bin"

# G9: FDL2's address is checked too, not only FDL1's.
out=$(printf '%s\n' "$SC1" 0x5000 "$SC2" 0x9f000000 2 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [2] (G9): an FDL2 address that is not the chip's is refused" \
	has "$out" "Refusing: FDL2 address 0x9f000000 does not go with that chip (its FDL2 loads at 0x9efffe00)"
check "manual [2] (G9): nothing saved for it" lacks "$out" "Saved "
out=$(printf '%s\n' "$tmp/plain/fdl1.bin" 0x65000800 "$tmp/plain/fdl2.bin" 0x9f000000 5 |
	menu_run "$tmp/ums.conf" manual_probe 2>&1)
check "manual [5] (G9): an unusual FDL2 address is saved with a warning" \
	bash -c '[[ $1 == *"FDL2 address 0x9f000000 is not 0x9efffe00"* && $1 == *"RESULT SOC= EXEC_ADDR=0"* ]]' _ "$out"

# ----------------------------------------- ums9230 back-fill sets a whole chip
# With no loaders set, the shipped pair is applied: chip, both addresses and
# the exec stub follow together, so a foreign chip cannot be left half-set.
cat >"$tmp/empty.conf" <<EOF
FDL1=
FDL1_ADDR=
FDL2=
FDL2_ADDR=
EXEC_ADDR=0
SOC=sc9863a
EOF

out=$(SPDHOST_ALLOW_DEFAULT_FDL=1 menu_run "$tmp/empty.conf" backfill_probe 2>&1)
check "back-fill: applies the ums9230 pair and its chip together" \
	has "$out" "F1=0x65000800 F2=0x9efffe00 EX=0x65015f08 SOC=ums9230"

# A loader already set for another chip is refused, not kept beside the pair.
cat >"$tmp/foreign.conf" <<EOF
FDL1=$SC1
FDL1_ADDR=
FDL2=$SC2
FDL2_ADDR=
EXEC_ADDR=0x4ee8
SOC=sc9863a
EOF

out=$(SPDHOST_ALLOW_DEFAULT_FDL=1 menu_run "$tmp/foreign.conf" backfill_probe 2>&1)
check "back-fill: foreign loaders are refused" has "$out" "are sc9863a loaders, not ums9230 ones"
check "back-fill: nothing was overwritten" \
	has "$out" "F1= F2= EX=0x4ee8 SOC=sc9863a"

# ---------------------------------------------------------------- bounded()
# Same test under both worlds: with `timeout` on PATH, and with it removed.
# The remove-PATH world is the one that used to hang.
mkdir -p "$tmp/nb"
for d in /usr/bin /bin; do
	[[ -d $d ]] || continue
	for f in "$d"/*; do
		b=${f##*/}
		[[ $b == timeout ]] && continue
		[[ -e $tmp/nb/$b ]] && continue
		ln -s "$f" "$tmp/nb/$b" 2>/dev/null || true
	done
done
cat >"$tmp/nb/termux-usb" <<'EOF'
#!/usr/bin/env bash
# A termux-usb that never answers, the way it does when Termux:API is missing
# or was killed by battery optimisation. exec, so the watchdog's SIGTERM to the
# pid actually reaches the sleep.
exec sleep 300
EOF
cat >"$tmp/nb/spdhost" <<'EOF'
#!/usr/bin/env bash
[[ $1 == --self-test ]] && echo "self-test ok"
exit 0
EOF
chmod +x "$tmp/nb/termux-usb" "$tmp/nb/spdhost"

# Result of one bounded() call as "rc=N elapsed=S".
bounded_probe() { # PATHVALUE T SECONDS CMD...
	local pv=$1 t=$2; shift 2
	(
		PATH=$pv
		export PATH SPDHOST_MENU_LIB=1 SPDHOST_MENU_CONFIG=$tmp/none.conf
		# shellcheck source=/dev/null
		source "$root/scripts/menu.sh" >/dev/null 2>&1
		local s=$SECONDS rc
		bounded "$t" "$@" >/dev/null 2>&1
		rc=$?
		printf 'rc=%d elapsed=%d\n' "$rc" "$((SECONDS - s))"
	)
}

for world in with without; do
	# "with" keeps the real tools plus the hanging stub; "without" is the stub
	# directory alone, so `command -v timeout` genuinely fails there.
	if [[ $world == with ]]; then pv=$tmp/nb:/usr/bin:/bin; else pv=$tmp/nb; fi
	if [[ $world == without ]] && PATH=$pv command -v timeout >/dev/null 2>&1; then
		bad "bounded/$world: \`timeout\` is still on PATH — the test proves nothing"
		continue
	fi
	# The command that used to hang: a probe that never answers.
	out=$(bounded_probe "$pv" 2 termux-usb -l)
	check "bounded/$world: a never-answering probe is killed ($out)" \
		bash -c '[[ $1 == rc=* && $1 != rc=0* ]]' _ "$out"
	check "bounded/$world: ...within the limit ($out)" within "$out" 6
	# A *failing* bounded call must not fall through to an unbounded one: with
	# `cmd || cmd` this was rc=0 after the full 30s instead of rc=1 after 2s.
	out=$(bounded_probe "$pv" 2 false)
	check "bounded/$world: a failing command keeps its rc=1 ($out)" has "$out" "rc=1"
	check "bounded/$world: ...and is not retried unbounded ($out)" within "$out" 6
	out=$(bounded_probe "$pv" 2 true)
	check "bounded/$world: a succeeding command keeps rc=0 ($out)" has "$out" "rc=0"
done

# The probe that used this pattern end to end: smoke_test, with no `timeout`.
out=$(
	PATH=$tmp/nb
	export PATH SPDHOST_MENU_LIB=1 SPDHOST_MENU_CONFIG=$tmp/none.conf
	export SPDHOST_BIN=$tmp/nb/spdhost TMPDIR=$tmp
	# shellcheck source=/dev/null
	source "$root/scripts/menu.sh" >/dev/null 2>&1
	s=$SECONDS
	smoke_test </dev/null 2>&1
	echo "elapsed=$((SECONDS - s))"
)
check "smoke_test without timeout: terminates (elapsed ${out##*elapsed=}s)" \
	has "$out" "elapsed="
check "smoke_test without timeout: bounded at 3 tries of 5s" within "$out" 30
check "smoke_test without timeout: says why it stopped" \
	has "$out" "did not answer within 5s (stopped after 3 tries)"
check "smoke_test without timeout: still reaches its summary" \
	has "$out" "Smoke test:"

# ------------------------------------------- hex mode (extra menu [9])
# The release menu's "ganti hex mode": flip exec_addr between the chip's two
# exec stubs. Both ship in this tree, so the flip works; the branch that matters
# is the one where the second stub is NOT there, because a saved alt address
# with no file behind it would fail every later session. The stub lookup starts
# at the menu's own directory, so that branch needs a package that ships one.
UMK1=$root/fdl/ums9230/infinix/fdl1-dl.bin
UMK2=$root/fdl/ums9230/infinix/fdl2-dl.bin
mkconf() { # FILE EXEC_ADDR FDL1 FDL2
	cat >"$1" <<EOF
FDL1=$3
FDL1_ADDR=0x65000800
FDL2=$4
FDL2_ADDR=0x9efffe00
EXEC_ADDR=$2
SOC=ums9230
EOF
}

mkconf "$tmp/hex-both.conf" 0x65015f08 "$UMK1" "$UMK2"
out=$(cd "$tmp" && menu_run "$tmp/hex-both.conf" hex_probe)
check "hex mode: both stubs on disk, the flip selects the second and saves it" \
	bash -c '[[ $1 == *"EX=0x65015f48"* ]] && grep -q "^EXEC_ADDR=0x65015f48$" "$2"' _ "$out" "$tmp/hex-both.conf"
out=$(cd "$tmp" && menu_run "$tmp/hex-both.conf" hex_probe)
check "hex mode: flipping again goes back to the primary and saves that" \
	bash -c '[[ $1 == *"EX=0x65015f08"* ]] && grep -q "^EXEC_ADDR=0x65015f08$" "$2"' _ "$out" "$tmp/hex-both.conf"

# A package that ships only the primary stub, loaders included, so nothing in
# the search path can turn up the second one.
mkdir -p "$tmp/pkg/scripts" "$tmp/pkg/fdl/ums9230"
cp "$root/scripts/menu.sh" "$tmp/pkg/scripts/"
cp -r "$root/scripts/lib" "$tmp/pkg/scripts/lib"
cp "$UMK1" "$UMK2" "$tmp/pkg/fdl/ums9230/"
: >"$tmp/pkg/fdl/ums9230/custom_exec_no_verify_65015f08.bin"
P1=$tmp/pkg/fdl/ums9230/fdl1-dl.bin
P2=$tmp/pkg/fdl/ums9230/fdl2-dl.bin

mkconf "$tmp/hex-noalt.conf" 0x65015f08 "$P1" "$P2"
# 2>/dev/null: exec_stub_present's "missing <file>" on stderr is the expected
# refusal here, not a test failure.
out=$(cd "$tmp/pkg" && MENU_SH=$tmp/pkg/scripts/menu.sh menu_run "$tmp/hex-noalt.conf" hex_probe 2>/dev/null)
check "hex mode: no second stub in the package, the flip is refused" \
	bash -c '[[ $1 == *"Second stub is not on disk"* && $1 == *"EX=0x65015f08"* ]]' _ "$out"

mkconf "$tmp/hex-savedalt.conf" 0x65015f48 "$P1" "$P2"
out=$(cd "$tmp/pkg" && MENU_SH=$tmp/pkg/scripts/menu.sh menu_run "$tmp/hex-savedalt.conf" hex_probe 2>/dev/null)
check "hex mode: a saved alt address with no stub behind it is repaired to the primary" \
	bash -c '[[ $1 == *"Saved exec_addr 0x65015f08"* && $1 == *"EX=0x65015f08"* ]] &&
		grep -q "^EXEC_ADDR=0x65015f08$" "$2"' _ "$out" "$tmp/hex-savedalt.conf"

# G3: no chip picked ("[4] another chip: no exec stub") with an FDL1 at
# 0x65000800, which newer Unisoc chips share with ums9230. Hex mode used to save
# ums9230's second stub (0x65015f48) here and print "Chip ums9230".
cat >"$tmp/hex-nochip.conf" <<EOF
FDL1=$tmp/plain/fdl1.bin
FDL1_ADDR=0x65000800
FDL2=$tmp/plain/fdl2.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0
SOC=
EOF
cp "$tmp/hex-nochip.conf" "$tmp/hex-nochip.orig"
out=$(cd "$tmp" && menu_run "$tmp/hex-nochip.conf" hex_probe 2>&1)
check "G3: hex mode with no chip refuses the toggle and saves nothing" \
	bash -c '[[ $1 == *"no stub to toggle"* && $1 == *"EX=0 "* && $1 != *"Chip ums9230"* ]] && cmp -s "$2" "$3"' \
	_ "$out" "$tmp/hex-nochip.conf" "$tmp/hex-nochip.orig"
# A config that already carries a stub address but no chip (what the old hex
# mode left behind): no stub is sent; the session is refused before the wait.
sed 's/^EXEC_ADDR=0$/EXEC_ADDR=0x65015f48/' "$tmp/hex-nochip.orig" > "$tmp/stub-nochip.conf"
out=$(cd "$tmp" && menu_run "$tmp/stub-nochip.conf" exec_stub_present 0x65015f48 2>&1); rc=$?
check "G3: a saved stub with no chip is refused, not sent (rc $rc)" \
	bash -c '[[ $2 != 0 && $1 == *"no chip is picked"* ]]' _ "$out" "$rc"
out=$(cd "$tmp" && SPDHOST_EXEC_ADDR=0x65015f48 menu_run "$tmp/stub-nochip.conf" exec_stub_path 0x65015f48 2>&1); rc=$?
check "G3: SPDHOST_EXEC_ADDR is still the explicit override with no chip (rc $rc)" \
	bash -c '[[ $2 == 0 && $1 == *custom_exec_no_verify_65015f48.bin ]]' _ "$out" "$rc"

# ------------------------------------------- v2.0: ums312 stub + BYO EXEC_STUB + missing stub
cat >"$tmp/u312.conf" <<EOF
FDL1=$root/fdl/ums312/universal/fdl1-dl.bin
FDL1_ADDR=0x5500
FDL2=$root/fdl/ums312/universal/fdl2-dl.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x3ee8
SOC=ums312
EOF
out=$(cd "$tmp" && menu_run "$tmp/u312.conf" exec_stub_path 0x3ee8 2>&1); rc=$?
check "v2.0 ums312: 0x3ee8 resolves ums312's own stub, not ums512's (rc $rc)" \
	bash -c '[[ $2 == 0 && $1 == */fdl/ums312/custom_exec_no_verify_3ee8.bin ]]' _ "$out" "$rc"
cat >"$tmp/u512.conf" <<EOF
FDL1=$root/fdl/ums512/infinix/fdl1-dl.bin
FDL1_ADDR=0x5500
FDL2=$root/fdl/ums512/infinix/fdl2-dl.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x3ee8
SOC=ums512
EOF
out=$(cd "$tmp" && menu_run "$tmp/u512.conf" exec_stub_path 0x3ee8 2>&1); rc=$?
check "v2.0 ums512: 0x3ee8 still resolves ums512's own stub (rc $rc)" \
	bash -c '[[ $2 == 0 && $1 == */fdl/ums512/custom_exec_no_verify_3ee8.bin ]]' _ "$out" "$rc"

# Arbitrary SOC + BYO EXEC_STUB saved & preserved
printf 'STUB' >"$tmp/plain/my_stub.bin"
cat >"$tmp/byo.conf" <<EOF
FDL1=$tmp/plain/fdl1.bin
FDL1_ADDR=0x5000
FDL2=$tmp/plain/fdl2.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x4100
EXEC_STUB=$tmp/plain/my_stub.bin
SOC=t616_custom
EOF
out=$(cd "$tmp" && menu_run "$tmp/byo.conf" show_addrs 2>&1)
check "v2.0 BYO: arbitrary SOC=t616_custom preserved on load" \
	has "$out" "F1=0x5000 F2=0x9efffe00 EX=0x4100 SOC=t616_custom"
out=$(cd "$tmp" && menu_run "$tmp/byo.conf" exec_stub_path 0x4100 2>&1); rc=$?
check "v2.0 BYO: EXEC_STUB resolves directly (rc $rc)" \
	bash -c '[[ $2 == 0 && $1 == "'"$tmp"'/plain/my_stub.bin" ]]' _ "$out" "$rc"

# Missing EXEC_STUB refuses need_loaders_c (never returns 2 to bypass)
cat >"$tmp/byo-miss.conf" <<EOF
FDL1=$tmp/plain/fdl1.bin
FDL1_ADDR=0x5000
FDL2=$tmp/plain/fdl2.bin
FDL2_ADDR=0x9efffe00
EXEC_ADDR=0x4100
EXEC_STUB=$tmp/plain/deleted_stub.bin
SOC=t616_custom
EOF
out=$(cd "$tmp" && menu_run "$tmp/byo-miss.conf" need_loaders 2>&1); rc=$?
check "v2.0 BYO: missing EXEC_STUB refuses need_loaders (rc $rc)" \
	bash -c '[[ $2 == 1 && $1 == *"Refusing: missing custom exec stub:"* ]]' _ "$out" "$rc"

echo
echo "menu-config: $pass passed, $fail failed"
(( fail == 0 ))
