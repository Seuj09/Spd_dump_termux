#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
#
# Native zero-chroot Root CLI menu entrypoint for spdhost.
# Runs the shared interactive menu over root/spdhost-root (su + direct /dev/bus/usb).
set -euo pipefail

_here=$(cd "$(dirname "$0")" && pwd)
_runner="$_here/spdhost-root"

if [[ ! -x $_runner ]]; then
	echo "menu-root.sh: missing executable $_runner" >&2
	exit 1
fi

_menu=""
for _cand in \
	"$_here/../scripts/menu.sh" \
	"$_here/../no-root/scripts/menu.sh" \
	"$_here/menu.sh"
do
	if [[ -f $_cand ]]; then
		_menu=$_cand
		break
	fi
done

if [[ -z $_menu ]]; then
	echo "menu-root.sh: could not locate scripts/menu.sh next to $_here" >&2
	exit 1
fi

export SPDHOST_CLI_MODE="root direct USB"
export SPDHOST_MENU_RUNNER="$_runner"
exec bash "$_menu" "$@"
