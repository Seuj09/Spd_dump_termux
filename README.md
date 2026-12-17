# Spd_dump_termux (`spdhost`)

Rootless Spreadtrum / Unisoc download-mode (BROM) utilities for Android and Linux — dump, verify, flash, repartition, switch A/B slots, extract `.pac` firmware, and run guided bootloader unlock over USB OTG.

| | Android App (`v1.4.0`) | No root CLI (`spdhost v2.1.0`) | No root (`spd_dump`) | Root |
| --- | --- | --- | --- | --- |
| What you run | Standalone signed APK (`spdhost-app-1.4.0-release.apk`) | `spdhost` CLI + interactive `scripts/menu.sh` | Vendored TomKing `spd_dump` | Ubuntu chroot + arm64 `spd_dump` |
| Needs | Android 7.0+ (API 24+) + OTG adapter (no Termux) | Termux + Termux:API (F-Droid) + OTG | Same Termux + Termux:API | Magisk (or similar) + busybox |
| USB access | `UsbManager` FD via private unix socket | `termux-usb` FD | `termux-usb` FD (`--usb-fd` / env) | root opens `/dev/bus/usb` |
| Guide | [Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest) · [`android/`](android/) | [no-root/README.md](no-root/README.md) · [TUTORIAL.md](no-root/TUTORIAL.md) | [no-root/spd_dump/TERMUX.md](no-root/spd_dump/TERMUX.md) | [root/README.md](root/README.md) |

> **Warning:** Flashing the wrong loader or partition can brick a phone. Always dump first and read the safety notes before connecting a device.

## Android App (`v1.4.0`, no root, no Termux)

Install `spdhost-app-1.4.0-release.apk` from [GitHub Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest) (`v2.1.0`).

- Embeds the native `spdhost` static engine (`libspdhost.so`, `arm64-v8a` & `armeabi-v7a`) behind `UsbManager` + private unix socket FD handoff.
- Verified 4-SoC loader packs (`ums9230`, `ums512`, `ums312`, `sc9863a`) via in-app **Online FDL Update**, offline `fdl-pack-<sha7>.zip` import, or **Custom Loaders (BYO)**.
- Full backup & safety-gated flashing (`--confirm-plan`), Guided Bootloader Unlock, offline `.pac` extractor (`unpac`), SAF export with `SHA256SUMS`, live log viewer/saver, and **Settings -> Appearance Studio** (6 theme canvases, custom `#HEX`/Material You accents, glass intensity, corner shapes, motion & haptics).

## No root CLI — `spdhost v2.1.0` (Termux & Linux PC)

Quick install on Termux (auto-detects `arm64` / `arm32`, downloads the latest static release zip, verifies `SHA256SUMS`, and unpacks into `~/spdhost-<arch>`):

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/no-root/scripts/install-termux.sh | bash
```

Includes interactive `scripts/menu.sh` with 4 shipped SoCs + BYO custom loaders (`EXEC_STUB=`), `--stage`/`--wait`/`--kick`/`--kickto`, NAND no-table reads, opt-in `rawdata`, `unpac`, and `--confirm-plan`. Details: [no-root/README.md](no-root/README.md), [no-root/TUTORIAL.md](no-root/TUTORIAL.md), and [no-root/FAQ.md](no-root/FAQ.md).

## No root — TomKing `spd_dump`

Full TomKing client, vendored under [`no-root/spd_dump/`](no-root/spd_dump/) (pin `f2fc779` + Termux FD patches), also bundled in the static release zips. Guide: [TERMUX.md](no-root/spd_dump/TERMUX.md).

## Root

Chroot Ubuntu on the phone, then run the arm64 `spd_dump` menu. Start at the [chroot tutorial](root/Chroot_tutorial.md), then the [root guide](root/README.md).

---

## Official Releases & Verification

Official builds are published only on [GitHub Releases](https://github.com/Seuj09/Spd_dump_termux/releases). Every official release APK is signed with Seuj09's permanent 4096-bit RSA certificate:

- **Package ID:** `io.github.seuj09.spdhost`
- **Signing Certificate SHA-256:**
  ```text
  60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE
  ```

Open **Settings -> Build Info** inside the app (or run `apksigner verify --print-certs spdhost-app-*.apk`) to confirm an APK is an authentic Seuj09 release. See [`SECURITY.md`](SECURITY.md) for verification steps and reporting fake/tampered builds.

<!-- Official Channels & Support (uncomment when ready)
- Telegram Channel: https://t.me/your_channel_here
- Support / Donate: https://ko-fi.com/your_kofi_username
-->

## Contributing & License

- **Contributing:** Pull requests, bug reports, and new SoC/FDL loader submissions are welcome — see [`CONTRIBUTING.md`](CONTRIBUTING.md).
- **License:** Licensed under **GNU GPL v3.0 or later** ([`LICENSE`](LICENSE)) with Section 7 attribution and origin-preservation notices ([`NOTICE`](NOTICE)).
- **Forks & Branding:** Redistributed forks must share their modified source under GPL-3.0, preserve attribution to `Seuj09`, and use a distinct app name, icon, and package ID — see [`TRADEMARK.md`](TRADEMARK.md).
- **Credits:** Created and maintained by **Seuj09**; built on upstream `spreadtrum_flash` (`TomKing062` / `ilyakurdyukov`), `libusb` (`LGPL-2.1+`), `musl` (`MIT`), and AndroidX / Jetpack Compose (`Apache-2.0`).
