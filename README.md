# Spd_dump_termux (`spdhost`)

[![Build](https://github.com/Seuj09/Spd_dump_termux/actions/workflows/build.yml/badge.svg)](https://github.com/Seuj09/Spd_dump_termux/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/Seuj09/Spd_dump_termux)](https://github.com/Seuj09/Spd_dump_termux/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)](LICENSE)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/Seuj09/Spd_dump_termux/badge)](https://scorecard.dev/viewer/?uri=github.com/Seuj09/Spd_dump_termux)

Unisoc / Spreadtrum download-mode (BROM) utilities for Android and Linux — dump, verify, flash, repartition, switch A/B slots, extract `.pac` firmware, and run guided bootloader unlock over USB OTG, available as a unified Android App (`No-Root | Shizuku | Root USB`) and separate No-Root & Native Root CLIs.

| | Android App (`v2.2.2`, Unified) | No-Root CLI (`spdhost v2.2.2`) | Native Root CLI (`spdhost v2.2.2`) | No-Root (`spd_dump`) |
| --- | --- | --- | --- | --- |
| What you run | Standalone signed APK (`spdhost-app-2.2.2-release.apk`) | `spdhost` CLI + `no-root/scripts/menu.sh` | `root/spdhost-root` + `root/menu-root.sh` | Vendored TomKing `spd_dump` |
| Needs | Android 7.0+ (API 24+) + OTG (Shizuku / Root optional) | Termux + Termux:API (F-Droid) + OTG | Rooted Android (Magisk/KernelSU/APatch) + Termux (zero chroot, zero Termux:API) | Termux + Termux:API + OTG |
| USB access | No-Root `UsbManager` FD (default), Shizuku zero-popup auto-grant, or Root `su` `/dev/bus/usb` | `termux-usb` FD | Direct `su` `/dev/bus/usb` (`--wait` `<50 ms` catch) | `termux-usb` FD (`--usb-fd` / env) |
| Guide | [Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest) · [`android/`](android/) | [no-root/README.md](no-root/README.md) · [TUTORIAL.md](no-root/TUTORIAL.md) | [root/README.md](root/README.md) | [no-root/spd_dump/TERMUX.md](no-root/spd_dump/TERMUX.md) |

> **Warning:** Flashing the wrong loader or partition can brick a phone. Always dump first and read the safety notes before connecting a device.

## Android App (`v2.2.2` — No-Root | Shizuku | Root USB)

Install `spdhost-app-2.2.2-release.apk` from [GitHub Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest) (`v2.2.2`).

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.seuj09.spdhost%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FSeuj09%2FSpd_dump_termux%22%2C%22author%22%3A%22Seuj09%22%2C%22name%22%3A%22spdhost%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22filterReleaseNotesByRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22verifyLatestTag%5C%22%3Afalse%2C%5C%22dontSortReleasesList%5C%22%3Afalse%2C%5C%22useLatestAssetDateAsReleaseDate%5C%22%3Afalse%2C%5C%22trackOnly%5C%22%3Afalse%2C%5C%22versionExtractionRegEx%5C%22%3A%5C%22%5C%22%2C%5C%22matchGroupToUse%5C%22%3A%5C%22%5C%22%2C%5C%22versionDetection%5C%22%3Atrue%2C%5C%22releaseDateAsVersion%5C%22%3Afalse%2C%5C%22useVersionCodeAsOSVersion%5C%22%3Afalse%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22spdhost-app-.%2A-release%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22invertAPKFilter%5C%22%3Afalse%2C%5C%22autoApkFilterByArch%5C%22%3Afalse%2C%5C%22appName%5C%22%3A%5C%22spdhost%5C%22%2C%5C%22exemptFromBackgroundUpdates%5C%22%3Afalse%2C%5C%22skipUpdateNotifications%5C%22%3Afalse%2C%5C%22about%5C%22%3A%5C%22Unisoc%20%2F%20Spreadtrum%20BROM%20dump%2C%20flash%2C%20and%20recovery%20utility%20%28No-Root%2C%20Shizuku%20%26%20Root%29.%5C%22%7D%22%7D">
  <img src="packaging/obtainium/badge_obtainium.png" alt="Get it on Obtainium" height="48">
</a>

- **Unified Transport Engine (`No-Root | Shizuku | Root USB`):** Starts in **No-Root** mode by default (`UsbManager` + private unix FD socket, zero unsolicited `su` popups), adds **Shizuku** zero-popup USB auto-grant (`IUsbManager.grantDevicePermission` via `ShizukuBinderWrapper`, falling back cleanly to the normal Android prompt), and keeps opt-in **Root USB** (`Magisk` / `KernelSU` / `APatch` via direct `/dev/bus/usb` + `--wait <N>s` instant BROM catch + automatic `chown` back to app UID).
- **Reproducible Native Core (`spdhost v2.2.2`):** Embeds `libspdhost.so` (`arm64-v8a` & `armeabi-v7a`, built deterministically with Android NDK `r26c` + `libusb v1.0.27`) with SPRD4 one-loader support, NAND/UBI reads, `usb-scan`, `nand_id`, `--kick`/`--kickto`, `--stage`, and opt-in `rawdata`.
- **Safety & UX:** Verified 4-SoC loader packs (`ums9230`, `ums512`, `ums312`, `sc9863a`) + Custom Loaders (BYO), `--confirm-plan` gating, guarded `misc` backup restore, live Active Slot pill + speed/ETA, Expert Diagnostics sheet, Guided Bootloader Unlock, offline `.pac` extractor (`unpac`) with direct SAF export, and **Settings -> Appearance Studio**.

## No-Root CLI — `spdhost v2.2.2` (Termux & Linux PC)

Quick install on unrooted Termux (auto-detects `arm64` / `arm32`, downloads the latest static release zip, verifies `SHA256SUMS`, and unpacks into `~/spdhost-<arch>`):

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/no-root/scripts/install-termux.sh | bash
```

Includes interactive `scripts/menu.sh` with clean `/sdcard/spdhost/{dumps,flash,unpac,unlock}` storage isolation, Backup Manager, grouped `NO_COLOR`-safe UI, live TTY progress bars, 4 shipped SoCs + BYO custom loaders (`EXEC_STUB=`), `usb-scan`, `nand_id`, `--stage`/`--wait`/`--kick`/`--kickto`, opt-in `rawdata`, `unpac`, and `--confirm-plan`. Details: [no-root/README.md](no-root/README.md), [no-root/TUTORIAL.md](no-root/TUTORIAL.md), and [no-root/FAQ.md](no-root/FAQ.md).

## Native Root CLI — `spdhost v2.2.2` (Zero Chroot, Separate Tree)

Lean zero-chroot Root Direct USB CLI in [`root/`](root/) — no Ubuntu chroot, no Termux:API, and no busybox required (works with Magisk, KernelSU, and APatch):

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/root/install-root.sh | bash
```

Launch with `cd ~/spdhost-root-<arch> && bash root/menu-root.sh`, or invoke `root/spdhost-root` directly (`--probe`, `usb-scan`, `--wait`). Full guide: [root/README.md](root/README.md).

## No-Root — TomKing `spd_dump`

Full TomKing client, vendored under [`no-root/spd_dump/`](no-root/spd_dump/) (pin `f2fc779` + Termux FD patches), also bundled in the static release zips. Guide: [TERMUX.md](no-root/spd_dump/TERMUX.md).

---

## Official Releases & Verification

Official builds are published only on [GitHub Releases](https://github.com/Seuj09/Spd_dump_termux/releases). Every official release APK is signed with Seuj09's permanent 4096-bit RSA certificate:

- **Package ID:** `io.github.seuj09.spdhost`
- **Signing Certificate SHA-256:**
  ```text
  60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE
  ```

Open **Settings -> Build Info** inside the app (or run `apksigner verify --print-certs spdhost-app-*.apk`) to confirm an APK is an authentic Seuj09 release. See [`SECURITY.md`](SECURITY.md) for verification steps and reporting fake/tampered builds.

### Distribution & Packaging

- **Obtainium:** Tap the badge above or import [`packaging/obtainium/spdhost.json`](packaging/obtainium/spdhost.json) for automatic signed GitHub Release updates.
- **F-Droid:** Offline source-build recipe (with `libusb@v1.0.27` srclib and NDK `r26c`): [`packaging/fdroid/io.github.seuj09.spdhost.yml`](packaging/fdroid/io.github.seuj09.spdhost.yml). Fastlane metadata lives in [`fastlane/metadata/android/en-US/`](fastlane/metadata/android/en-US/) (`dependenciesInfo` omitted).
- **Termux User Repository (TUR):** Package recipe in [`packaging/termux-tur/spdhost/build.sh`](packaging/termux-tur/spdhost/build.sh) (uses `make -C no-root install`).
- **Submission Guide:** See [`packaging/README.md`](packaging/README.md).

<!-- Official Channels & Support (uncomment when ready)
- Telegram Channel: https://t.me/your_channel_here
- Support / Donate: https://ko-fi.com/your_kofi_username
-->

## Contributing & License

- **Contributing:** Pull requests, bug reports, and new SoC/FDL loader submissions are welcome — see [`CONTRIBUTING.md`](CONTRIBUTING.md).
- **License:** Licensed under **GNU GPL v3.0 or later** ([`LICENSE`](LICENSE)) with Section 7 attribution and origin-preservation notices ([`NOTICE`](NOTICE)).
- **Forks & Branding:** Redistributed forks must share their modified source under GPL-3.0, preserve attribution to `Seuj09`, and use a distinct app name, icon, and package ID — see [`TRADEMARK.md`](TRADEMARK.md).
- **Credits:** Created and maintained by **Seuj09**; built on upstream `spreadtrum_flash` (`TomKing062` / `ilyakurdyukov`), `libusb` (`LGPL-2.1+`), `musl` (`MIT`), and AndroidX / Jetpack Compose (`Apache-2.0`).
