# shellcheck shell=bash
# shellcheck disable=SC2034
TERMUX_PKG_HOMEPAGE=https://github.com/Seuj09/Spd_dump_termux
TERMUX_PKG_DESCRIPTION="Unisoc / Spreadtrum BROM dump, flash, and recovery CLI"
TERMUX_PKG_LICENSE="GPL-3.0"
TERMUX_PKG_MAINTAINER="@Seuj09"
TERMUX_PKG_VERSION="2.2.0"
TERMUX_PKG_SRCURL="https://github.com/Seuj09/Spd_dump_termux/archive/refs/tags/v${TERMUX_PKG_VERSION}.tar.gz"
TERMUX_PKG_SHA256=738e1cbe172d71c0972fd7687bd64e563071139940add7197f2f1c2cde5303e5
TERMUX_PKG_DEPENDS="libusb"
TERMUX_PKG_RECOMMENDS="termux-api"
TERMUX_PKG_BUILD_IN_SRC=true
TERMUX_PKG_AUTO_UPDATE=true

termux_step_make() {
	make -C no-root \
		CC="$CC" \
		CFLAGS="$CFLAGS -std=c11 -D_FILE_OFFSET_BITS=64" \
		CPPFLAGS="$CPPFLAGS" \
		LDLIBS="$LDFLAGS -lusb-1.0" \
		SPDHOST_VERSION="$TERMUX_PKG_VERSION" \
		spdhost
}

termux_step_make_install() {
	make -C no-root install DESTDIR="" PREFIX="$TERMUX_PREFIX"
}
