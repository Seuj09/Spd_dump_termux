# Contributing to spdhost (`Spd_dump_termux`)

Pull requests, bug reports, device/SoC reports, and FDL loader additions are welcome.

## Licensing (Inbound = Outbound)

By submitting a pull request or patch to this repository, you agree to license your contribution under **GPL-3.0-or-later** (the project's license in [`LICENSE`](LICENSE)). Contributors retain copyright to their contributions and are credited in git history and release notes.

## Quick Local Checks

### C Core & CLI (`no-root/`)
```sh
cd no-root
make CFLAGS="-O2 -Wall -Wextra -Wshadow -Wformat=2 -Wundef -Werror -std=c11 -D_FILE_OFFSET_BITS=64"
./spdhost --self-test
./spdhost caps
bash tests/caps.sh
bash tests/v2-core-regressions.sh
shellcheck -S warning scripts/menu.sh scripts/lib/*.sh
```

### Android App (`android/`)
```sh
cd android
./gradlew --no-daemon testDebugUnitTest lintDebug
```

## Adding a Device Compatibility Report (`devices/`)
1. Copy `devices/_template.json` to `devices/<soc>-<brand>-<model>.json` (never include `.bin`/`.img` blobs).
2. Run `python3 devices/validate.py --summary` and open a PR — see [`devices/README.md`](devices/README.md).

## Adding a New SoC / FDL Loader Entry
1. Place verified loaders under `no-root/fdl/<soc>/<model>/` and regenerate `no-root/fdl/index`.
2. Never bundle `.bin` loaders inside `android/app/src/main/` — the APK must stay loader-free (enforced by CI and `ManifestAndSourceRulesTest`).
3. Include the tested device model, SoC ID, `fdl1`/`fdl2`/`exec_addr` hex addresses, and test output in your PR description.

## Hard Safety Rules (Enforced by CI)
- Android Kotlin code must never invoke `--yes`, `--dangerous`, `claimInterface(`, `bulkTransfer(`, `MediaStore`, `Namespace.ABSTRACT`, or `"--usb-fd"`.
- `SPDHOST_` env vars are restricted to `CoreEnv.kt`; `LocalServerSocket` is restricted to `FdSocketServer.kt`.
- Every flash/erase/repartition path in the APK must go through `--confirm-plan` (`PlanDialog`).
