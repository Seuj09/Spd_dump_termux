# shellcheck shell=bash
# Part of spdhost menu.sh — sourced by scripts/menu.sh, not executed directly.
# Single source of truth for SoC addresses, exec stubs, brands, and shipped FDL
# pairs: reads fdl/index when present, falling back to the built-in 4-SoC table
# for synthetic test fixtures that create minimal fdl/<soc>/ trees without an index.

pkg_fdl_root() {
	local d
	d=$(cd "$MENU_SCRIPT_DIR/../fdl" 2>/dev/null && pwd) || return 1
	[[ -d $d ]] || return 1
	printf '%s\n' "$d"
}

_FDL_IDX_LOADED=""
declare -A _FDL_SOC_FDL1=()
declare -A _FDL_SOC_FDL2=()
declare -A _FDL_SOC_STUB=()
declare -A _FDL_SOC_STUB_ALT=()
declare -A _FDL_STUB_SOC=()
declare -A _FDL_STUB_SOCS=()
declare -A _FDL_PAIR_FDL1=()
declare -A _FDL_PAIR_FDL2=()
declare -A _FDL_SOC_BRANDS=()
declare -A _FDL_ALT_MODELS=()
_FDL_SOC_LIST=()

_fdl_index_seed_builtin() {
	_FDL_SOC_LIST=(ums9230 sc9863a ums512 ums312)
	_FDL_SOC_FDL1=(
		[ums9230]=0x65000800
		[sc9863a]=0x5000
		[ums512]=0x5500
		[ums312]=0x5500
	)
	_FDL_SOC_FDL2=(
		[ums9230]=0x9efffe00
		[sc9863a]=0x9efffe00
		[ums512]=0x9efffe00
		[ums312]=0x9efffe00
	)
	_FDL_SOC_STUB=(
		[ums9230]=0x65015f08
		[sc9863a]=0x4ee8
		[ums512]=0x3ee8
		[ums312]=0x3ee8
	)
	_FDL_SOC_STUB_ALT=(
		[ums9230]=0x65015f48
		[sc9863a]=0x4f48
		[ums512]=0x3f48
		[ums312]=0x3f48
	)
	_FDL_STUB_SOC=(
		[65015f08]=ums9230 [65015f48]=ums9230
		[4ee8]=sc9863a     [4f48]=sc9863a
		[3ee8]=ums512      [3f48]=ums512
	)
	_FDL_STUB_SOCS=(
		[65015f08]="ums9230"       [65015f48]="ums9230"
		[4ee8]="sc9863a"           [4f48]="sc9863a"
		[3ee8]="ums512 ums312"     [3f48]="ums512 ums312"
	)
	_FDL_SOC_BRANDS=(
		[ums9230]="infinix itel realme tecno universal"
		[sc9863a]="itel realme"
		[ums512]="infinix realme"
		[ums312]="universal"
	)
}

