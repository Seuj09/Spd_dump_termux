# Native Root CLI (`spdhost v2.2.0` — Zero Chroot)

Direct `/dev/bus/usb` Unisoc / Spreadtrum flashing and dumping on rooted Android phones — powered by the static `spdhost v2.2.0` binary over `su`.

- **Zero Ubuntu chroot** — no Linux rootfs, no loop mounts, no `busybox`.
- **Zero Termux:API** — no `termux-usb` permission popup on every plug-in; catches BootROM in `<50 ms` via `--wait`.
- **Magisk, KernelSU & APatch ready** — works on Android 7–15 with automatic SELinux execution check, `umask 0022`, `SIGINT` forwarding (`Ctrl+C`), and post-exit `chown` back to your Termux UID so files under `/sdcard/spdhost/` remain accessible to normal apps.

> Prefer a graphical app? The unified **Android App (`v2.0.0`)** supports both **No-Root** and **Root Direct USB** in a single APK — see the [top README](../README.md).
> Need the unrooted Termux CLI? See [no-root/README.md](../no-root/README.md).

## Warning

Flashing the wrong FDL loader or partition image can brick the target phone. Always dump first, verify `meta/SHA256SUMS`, and double-check the chip and model before confirming any write.

## Requirements

- Rooted Android host phone (**Magisk**, **KernelSU**, or **APatch**)
- **Termux** (F-Droid build recommended)
- USB OTG adapter/cable

## Quick Install (Termux)

Auto-detects `arm64` / `arm32`, downloads the latest static `spdhost` release zip, verifies `SHA256SUMS`, and unpacks into `~/spdhost-root-<arch>`:

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/root/install-root.sh | bash
```

Optional installer flags:

- `--arch arm64|arm32` — override `uname -m`
- `--tag v2.2.0` — install a specific release tag
- `--zip FILE --sha256 HEX` — offline install from a local zip
- `--dry-run` — show resolved arch/paths without modifying disk

## Usage

### 1. Probe root & SELinux access

```sh
cd ~/spdhost-root-arm64   # or ~/spdhost-root-arm32
./root/spdhost-root --probe
```

Expected output confirms your `su` provider (`Magisk`, `KernelSU`, or `APatch`), `root_uid=0`, and `selinux_exec=ok`.

### 2. Launch the Interactive Root Menu

```sh
cd ~/spdhost-root-arm64
bash root/menu-root.sh
```

`root/menu-root.sh` starts the shared `spdhost v2.2.0` menu in **`root direct USB`** mode (`SPDHOST_MENU_RUNNER=root/spdhost-root`):

- **Backup & Inspect:** `[1]` Dump partitions (timestamped `/sdcard/spdhost/dumps/<YYYYMMDD-HHMMSS>/`), `[4]` List partitions, `[9]` Backup Manager (browse dumps, verify `SHA256SUMS`, stage/flash single image, delete old dumps).
- **Flash & Restore:** `[6]` Flash images from `/sdcard/spdhost/flash/`, `[7]` Restore a backup folder (timestamped picker + optional `SHA256SUMS` check + strict slot validation), `[8]` Repartition from XML.
- **Diagnostics & Session Options (`[11]` or `[10]`):** `USB Bus Scan` (`usb-scan`), `Probe NAND ID` (`nand_id`), `Diag Auto-Kick -> BROM` (`--kick`), `Reconnect Stage Probe` (`--stage`), and persistent `--kick`/`--stage`/`rawdata` settings.

### 3. Direct CLI via `root/spdhost-root`

Every USB session automatically passes `--wait "${SPDHOST_ROOT_WAIT:-60}"` so you can start the command first and plug the powered-off target phone in holding its BROM keys:

```sh
# Scan connected USB devices (highlights 1782:4d00 BROM and 1782:4d03 Diag)
./root/spdhost-root usb-scan

# Ping BootROM (waits up to 60s by default; override with SPDHOST_ROOT_WAIT=120)
./root/spdhost-root ping

# Diag auto-kick (1782:4d03 -> 1782:4d00)
./root/spdhost-root --kick ping

# Dump active-slot images cleanly with automatic chown back to your UID
./root/spdhost-root fdl fdl1.bin 0x65000800 fdl fdl2.bin 0x9efffe00 \
    ops dump /sdcard/spdhost/dumps/manual --preset all_lite reset
```

## Storage Layout (`/sdcard/spdhost/`)

When Termux shared storage is available (`termux-setup-storage`), dumps and flash inputs are strictly separated so `/sdcard/Download` is never cluttered:

```text
/sdcard/spdhost/
├── dumps/
│   └── 20261218-093000/     # timestamped backup + meta/SHA256SUMS
├── flash/                   # place *.img / *.bin files to flash here
├── unpac/                   # extracted .pac firmware output
└── unlock/                  # bootloader unlock staging/backups
```

`root/spdhost-root` runs every root session with `umask 0022` and `chown -R`s all session dump/meta paths back to the calling Termux UID/GID on exit (including after `Ctrl+C`).
