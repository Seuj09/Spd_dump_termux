---
name: Device / SoC compatibility report
about: Report tested compatibility for a Unisoc / Spreadtrum device, SoC, or loader pair
title: "[device] "
labels: ["device-report"]
---

### Target Device
- **SoC / Chipset:** (e.g. `ums9230`, `ums512`, `ums312`, `sc9863a`, ...)
- **Device Model / Codename:**
- **Android / Firmware Version:**
- **Storage Type:** eMMC / UFS / NAND

### Loader & Transport
- **Loader Pack / FDL1 + FDL2 Addresses:** (e.g. `ums9230/infinix`, or BYO addresses — do **not** attach copyrighted vendor `.bin` blobs)
- **Transport Mode:** No-Root USB / Root Direct USB / Termux CLI / Root CLI
- **Host Device & Android Version:**

### Tested Operations
- [ ] BootROM Ping (`ping`)
- [ ] Partition table read (`parts`)
- [ ] Dump (`all_lite` / individual partition)
- [ ] Flash (`write-part` / `write-files`)
- [ ] Slot switch (`set-active`) / Misc reboot
- [ ] Diag kick (`--kick` / `--kickto`)

### Quirks / Notes
Include any flags needed (`--step`, `--timeout`, `rawdata`, `exec_addr`, etc.) and sanitized logs if applicable.

> Want to contribute directly? You can also open a PR adding `devices/<soc>-<brand>-<model>.json` (copy `devices/_template.json` and run `python3 devices/validate.py`).