fdl_index_load() {
	local root=${1:-} idx=""
	[[ -n $root ]] || root=$(pkg_fdl_root 2>/dev/null || true)
	[[ -n $root && -f $root/index ]] && idx=$root/index
	local key=${idx:-__builtin__}
	if [[ $_FDL_IDX_LOADED == "$key" ]]; then
		return 0
	fi
	_FDL_SOC_FDL1=()
	_FDL_SOC_FDL2=()
	_FDL_SOC_STUB=()
	_FDL_SOC_STUB_ALT=()
	_FDL_STUB_SOC=()
	_FDL_STUB_SOCS=()
	_FDL_PAIR_FDL1=()
	_FDL_PAIR_FDL2=()
	_FDL_SOC_BRANDS=()
	_FDL_ALT_MODELS=()
	_FDL_SOC_LIST=()

	if [[ -z $idx ]]; then
		_fdl_index_seed_builtin
		_FDL_IDX_LOADED=$key
		return 0
	fi

	local line tag a b c d e have_magic=0 have_end=0
	local -A seen_brand=() seen_alt=() has_univ=()
	while IFS= read -r line || [[ -n $line ]]; do
		line=${line%$'\r'}
		# Trim leading blanks
		line=${line#"${line%%[![:space:]]*}"}
		[[ -z $line || $line == \#* ]] && continue
		read -r tag a b c d e <<< "$line"
		if (( ! have_magic )); then
			[[ $tag == spdhost-fdl-index && $a == 1 ]] || break
			have_magic=1
			continue
		fi
		case $tag in
			end)
				have_end=1
				break
				;;
			soc)
				local f1=${b#fdl1=} f2=${c#fdl2=} s1=${d#stub=} s2=${e#stub_alt=}
				_FDL_SOC_LIST+=("$a")
				_FDL_SOC_FDL1[$a]=$f1
				_FDL_SOC_FDL2[$a]=$f2
				_FDL_SOC_STUB[$a]=$s1
				_FDL_SOC_STUB_ALT[$a]=$s2
				local h1=${s1,,} h2=${s2,,}
				h1=${h1#0x}
				h2=${h2#0x}
				[[ -n ${_FDL_STUB_SOC[$h1]:-} ]] || _FDL_STUB_SOC[$h1]=$a
				[[ -n ${_FDL_STUB_SOC[$h2]:-} ]] || _FDL_STUB_SOC[$h2]=$a
				_FDL_STUB_SOCS[$h1]="${_FDL_STUB_SOCS[$h1]:+${_FDL_STUB_SOCS[$h1]} }$a"
				_FDL_STUB_SOCS[$h2]="${_FDL_STUB_SOCS[$h2]:+${_FDL_STUB_SOCS[$h2]} }$a"
				;;
			pair)
				# pair SOC MODEL FDL1 FDL2
				_FDL_PAIR_FDL1["$a/$b"]=$c
				_FDL_PAIR_FDL2["$a/$b"]=$d
				local br=${b%%/*}
				if [[ $br == universal ]]; then
					has_univ[$a]=1
				elif [[ -z ${seen_brand["$a/$br"]:-} ]]; then
					seen_brand["$a/$br"]=1
					_FDL_SOC_BRANDS[$a]="${_FDL_SOC_BRANDS[$a]:+${_FDL_SOC_BRANDS[$a]} }$br"
				fi
				if [[ $b == */* ]]; then
					local mdl=${b#*/}
					if [[ -z ${seen_alt["$a/$br/$mdl"]:-} ]]; then
						seen_alt["$a/$br/$mdl"]=1
						_FDL_ALT_MODELS["$a/$br"]="${_FDL_ALT_MODELS["$a/$br"]:+${_FDL_ALT_MODELS["$a/$br"]} }$mdl"
					fi
				fi
				;;
		esac
	done < "$idx"

	if (( ! have_magic || ! have_end || ${#_FDL_SOC_LIST[@]} == 0 )); then
		_fdl_index_seed_builtin
		_FDL_IDX_LOADED=$key
		return 0
	fi
	# Pin `universal` LAST in each SoC's brand list (menu index stability).
	local s
	for s in "${_FDL_SOC_LIST[@]}"; do
		if [[ -n ${has_univ[$s]:-} ]]; then
			_FDL_SOC_BRANDS[$s]="${_FDL_SOC_BRANDS[$s]:+${_FDL_SOC_BRANDS[$s]} }universal"
		fi
	done
	_FDL_IDX_LOADED=$key
}

# Release menu addresses. Primary exec stub, then the hex-mode alternate.
# These are the normal download loaders, not the unlock files.
soc_profile() {
	local soc=$1
	fdl_index_load
	[[ -n ${_FDL_SOC_FDL1[$soc]:-} ]] || return 1
	# shellcheck disable=SC2034
	SOC_FDL1_ADDR=${_FDL_SOC_FDL1[$soc]}
	# shellcheck disable=SC2034
	SOC_FDL2_ADDR=${_FDL_SOC_FDL2[$soc]}
	# shellcheck disable=SC2034
	EXEC_ADDR_DEFAULT=${_FDL_SOC_STUB[$soc]}
	# shellcheck disable=SC2034
	EXEC_ADDR_ALT=${_FDL_SOC_STUB_ALT[$soc]}
}

soc_list() {
	local s
	local -A emitted=()
	fdl_index_load
	# Pin shipped SoCs in menu-stable order, then append any additional SoCs from fdl/index.
	for s in ums9230 sc9863a ums512 ums312; do
		if [[ -n ${_FDL_SOC_FDL1[$s]:-} ]]; then
			printf '%s\n' "$s"
			emitted[$s]=1
		fi
	done
	for s in "${_FDL_SOC_LIST[@]}"; do
		[[ -n ${emitted[$s]:-} ]] || printf '%s\n' "$s"
	done
}

soc_known() {
	fdl_index_load
	[[ -n ${_FDL_SOC_FDL1[$1]:-} ]]
}

# FDL1 load address of a chip (the soc_profile table), without touching the
# soc_profile globals.
soc_fdl1_for() {
	local soc=$1
	fdl_index_load
	[[ -n ${_FDL_SOC_FDL1[$soc]:-} ]] || return 1
	printf '%s\n' "${_FDL_SOC_FDL1[$soc]}"
}

# SoC named by a loader path, or nothing. This tree stores loaders as
# fdl/<soc>/[<brand>/[alternatif/<model>/]]... (see shipped_fdl_pair), so the
# first segment under fdl/ is the chip the bytes belong to.
path_soc() {
	local p=$1 seg
	[[ -n $p ]] || return 0
	case $p in
		*/fdl/*) seg=${p#*/fdl/} ;;
		fdl/*)   seg=${p#fdl/} ;;
		*) return 0 ;;
	esac
	seg=${seg%%/*}
	fdl_index_load
	[[ -n ${_FDL_SOC_FDL1[$seg]:-} ]] && printf '%s\n' "$seg"
	return 0
}

# True when SOC ships an exec stub at hex address EA (primary or alt).
soc_has_stub() {
	local soc=$1 ea=$2 s1 s2
	[[ -n $soc && -n $ea ]] || return 1
	fdl_index_load
	s1=${_FDL_SOC_STUB[$soc]:-}
	s2=${_FDL_SOC_STUB_ALT[$soc]:-}
	[[ -n $s1 ]] || return 1
	[[ ${ea,,} == "${s1,,}" || ${ea,,} == "${s2,,}" ]]
}

# SoC whose exec stub is at this address, or nothing.
# Prefer an explicit SOC argument when it owns the stub address so chips that
# share a stub address (ums512 / ums312) stay distinct.
exec_soc_name() {
	local a=$1 pref=${2:-}
	[[ -n $a ]] || return 0
	if [[ -n $pref ]] && soc_has_stub "$pref" "$a"; then
		printf '%s\n' "$pref"
		return 0
	fi
	a=${a,,}
	a=${a#0x}
	fdl_index_load
	[[ -n ${_FDL_STUB_SOC[$a]:-} ]] && printf '%s\n' "${_FDL_STUB_SOC[$a]}"
	return 0
}

soc_brands() {
	local soc=$1
	fdl_index_load
	[[ -n ${_FDL_SOC_BRANDS[$soc]:-} ]] || return 1
	local b
	for b in ${_FDL_SOC_BRANDS[$soc]}; do
		printf '%s\n' "$b"
	done
}

# Shipped fdl1-dl.bin + fdl2-dl.bin for one release-menu model.
# Prints two lines: fdl1 path, fdl2 path. Checks fdl/index first, then falls
# back to direct filesystem layout for synthetic test trees without an index.
shipped_fdl_pair() {
	local root=$1 soc=$2 brand=$3 model=${4:-} key rel1 rel2 dir
	fdl_index_load "$root"
	key=${model:+$soc/$brand/$model}
	[[ -n $key ]] || key="$soc/$brand"
	rel1=${_FDL_PAIR_FDL1[$key]:-}
	rel2=${_FDL_PAIR_FDL2[$key]:-}
	if [[ -n $rel1 && -n $rel2 && -f $root/$rel1 && -f $root/$rel2 ]]; then
		printf '%s\n%s\n' "$root/$rel1" "$root/$rel2"
		return 0
	fi
	if [[ -n $model ]]; then
		for dir in "$root/$soc/$brand/alternatif/$model" "$root/$soc/$brand/alternativ/$model"; do
			if [[ -f $dir/fdl1-dl.bin && -f $dir/fdl2-dl.bin ]]; then
				printf '%s\n%s\n' "$dir/fdl1-dl.bin" "$dir/fdl2-dl.bin"
				return 0
			fi
		done
		return 1
	fi
	dir=$root/$soc/$brand
	[[ -f $dir/fdl1-dl.bin && -f $dir/fdl2-dl.bin ]] || return 1
	printf '%s\n%s\n' "$dir/fdl1-dl.bin" "$dir/fdl2-dl.bin"
}

# Names of alternatif/ model folders that contain both loaders.
shipped_alt_models() {
	local root=$1 soc=$2 brand=$3 d base m
	local -a found=()
	fdl_index_load "$root"
	if [[ -n ${_FDL_ALT_MODELS["$soc/$brand"]:-} ]]; then
		for m in ${_FDL_ALT_MODELS["$soc/$brand"]}; do
			local r1=${_FDL_PAIR_FDL1["$soc/$brand/$m"]:-}
			local r2=${_FDL_PAIR_FDL2["$soc/$brand/$m"]:-}
			if [[ -n $r1 && -n $r2 && -f $root/$r1 && -f $root/$r2 ]]; then
				found+=("$m")
			fi
		done
		(( ${#found[@]} )) || return 1
		printf '%s\n' "${found[@]}"
		return 0
	fi
	local had_nullglob=0
	shopt -q nullglob && had_nullglob=1
	shopt -s nullglob
	for d in "$root/$soc/$brand/alternatif"/*/ "$root/$soc/$brand/alternativ"/*/; do
		[[ -f ${d}fdl1-dl.bin && -f ${d}fdl2-dl.bin ]] || continue
		base=$(basename "$d")
		found+=("$base")
	done
	(( had_nullglob )) || shopt -u nullglob
	(( ${#found[@]} )) || return 1
	printf '%s\n' "${found[@]}"
}
