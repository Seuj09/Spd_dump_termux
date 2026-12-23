# Device Compatibility Matrix (`devices/`)

Community-maintained JSON entries documenting tested Unisoc / Spreadtrum devices, SoC addresses, and loader packs for **spdhost**.

> **Important:** Never commit proprietary `.bin`, `.img`, `.pac`, or `.zip` firmware/loader blobs here. Reference shipped loader pack IDs (from `no-root/fdl/index`) or public hex load addresses only.

## How to Contribute a Device Entry (3 Minutes)

1. Copy the template:
   ```sh
   cp devices/_template.json devices/<soc>-<brand>-<model>.json
   ```
2. Fill in your device details (keep `id` identical to the filename without `.json`).
3. Validate locally:
   ```sh
   python3 devices/validate.py --summary
   ```
4. Open a pull request — CI automatically validates all `devices/*.json` files.

## Allowed Values

- `transports_tested`: `no-root-apk`, `root-apk`, `no-root-cli`, `root-cli`, `linux-cli`
- `ops_tested`: `ping`, `parts`, `dump`, `flash`, `set-active`, `misc-reboot`, `repartition`, `unlock`, `kick`, `nand-id`
- `storage`: `eMMC`, `UFS`, `NAND`, `unknown`
