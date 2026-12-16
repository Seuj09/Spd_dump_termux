# Spd_dump_termux

Tools to run Spreadtrum/Unisoc download-mode operations (dump, flash, verify,
repartition, slot switch, PAC extract) from an Android phone or Linux PC.

| | Android App (`v1.0.0`) | No root CLI (`spdhost v2.0.0`) | No root (`spd_dump`) | Root |
| --- | --- | --- | --- | --- |
| What you run | Standalone Material 3 APK (`spdhost-app-1.0.0-*.apk`) | `spdhost` CLI + interactive `scripts/menu.sh` | Vendored TomKing `spd_dump` | Ubuntu chroot + arm64 `spd_dump` |
| Needs | Android 7.0+ (API 24+) + OTG adapter (no Termux) | Termux + Termux:API (F-Droid) + OTG | Same Termux + Termux:API | Magisk (or similar) + busybox |
| USB access | `UsbManager` FD via private unix socket | `termux-usb` FD | `termux-usb` FD (`--usb-fd` / env) | root opens `/dev/bus/usb` |
| Guide | [Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest) · [`android/`](android/) | [no-root/README.md](no-root/README.md) · [TUTORIAL.md](no-root/TUTORIAL.md) | [no-root/spd_dump/TERMUX.md](no-root/spd_dump/TERMUX.md) | [root/README.md](root/README.md) |

Flashing the wrong loader or partition can brick a phone. Always dump first and
read the safety section in the guide you follow before connecting a device.

## Android App (`v1.0.0`, no root, no Termux)

Install `spdhost-app-1.0.0-release.apk` (or `-debug.apk`) and import
`fdl-pack-<sha7>.zip` from the
[latest release](https://github.com/Seuj09/Spd_dump_termux/releases/latest)
(`v2.0.0`, which bundles **CLI v2.0.0** and **Android App v1.0.0**).

- Embeds the native `spdhost` v2.0.0 engine (`libspdhost.so`, `arm64-v8a` and
  `armeabi-v7a`) behind `UsbManager` + private unix socket FD handoff.
- Ships verified 4-SoC loader packs (`ums9230`, `ums512`, `ums312`, `sc9863a`)
  plus **Custom Loaders (BYO)** for unlisted chips.
- Material 3 light/dark UI with onboarding guide, live logs (copy/share),
  Session Options, dump + SHA-256 verification, offline `.pac` extractor
  (`unpac`), `chip-uid`, and `PlanDialog` (`--confirm-plan`) write review.

## No root CLI — `spdhost v2.0.0` (Termux & Linux PC)

Quick install on Termux (auto-detects `arm64` / `arm32`, downloads the latest
static release zip, verifies `SHA256SUMS`, and unpacks into `~/spdhost-<arch>`):

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/no-root/scripts/install-termux.sh | bash
```

Includes interactive `scripts/menu.sh` with 4 shipped SoCs (`ums9230`,
`ums512`, `ums312`, `sc9863a`) + custom BYO loaders (`EXEC_STUB=`),
`--stage`/`--wait`/`--kick`/`--kickto`, NAND no-table reads, opt-in `rawdata`,
`unpac`, and `--confirm-plan`. Details: [no-root/README.md](no-root/README.md),
[no-root/TUTORIAL.md](no-root/TUTORIAL.md), and [no-root/FAQ.md](no-root/FAQ.md).

## No root — TomKing `spd_dump`

Full TomKing client, vendored under [`no-root/spd_dump/`](no-root/spd_dump/)
(pin `f2fc779` + Termux FD patches), also bundled in the static release zips.
Guide: [TERMUX.md](no-root/spd_dump/TERMUX.md).

## Root

Chroot Ubuntu on the phone, then run the arm64 `spd_dump` menu.
Start at the [chroot tutorial](root/Chroot_tutorial.md), then the
[root guide](root/README.md).
