# spdhost CLI Reference

Back to [no-root/README.md](../README.md).

## Run

One line is one session. Every command on that line shares the USB
connection and they run left to right; when the line exits the connection is
gone. A later `read-part` does not remember an earlier `fdl`. Put the
loaders and the partition command on the same line, and run from the
directory that holds the loader files (or pass full paths).

The phone running Termux is the USB host, so use an OTG adapter that forces
host mode — a plain USB-C cable often leaves this phone as the device and
nothing appears. Power the target off, type the command, press Enter, then
hold the target's download-mode keys and plug it in. Allow the USB
permission dialog on this phone: the first one usually spends the few
seconds the BootROM stays up, so unplug, run the same command again, and
plug in as soon as you have pressed Enter. After the first allow later runs
usually skip the dialog. Cold-unplug the target ≥5 s between sessions.

```sh
spdhost-usb fdl fdl1.bin FDL1_ADDR fdl fdl2.bin FDL2_ADDR parts
```

That line is three steps: send FDL1 to BootROM and execute it, send FDL2 to
FDL1 and execute it, then print the partition list. On a PC drop
`spdhost-usb` and call `./spdhost` directly.

"Download-mode keys" depend on the model. Volume down is the most common,
but some phones use volume up, both volume keys, or a boot key. The FDL1
address and the exec stub are per chip. Menu option 3 sets them together when
you pick a chip and brand, and spdhost refuses a stub whose chip doesn't
match the FDL1 address (`6501xxxx` goes with `0x65000800`, `3ee8`/`3f48`
with `0x5500`, `4ee8`/`4f48` with `0x5000`). Without a chosen chip the menu
sends no exec stub at all. The stub is only looked up in `fdl/<chip>/`.

```sh
# ums9230 (Infinix)
spdhost-usb exec_addr 0x65015f08 fdl/ums9230/custom_exec_no_verify_65015f08.bin fdl fdl/ums9230/infinix/fdl1-dl.bin 0x65000800 fdl fdl/ums9230/infinix/fdl2-dl.bin 0x9efffe00 parts
# ums512 (Infinix)
spdhost-usb exec_addr 0x3ee8 fdl/ums512/custom_exec_no_verify_3ee8.bin fdl fdl/ums512/infinix/fdl1-dl.bin 0x5500 fdl fdl/ums512/infinix/fdl2-dl.bin 0x9efffe00 parts
# ums312 (universal)
spdhost-usb exec_addr 0x3ee8 fdl/ums312/custom_exec_no_verify_3ee8.bin fdl fdl/ums312/universal/fdl1-dl.bin 0x5500 fdl fdl/ums312/universal/fdl2-dl.bin 0x9efffe00 parts
# sc9863a (realme)
spdhost-usb exec_addr 0x4ee8 fdl/sc9863a/custom_exec_no_verify_4ee8.bin fdl fdl/sc9863a/realme/fdl1-dl.bin 0x5000 fdl fdl/sc9863a/realme/fdl2-dl.bin 0x9efffe00 parts
```

The partition table's size unit is spd_dump's guess. On eMMC it's KiB
(divisor 10). When any row is under 1 MiB, or on UFS, the divisor drops and
spdhost warns, then checks one row of 2 MiB or more with spd_dump's
`check_partition` probe. Read-only menu sessions (table fetch, misc read,
chip UID, partition size) end with the configured ending, or power-off when
that ending would write misc, so the phone isn't left sitting in FDL2.

### Commands

Handshake and loaders:

- `ping [--fdl]` — BootROM hello, or an FDL hello with `--fdl`.
- `fdl FILE ADDR` — send one loader and execute it. The first `fdl` talks to
  BootROM (CRC-16 framing), the second to FDL1 (additive checksum).
- `exec_addr ADDR [FILE]` — BootROM stage only, before the first `fdl`: send
  FDL1, then FILE at ADDR as a no-verify stub that starts FDL1 (spd_dump's
  `exec_addr`). `ADDR 0` disables it.
- `exec_addr2 ADDR [FILE]` — the same stub, but for a BootROM that accepts only
  one download: FDL1's download is left open (no END), zero filler fills the gap
  up to ADDR, and the stub rides in that same stream. spd_dump's `exec_addr2`,
  CLI only; the menu always uses `exec_addr`.
- `loadfdl FILE` — `fdl FILE`, with the address read out of FILE's own name,
  which must carry `_0x<hex>` (spd_dump's `loadfdl`). A vendor pair named
  `fdl1-dl_0x65000800.bin` / `fdl2-dl_0x9efffe00.bin` can then be sent without
  being told the addresses. A name with no `0x` in it is refused.
- `loadexec FILE` — the BootROM-stage `exec_addr`, with the address read out of
  FILE's name (`custom_exec_no_verify_<hex>.bin`). A file that is not there
  prints `does not exist` and leaves the address at 0, as spd_dump does; after
  the first `fdl` the verb is ignored, also as spd_dump ignores it.
- `loadexec2 FILE` — `loadexec`, in `exec_addr2`'s one-download form.
- `keep_charge 0|1` — keep the phone powered between stages instead of letting
  it drop (spd_dump's `keep_charge`). It takes effect on the next `fdl`, which
  is where the loader is told. With no argument it prints the setting.
- `rawdata 0|1|2` — opt-in raw-data write protocol (default `0`/off on libusb so
  standard HDLC-disabled writes never regress on OTG hubs). When explicitly set
  to `1` or `2` and negotiated against `Da_Info` (`bSupportRawData`/`dwFlushSize`),
  sends `BSL_CMD_ENABLE_RAW_DATA` (`0x28`) and `BSL_CMD_MIDST_RAW_START`/`2`
  (`0x31`/`0x33`).
- `nand_id ID` — set the NAND ID for NAND/UBI devices; `ubi<N>m` size notation
  is supported on NAND reads. On no-table FDL2 (NAND), `dump NAME`, `read-part
  NAME 0 full`, `check-part`, and `part-size` fall back to `check_partition`
  probing when `nparts == 0`.
- `path DIR` — where a command that builds its own output file puts it
  (`wof`/`wov`, `firstmode`). A command given an explicit output path uses that
  path as written.

Partition table and reads:

- `parts [FILE]` — print `index name units`. `index` is the number
  `read-part` / `write-part` / `erase-part` accept: **0 is `splloader`** (256
  KiB, it has no table row) and the first table row is `1`, as in spd_dump.
  The unit is whatever that
  loader reports (often sectors). On eMMC (ums9230) the units are KiB;
  spd_dump converts with `bytes = units << (20 - divisor)`, where `divisor`
  starts at 10 and drops while any non-zero entry is smaller than
  `1 << divisor`. That is only a guess on UFS (MiB rows) or when one row is
  under 1 MiB, so spdhost checks one row's size with the device and, when the
  answer is the table's own number at another unit, corrects every row to it.
  FILE starts with the unit spdhost used, as a comment line:
  `# spdhost-parts shift S verified V` (`bytes = units << S`; `verified 0`
  means the device did not confirm the guess, and `dump` then sizes each
  partition by asking the device). The menu reads that line rather than
  guessing, and writes `partition_bytes.txt` in the dump folder's `meta/`
  (`/sdcard/Download/meta` by default, `backup/meta` when storage permission
  is missing).
  On a phone whose `user_partition` holds a standard GPT, the rows come from
  that table instead. They print in MiB when every row is a whole MiB, else
  in KiB (or finer), so a row under 1 MiB never prints as 0.
- `partition-list [FILE]` — the same table as the XML `repartition` reads,
  byte for byte what spd_dump's `partition_list` writes for it: one
  `<Partitions>` list, `size` in the table's own unit, last row `0xffffffff`
  ("take the rest"). This is how you get an XML to edit: dump the phone's own
  table and change the rows you need. On a phone those units are MiB — a 5 GiB
  `super` reads `size="5120"`, and growing it to 10 GB means `size="10000"`.
  Dumping a table is not a write — no `yes`.
  spd_dump also writes `partition_<unixtime>.xml` wherever it runs on **every**
  session that reads the table, so the file to edit is always there. spdhost
  writes that same file, into `--part-xml DIR` (env `SPDHOST_PART_XML_DIR`)
  instead of the working directory; the menu points it at the dump folder's
  `meta/`, so each table read leaves `partition_<unixtime>.xml` there (by
  default `/sdcard/Download/meta`, or `backup/meta` without storage
  permission) and option 4 (list partitions) says so. One name per run: a session that reads the
  table twice rewrites its own copy. `--part-xml ""` turns it off.

  The table is read the way spd_dump reads it, and **once per session**.
  spd_dump keeps a `gpt_failed` latch (`spd_dump.c:144`, set by
  `common.c:1143/1088/1095`) and guards every call site with
  `if (gpt_failed == 1)`, so the first command that needs the table asks the
  device and everything after it in the same run re-prints the table already in
  hand — `parts`, `partition-list`, `check-part`, `part-size`, `read-parts`,
  `print` and `write-part` share one read. spdhost reads it at the same point,
  at the FDL2 stage of `fdl`, so the table is there whether or not the session
  asks for it and a later listing costs no USB round trips.
  The read is `user_partition`, the first 32 KiB, tried as a **standard GPT**
  first (spd_dump's `gpt_info()`, `common.c:977`): header at LBA 1, entry array
  at `partition_entry_lba`, names from `partition_name` at offset 56 of each
  128-byte entry, sizes from the LBA range. A header found at sector 1 means
  eMMC, anywhere else UFS. The dump is kept as `pgpt.bin` and the message says
  so. Only when that is not a GPT does it fall back to the SPRD
  `READ_PARTITION` (0x2d) packet, whose reply is kept as `sprdpart.bin`. A
  device that answers neither is reported as having no table, and a name lookup
  then sends the name as given — `parts` is still not needed first, but without
  a table a numeric id cannot be resolved.
- `check-part NAME` — print `1` when the partition exists in the live table,
  `0` when it does not, like `spd_dump check_part`. Needs `parts`.
- `part-size NAME` (also `size_part`, `part_size`) — print the byte size from
  the live table, `0` when the name is absent, like `spd_dump size_part`.
  Needs `parts`. The menu's read-only "partition size" action uses this.
- `read-part NAME OFF SIZE OUT` — `SIZE` may be `-` or `full` for the whole
  partition. `K`/`M`/`G` suffixes and `0x` hex work; a bare number is bytes.
  `-`/`full` and a `0xffffffff` size are the two cases where the size is asked
  of the device (spd_dump's `check_partition`), which is the only way to size a
  partition the table does not know; a name the device will not size falls back
  to the table's own size. `splloader` stays at its fixed 256 KiB. Needs
  `parts`.
- `print` (also `p`) — spd_dump's `p`: list each partition with its byte size,
  `splloader` first as row 0 at 256 KiB. Read-only, no `parts` needed.
- `read-parts FILE.xml [DIR]` — spd_dump's `read_parts`: read every partition
  the XML list names into `DIR/NAME.bin`, in the list's own order. `DIR`
  defaults to the `path` directory, then the current directory. `userdata` in
  the list is skipped, `splloader` is 256 KiB, a `size="0xffffffff"` row is
  sized by the device, a `ubi`-prefixed XML filename scales sizes via `nand_info`,
  and `super` reads its `metadata` beside it. On NAND / no-table devices
  (`nparts == 0`), each row is probed via `check_partition` instead of skipping
  the list; otherwise a row the live table does not carry is skipped, as
  spd_dump's `dump_partitions` does (`common.c:1757`). On an A/B phone the `misc`
  image is read a second time at the end as the slot info (`common.c:1771`). The list
  itself is copied into `DIR` only when a destination was named — with none,
  the reference leaves it where it is, and so does spdhost.
- `dump all|all_lite|NAME DIR` — after `parts`, same session. `all` and
  `all_lite` take names and sizes from the table, add `splloader` (256 KiB),
  and skip blackbox/cache/userdata; `all_lite` also skips the inactive slot.
  Writes `DIR/NAME.img` (or `NAME.img.partial` on failure) and
  `DIR/meta/dump-manifest.txt` (`DIR` keeps only the images).
- `dump preset_modem DIR` — every `l_*` and `nr_*` row, plus `misc` when the
  device is A/B.
- `dump preset_resign DIR` — `vbmeta`, `splloader`, `uboot`, `sml`,
  `trustos`, `teecfg`, `boot`, `recovery`, in spd_dump's index order.

Writes:

- `write-part-plain NAME FILE` — `write-part` to `NAME` only: no `NAME_bak`
  copy and no temporary repartition, even on a non-A/B phone. Same confirm.
  With `SPDHOST_STATUS_FILE` set, each `write-part`/`write-part-plain` adds a
  `write-NAME=started|ok|failed` line.
- `write-part NAME FILE` — one partition, one file. `misc` accepts a
  2048-byte BCB or a file the size of the whole partition. A name containing
  `fixnv1` uses spd_dump's NV framing (checksum in the start packet);
  `calinv` is skipped; `runtimenv` is written where spd_dump erases it.
  vbmeta flags are left as they are in the file.

  On a non-A/B eMMC/UFS phone that has a `NAME_bak` row, plain `write-part`
  is spd_dump's `load_partition_unify`, which is more than one write. It
  reads the primary back first — the size that counts is the one the
  **device** reports (`size0 = check_partition(io, name0, 1)`, common.c
  2122), not the `NAME` row, which is why a table read and a burst of read
  frames precede the write. Then it writes the primary through the same
  rename `w-force` uses (`load_partition_force`, common.c 2126), and only if
  the device's size and the `NAME_bak` row agree does it write the image a
  second time under `NAME_bak`. The second copy is the one that boots when
  the first is broken, so it is written even when the primary's write failed:
  the reference's `load_partition_force` is `void` and its caller never looks
  at the result (common.c 1321, 2126). spdhost keeps that behaviour and still
  reports the failure, and the command still exits non-zero.

  Two deliberate differences from the reference, both in the check that
  decides whether to take that path at all. spd_dump's `get_partition_info`
  scans for `NAME_bak` and then reads `ptable[i]` with `i == part_count` when
  the name is missing (common.c 1589-1648) — an out-of-bounds read, so it
  force-writes on garbage even with no `_bak` row. spdhost does not copy
  that: no `_bak` row means a plain write. (The frame-level parity of the
  path above is pinned in `tests/write-seq.sh`, including both REPARTITION
  packets byte for byte against the vendored tool.)
- `w-force NAME FILE` — spd_dump's `w_force`, CLI only: rename the target row
  to `w_force` in a temporary table, write the image under that name, then
  send the original table back. The write that gets through where a plain one
  is refused, and the only write that does not stop at the row's size — the
  loader checks a write against the partition names it knows, and a name it
  has never seen is not checked. Refuses `splloader` (the reference's own
  blacklist) and `misc`. Takes the same `yes` as `write-part`; the menu does
  not offer it.
- `write-parts DIR` — restore path: write `DIR/<name>.img` after `parts`,
  skip the inactive slot, then set the active slot when the device is A/B.
  `super.img` without `metadata.img` erases `metadata` when that row exists.
  `write-parts-a` / `write-parts-b` force that slot.
- `write-files DIR` — flash path (menu `[6]`): write every named image,
  including an inactive `_a`/`_b` file. Does not erase metadata and does not
  change the slot. A name that is not on the phone, or a broken `fixnv1`,
  is skipped and the rest still go. An empty file, or one larger than its
  partition, stops the plan before anything is sent. A sparse image (starts
  with `0xED26FF3A`) is sent as that container and each chunk may wait up to
  100 seconds. Junk names (`*.txt`, `SHA256SUMS`, `misc-slotinfo`,
  `misc-before-*`, `*_bak`) are skipped.
- `wof NAME OFF FILE` / `wov NAME OFF VALUE` — patch `FILE` (or the 32-bit
  `VALUE`, little-endian) into `NAME` at `OFF`. `fixnv*`, `runtimenv*` and
  `userdata` are blacklisted, as in spd_dump's `w_mem_to_part_offset`; the
  phone has no partial write, so the whole partition is read, patched and
  written back under the same `yes` as `write-part`.
- `firstmode N` — write `0x53464D00 + N` at `miscdata` `0x2420` (spd_dump's
  `firstmode`). Writes misc, so it takes the same read-back and `yes` as the
  other misc writes.
- `repartition FILE.xml` — replace the phone's partition map with
  `<Partition id="name" size="N"/>` rows, `N` in MiB or `0xffffffff` for the
  last row ("take the rest"). Asks for `yes`; the menu never passes `--yes`
  to it. Get the starting XML with `partition-list` above (or the
  `partition_<unixtime>.xml` every table read leaves in the dump folder's `meta/`) rather
  than writing one by hand. The rest of the session resolves names and sizes against the
  new table, as spd_dump does, so `repartition grow.xml write-part boot
  boot.img` in one session writes against the enlarged boot. A later `parts`
  re-reads the table from the device, which need not match until the phone
  restarts. Up to 862 rows — the 16-bit frame length. **Afterwards, flash a
  `super.img` built for the new layout before booting Android** (menu `[8]`
  says so before the confirm and after the write; see the FAQ). The menu's
  pre-repartition copy of the old table is `meta/partition_<unixtime>.xml`.

The loader tells us what it is stored on — `Da_Info.dwStorageType`, read from
the FDL2 exec reply and from the flash-info exchange that follows it, and
corroborated by the table read (`Storage is emmc`, `Storage is ufs`, `Storage
is nand`, printed once per session). On eMMC and UFS the table is read
automatically after FDL2; on NAND the reference does not read one at all
(spd_dump.c:772), and neither does spdhost, so `parts` has to be run by hand if
you need it. NAND also refuses `w-force` (`w-force is not allowed on
NAND(UBI) devices`) and a plain write skips the `_bak` twin, both as
spd_dump does.

Slots and misc:

- `set-active a|b [--bcb recovery|fastboot]` — one session: read misc,
  patch the 32-byte slot block at `0x800` (and with `--bcb` the 2048-byte
  BCB at 0), write the whole misc back, read it back; with `--bcb` it then
  resets. A switch keeps the other slot's tries and `successful_boot` when
  misc holds a valid `bootloader_control` (magic `BCAB` and CRC). Otherwise,
  or with the global `--spd-dump-slot`, it writes spd_dump's fresh block
  (other slot priority 14, tries 1, successful 0). Refused unless the table
  has `uboot_a` and `uboot_b`. Warns that slot b's system may be empty when
  `super` exists. `--confirm-token` covers the patch, not the image: it is the
  sha256 of the line `spdhost-set-active <a|b> <BCB sha256|none>\n`.
  `write-parts` no longer rewrites the slot block when the target slot is
  already active.
- `misc-backup FILE` — read all of misc to FILE and read it back. Any
  failure stops the session before a write, even with `--keep-going`.
- `reboot-recovery` / `reboot-fastboot` — synthesize the 2048-byte Android
  BCB, splice it into misc at 0, write the **whole** misc back and verify it,
  then `reset`. Before that, spdhost reads 4 KiB of the active slot's
  `boot`, `recovery` (if present) and `vbmeta` and warns if the
  `ANDROID!`/`VNDRBOOT`/`AVB0` magic is missing. fastbootd needs an
  Android 10+ recovery. See
  [misc BCB images](#misc-bcb-images-phone-data-not-host-isa).
- `reset`, `power-off` (also `poweroff`). If the device drops off the bus
  (USB `NO_DEVICE`/`IO`) after the frame was sent, the command counts as
  success: `device left the bus on reset (expected)`. A timeout is still a
  failure. With `SPDHOST_STATUS_FILE=PATH`, spdhost appends `misc-verify=`
  and `reset=`/`power-off=` lines, which the menu uses to report the two
  results separately.
- `chip-uid` — read-only.

Anything that writes misc reads the whole partition first, unless the same
session already ran `misc-backup`. The automatic copy is
`misc-before-YYYYMMDD-HHMMSS.img` in the current directory. After the write
spdhost reads misc back: the new bytes must match and the rest must be
unchanged, or it does not reset. Like spd_dump, the command list stops after
`reset`, `power-off` or `reboot-*` succeeds.

Dangerous:

- `verity 0|1 [DIR]` — write byte `0x7B` of `vbmeta`. `0` writes `0x01` (dm-verity
  off); `1` writes `0x00` on every `vbmeta*` name that exists. This is the
  byte spd_dump writes, and it **is** the AVB flag byte: the vbmeta header's
  `flags` field is a big-endian u32 at `0x78`, so `0x7B` is its low byte
  (bit0 `HASHTREE_DISABLED` = `--disable-verity`, bit1
  `VERIFICATION_DISABLED` = `--disable-verification`). `verity 0` sets bit0 and
  clears bit1. The flags are inside the signed header, so **a patched vbmeta
  only boots with an unlocked bootloader**; `verity 1` or the saved original is
  the undo. A partition without the `AVB0` magic is refused. Each original is
  saved as `DIR/vbmeta-before-<name>-<time>.img` (DIR defaults to the
  `--part-xml` folder, else `.`) and its sha256 printed before anything is
  written; no backup, no write. The whole partition is read and written back,
  and a row that does not cover `0x7B` or is over 64MB is not written. Needs
  `parts`.
  spd_dump writes it through its force-write path (`w_mem_to_part_offset` →
  `load_partition_force`): a REPARTITION renaming the partition to `w_force`, a
  write to that name, then the original table to put the name back. spdhost
  writes the partition plainly — same bytes into the same partition, since the
  image *is* that partition read back — so an interrupted run cannot leave the
  phone carrying a `w_force` row. `w-force` is still there for an image that
  really is larger than its table row.
- `frp-reset OUT` — read all of the FRP partition to OUT, check the size,
  then erase it. A table with only `frp` (or `frp_a`/`frp_b`) uses that,
  and one with only `persist` (or `persist_a`/`persist_b` for the active
  slot) uses that. A table with **both** is refused, before the confirm and
  before any read, unless `SPDHOST_FRP_PART=frp` or `=persist` says which:
  set it to what `getprop ro.frp.pst` names on the phone. Menu Extra `[5]`
  asks (no default) and passes the answer. A failed or short read does not
  erase. Over 512MB is refused. Needs `parts`.
- `danger-erase NAME` — erase only `persist`, `persist_a`, `persist_b`,
  `splloader` or `splloader_bak`. A persist name that is not in the live
  table is not erased; `splloader` is still sent when the table has no such
  row, which is what the release unlock does.
- `erase-part NAME` — erase any other partition. Refuses `persist`,
  `persist_a`, `persist_b`, `misc`, `misc_a`, `misc_b`, `all`, `erase_all`,
  `splloader` and `splloader_bak` even with
  `--yes` or `--dangerous`; `danger-erase` is the way to persist/splloader. NAME is
  resolved against the live table first, as spd_dump's `e` does: `boot`
  erases `boot_a` on a slot-a phone, a number is a table index (`0` is
  `splloader`, so it is refused), and the refusals apply to the resolved
  name. A name the table does not know is refused, not sent literally.
- **`erase-part userdata` is refused** (also `userdata_a`/`userdata_b`).
  spd_dump's `e userdata` (common.c erase_partition, ~1170) never erases
  userdata: it writes the wipe BCB to misc and erases `persist`. Erasing the
  partition directly would leave recovery nothing to format, so spdhost
  refuses and points at the factory-reset path instead:
  `write-part misc misc/misc-wipe.bin` (menu `[10]` → `[1]`, or `[2]` → `[5]`).

### Offline image tools

These open no USB and ignore the device options. Unlike the release tools
they never overwrite their input file:

```
spdhost gen-spl-unlock        IN OUT    patch a dumped splloader into an unlock image
spdhost gen-spl-unlock-legacy IN OUT    the same for an older SoC generation
spdhost gen-fdl1-dl           IN OUT    patch an fdl1 for download mode
spdhost chsize                IN OUT    cut a DHTB image to its real size
spdhost pack-slot a|b IN OUT            patch a misc image at 0x800 for that slot
spdhost unpac [-d DIR] {list|check|extract} FILE.pac [names]
```

The release's `gen_spl-unlock` writes a temp file, removes the input and
renames over it, so running it on `splloader.bin` destroys the dump it is
patching. The output bytes here are the same. The two unlockers NOP the
CVE-2022-38694 check sites in an AArch64 loader and print the size and how
many sites they patched; `gen-spl-unlock-legacy` is for a loader where the
first reports 0 sites. A file that is not a DHTB image, one whose header
offset is zero, and one the header declares shorter than the file are each
refused with the reason and nothing is written.

`unpac` reads a PAC (supporting 64-bit `H_HISIZE`/`H_LOSIZE` entry sizes):
`list` prints one line per entry (index, id, name, size, offset, flags),
`check` verifies both CRC-16 headers, names the wrong one, and exits non-zero on
mismatch, and `extract` writes the payloads to `DIR` (the current directory when
`-d` is absent). Names are `*` and `?` wildcards matched against the file name
or the partition id; no names means everything. An entry with an empty name, a
zero offset or a zero size is skipped, and an output name containing `/`, `\` or
`:` is refused rather than written. `spdhost unpac -d DIR extract FILE.pac '*'`
extracts everything.

### spdhost caps

`spdhost caps` says what this build can do, for a caller (the menu, and later
the app) that should not guess from usage text. It opens no USB, needs no
device, reads and writes no files, and ignores the device options and
`TERMUX_USB_FD`. Output goes to stdout, exit status 0:

```
caps_format=1
build_sha=0123456789abcdef0123456789abcdef01234567
protocol=1
build_dirty=0
version=2.2.0
origin=https://github.com/Seuj09/Spd_dump_termux
license=GPL-3.0-or-later
cap=confirm-plan
cap=confirm-token
cap=dry-run
cap=events
cap=frp-part
cap=image-tools
cap=images-list
cap=loaders-check
cap=misc-bytes
cap=ops-dump
cap=ops-misc
cap=pack-slot
cap=parts-header
cap=status-file
cap=unpac
cap=usb-fd
cap=usb-fd-sock
cap=usb-fd-sock-reacq
cap=usb-scan
end
```

- **Format 1:** `key=value` lines and a final `end`. Line 1 is always
  `caps_format=1`; a reader checks it, ignores keys and caps it does not know,
  and treats output that does not end with `end` (or a non-zero exit) as no
  caps. `caps_format` changes only if this layout changes.
- **`version`:** the semantic CLI version (`2.2.0`, also printed by
  `spdhost --version` and included in the JSON `start` event).
- **`build_sha`:** the full commit the binary was built from (`make` and the
  cross build stamp it), or `unknown` for a build outside git.
- **`build_dirty`:** `1` when tracked files differed from that commit at
  build time (staged or not; untracked files do not count), `0` when they did
  not. `unknown` whenever `build_sha` is. Stamped the same way as `build_sha`.
  Added after the first three lines; a reader finds keys by name, not by
  line number (only line 1 is fixed).
- **`protocol`:** the caller-interface version (commands, their arguments and
  exit codes, `SPDHOST_STATUS_FILE` keys). It goes up only when something
  existing changes incompatibly; a new feature adds a cap instead.
- **`cap=`:** one line per feature this build has, sorted. A name is never
  reused for something else:

| cap | meaning |
|---|---|
| `confirm-plan` | `spdhost plan ARGS` and `--confirm-plan SHA256` (see "Confirm-plan") |
| `confirm-token` | `--confirm-token SHA256` authorises one misc write / set-active |
| `dry-run` | `--dry-run`: no USB, one `DRY` line per packet on stdout |
| `events` | `--events FD\|PATH`: JSON-lines event channel (see "Event channel") |
| `frp-part` | `frp-reset` refuses a table with both `frp` and `persist` unless `SPDHOST_FRP_PART` names one |
| `image-tools` | `gen-spl-unlock`, `gen-spl-unlock-legacy`, `gen-fdl1-dl`, `chsize` |
| `loaders-check` | `loaders check\|list\|verify` and `fdl/index` (see "Loaders check") |
| `misc-bytes` | the status file gets `misc-bytes=N` after `misc-backup[-expect]` |
| `pack-slot` | `pack-slot a\|b IN OUT` |
| `parts-header` | `parts FILE` starts with `# spdhost-parts shift S verified V` |
| `status-file` | `SPDHOST_STATUS_FILE` gets one `key=value` line per result |
| `unpac` | `unpac {list\|check\|extract} FILE.pac` |
| `usb-fd` | `--usb-fd N` / `TERMUX_USB_FD` adopt an open usbfs descriptor |
| `usb-fd-sock` | `--usb-fd-sock PATH`: take the descriptor from an app's unix socket (see "USB fd socket") |
| `usb-fd-sock-reacq` | `--usb-fd-sock` post-FDL `REACQ` descriptor re-handoff |
| `usb-scan` | `spdhost usb-scan`: read-only USB bus scan (`bus= dev= vid= pid= speed= mfg= prod=`) |

The menu decides whether the built-in image tools (`[8]` unlock) and `unpac`
(`[16]`) are there from `caps`, not from usage text. An spdhost older than
`caps` therefore counts as having neither: `[8]` falls back to the release's
`gen_spl-unlock`, `[16]` asks you to rebuild. The menu runs
`spdhost --dry-run caps`, so even such an old binary opens no USB for the
question.

### Loaders check

`spdhost loaders check` is the chip/pair/stub check of a loader set (FDL1,
FDL2, their load addresses and the BootROM exec stub). The menu and the app
both use it, so the rules live in one place. Like `caps` it is offline: no
USB, no device, and it writes nothing; it reads the files it is asked about
and `fdl/index`.

```
spdhost loaders check [--index FILE] [--soc ums9230|ums512|ums312|sc9863a|none]
                      [--exec ADDR|0] [--stub FILE] [--] FDL1 ADDR1 FDL2 ADDR2
spdhost loaders list   [--index FILE]   # chips and shipped pairs (absolute paths + sha256)
spdhost loaders verify [--index FILE]   # every indexed file present with its sha256
```

Refused (exit 1, `verdict=refuse` and a `reason=` line):

- two loaders of two chips (`not a pair`), by their bytes in `fdl/index`, or by
  an `.../fdl/<chip>/...` path when the bytes are not shipped;
- `--soc` that is not the loaders' chip, or `--soc none` ("another chip", no
  stub) with loaders of a known chip;
- an FDL1 or FDL2 address that is not the chip's;
- a shipped file used as something else: `fdl2-cboot.bin` (a uboot image) or
  an `fdl2-dl.bin` as FDL1, an exec stub as a loader;
- a file at an indexed path whose sha256 is not the indexed one (modified or
  corrupt), an empty or missing file;
- an exec stub of another chip, a stub with an FDL1 at another chip's
  address (M4), a stub address no chip ships (unless `--stub FILE`), a stub
  file that is the other address's stub or another chip's, a missing stub;
- an `fdl/index` that is malformed, truncated (no `end`), uses `..`, or whose
  chip addresses disagree with this build.

Allowed with a `warning=` line: FDL1 and FDL2 that are both shipped but for two
models of the same chip (`pair=mixed`), only one of them shipped
(`pair=partial`), and an FDL2 address other than `0x9efffe00` for "another
chip". With no `--exec`, the stub is the chip's primary one; `--exec 0` means
none; no chip means no stub. Output (format 1, `key=value`, ends with `end`):
`index`, `fdl1`/`fdl2` with `_sha256`, `_soc`, `_id` (`index`, `path` or
`none`: how the chip was known), `soc`, `fdl1_addr`, `fdl2_addr`, `exec`,
`stub`, `stub_sha256`, `stub_id`, `pair` (`<soc>/<model>`, `mixed`, `partial`
or `unknown`), `warning`, `verdict`, `reason`. Usage errors exit 2.

`fdl/index` is next to the binary in the package (or `../fdl/index`, then
`./fdl/index`). It is generated by `scripts/gen-fdl-index.sh` (the suite fails
when it is stale) and lists every file with its sha256, kind (`fdl1`, `fdl2`,
`cboot`, `stub`), chip and address, every shipped pair (`MODEL` is the menu's
`brand` or `brand/model`), and the chip table. CI also publishes
`fdl-pack-<sha7>.zip` (the `fdl/` tree with its index; deterministic, so its
sha256 can be pinned) and `fdl-pack-<sha7>.zip.sha256`. After unzipping it,
`spdhost loaders verify --index fdl/index` proves the files are the indexed
ones.

The menu runs `spdhost --dry-run loaders check` before every session that sends
loaders (`need_loaders`), on a typed loader set before it is saved, and on a
shipped model before it is offered. A refusal changes nothing: the globals of
this run and the saved config stay as they were (audit6 C3). The menu's own
bash checks still run first, so an spdhost too old to have the check keeps
the previous behaviour.

### Dump op and image list

`ops dump` is the dump the menu and the app both run (P0-7); the rules live in
the core so the two cannot drift. It is a session command (after the two
`fdl`s), and it does the table read itself:

```
spdhost [--part-xml DIR/meta] fdl ... fdl ... ops dump DIR --preset P [--preset P ...] [--headroom MIB] reset
```

`P` is `all`, `all_lite`, `preset_modem`, `preset_resign`, `imei` (miscdata,
prodnv, l_fixnv1/2, l_runtimenv1/2), or a partition name (`boot` follows the
live slot, `boot_b` is that row, `splloader` is 256 KiB). The words must be the
only preset; names can be repeated. In order it:

1. reads the live table into `DIR/meta/partition_list.txt` (and the confirm-plan
   state dir, like `parts`) and the active slot into `DIR/meta/misc-slotinfo.img`,
   once; stale `dump-manifest.txt` / `misc-slotinfo.img` of an earlier run are
   removed (images never are);
2. **plans** the bytes from that live table with the rows `dump` really reads:
   `all`/`all_lite` skip blackbox/cache/userdata, `all_lite` also the inactive
   slot (super, system, vendor... are read), `super` adds its metadata, nv1 is
   512 bytes shorter (audit6 C4: the old menu estimate skipped super and kept
   both slots). When the active slot is unknown (`slot=0`, e.g. the misc slot info
   could not be read), `dump` reads **both** `_a` and `_b` twins, so `all_lite` plans
   both, matching what lands on disk (the old bash "larger of the pair" was
   an underestimate);
3. **refuses before the first read** when `statvfs(DIR)` has less than the plan
   + `--headroom` MiB (default 64) available: `ops dump: REFUSED: not enough free
   space ...`, a `refused space NEED AVAIL` manifest line, exit nonzero (with
   `--keep-going` the ending still runs). A failed `statvfs` is noted and the
   dump goes on, as the menu did;
4. dumps each preset (the same reads as `dump`: `NAME.img`, a failed read leaves
   `NAME.img.partial`, an unsized one `NAME.img.unverified`);
5. checks `DIR/meta/dump-manifest.txt`: each file that completed at exactly the
   expected size is hashed and its line in `DIR/meta/SHA256SUMS` replaced
   (relative names: `cd DIR && sha256sum -c meta/SHA256SUMS`). An old flat
   dump's root `SHA256SUMS` moves into `meta/` first. An unverified file's line
   is dropped. Any failed, unverified or missing file makes the exit nonzero.

Layout (A5): `DIR` holds only the images; `DIR/meta/` holds `SHA256SUMS`,
`dump-manifest.txt` (`slot`, `start NAME BYTES FILE`, `ok|fail|unverified
NAME`, `missing NAME`, `plan FILES BYTES`), `partition_list.txt`,
`misc-slotinfo.img` and, with `--part-xml DIR/meta` (the menu sets
`SPDHOST_PART_XML_DIR`), `partition_<time>.xml` and `sprdpart.bin`. A
`--preset userdata` read asks first on the terminal, like `dump userdata`
(declined without one). `ops dump` is not a confirm-plan op in this build
(`plan` refuses it): it writes nothing to the phone. The caller composes the
ending (`reset` / `power-off`); `ops dump` never resets on its own.

`images list DIR [--json] [--verify]` is offline (no USB): the files a restore
of `DIR` (`write-parts`) would pick -- root only, the same junk rule, so
`meta/`, `*-before-*`, `*-slot[ab]`, `misc-slotinfo`, `*_bak`, `.partial`,
`.tmp`, `.unverified`, XML/txt and loaders are never offered -- sorted by file
name. Text: `NAME<TAB>FILE<TAB>BYTES<TAB>SHA256|-` per line. JSON (one line):

```
{"v":1,"dir":"DIR","layout":"meta","images":[{"name":"boot_a","file":"boot_a.img","bytes":67108864,"slot":"a","sha256":"…","verified":true}]}
```

`layout` is `meta`, `flat` (an old dump with a root `SHA256SUMS`) or `none`;
`sha256` is the recorded line (`null` without one); `verified` is present only
with `--verify` (the file was hashed and matches). Exit 1 when `DIR` cannot be
read, 2 on usage. caps: `ops-dump`, `images-list`.

menu.sh uses `ops dump` for every dump (one name, several names, all,
all_lite, imei, the presets) and `images list` for the restore and
"copy dumps to the flash folder" pickers when caps list them; an older
binary keeps the bash path.

### ops misc-reboot / ops set-active (P0-8)

The guarded misc writes the menu's `guarded_misc_session` did in bash, now in
the core (one implementation for menu.sh and the app):

```
spdhost [--confirm-token SHA | --confirm-plan SHA] fdl ... fdl ... parts FILE \
    ops misc-reboot recovery|fastboot DIR [--expect SHA256]
spdhost [--confirm-token SHA | --confirm-plan SHA] fdl ... fdl ... parts FILE \
    ops set-active a|b DIR [--bcb recovery|fastboot] [--ending reset|power-off] [--expect SHA256]
```

One session, **one** misc write:

1. the whole misc (size from the live table, or the device's probe on an
   unverified table: `misc-bytes=`) is read into a fresh
   `DIR/meta/misc-before-<time>.img` (never an existing name) and read back
   from disk; if that fails nothing is written;
2. its sha256 goes into `DIR/meta/SHA256SUMS` (relative to DIR) **before** the
   write;
3. `--expect SHA256`: stop here unless the misc just read hashes to it (the
   backup is kept);
4. the gate: `--confirm-token` (`misc-reboot`: sha256 of the 2048-byte BCB, as
   for `reboot-recovery`/`reboot-fastboot`; `set-active`: sha256 of the line
   `spdhost-set-active <a|b> <BCB sha256|none>\n`), a `--confirm-plan` step, or
   the typed confirm. **`--yes` is refused** (exit 2);
5. the BCB and/or the 32-byte slot block at 0x800 are spliced into the misc
   just read, the whole misc is written and read back (`misc-verify=`);
6. the ending: `misc-reboot` and `set-active --bcb` reset; `set-active
   --ending reset|power-off` ends that way; plain `set-active` leaves the
   ending to the next argv. The ending's result (`reset=` / `power-off=`) is
   reported apart from `misc-verify=` (a lost ack after a verified misc is not
   a failed write).

`set-active` refuses a table without `uboot_a`/`uboot_b` (not A/B) before it
reads anything, and takes only an explicit `a` or `b`. `misc-reboot` follows
the live slot (the BCB is slot-independent; the boot/vbmeta check before it
reads the active slot's images).

**Keep rule (A4, audit6 C10):** a backup that read back OK is never deleted,
whatever happens after it (expect mismatch, refused gate, failed write or
verify, lost reset ack). The only file removed is one that failed its own
read-back, and then no write was reached. Status lines (and `status` events):
`misc-backup=meta/misc-before-<time>.img`, `misc-bytes=N`,
`misc-backup-sha256=HEX`, `misc-backup-state=kept|removed`, then
`misc-verify=ok|failed|not-reached` and `reset=`/`power-off=`. Events:
`misc-backup` (`op`, `dir`, `file`, `bytes`, `sha256`) and `op` (`op`
`misc-reboot`/`set-active`, `target`, `state` `ok`/`failed`/`refused`,
`misc_verify`, `ending` (`ack`, `left-bus`, `timeout`, ..., `not-run`, or
`caller`), `backup`, `backup_state`, or `why`: `no-table`, `not-ab`,
`backup-dir`, `backup`, `sha256sums`, `misc-changed`).

`plan` takes both ops: the step is the same as `reboot-*` / `set-active`
(op, slot, the BCB or patch-line sha256), plus `backup-dir` and `expect`
lines, so a run with another DIR or digest is refused before USB. The
reboot/BCB ops still follow the **live** active slot (Debugger P2 note).

caps: `ops-misc`. menu.sh runs these ops for reboot-recovery,
reboot-fastboot and set-slot when caps list `ops-misc` (the core picks the
backup name, records and keeps it; the menu only reports); restore misc,
wipe-userdata and the slot-image write, and an older binary, keep the bash
path.

### Event channel

`--events FD|PATH` makes spdhost write progress as JSON lines, one object per
line, for a caller (the app) that wants more than the text on stderr. FD is
an already-open descriptor number, 3 or higher (a pipe, a socket, a FIFO or a
file); anything else is a PATH, opened for append (created with mode 0600).
A bad FD (below 3, not open, or the USB fd from `--usb-fd` /
`TERMUX_USB_FD` / `SPD_USB_FD`, by number or as another descriptor of the
same device) is refused with exit 2. A PATH that cannot be
opened, for example a FIFO nobody is reading, gets one
`events: PATH: ...; events off` line on stderr and the run goes on without
events. There is no environment variable for it. `caps`, `--self-test` and
the offline tools (`unpac`, `pack-slot`, the image tools) never open it; a
device session and `--dry-run` do.

Every line has the same envelope:

```
{"v":1,"seq":N,"t":MS,"ev":"TYPE",...}
```

`v` is the format version (1), `seq` counts events from 1, `t` is
milliseconds since the channel opened. A reader ignores types and fields it
does not know. The types:

| `ev` | fields | when |
|---|---|---|
| `start` | `version`, `build_sha`, `build_dirty`, `protocol`, `pid` | first line |
| `session` | `usb`: `fd`, `sock`, `scan` or `dry` | the device is open (or dry-run) |
| `stage` | `stage`: `brom`, `fdl1`, `fdl2` | the device reached a stage |
| `cmd` | `name`, `state`: `start`, `ok`, `failed` | each command on the command line |
| `hello` | `stage` (`brom`/`loader`), `try`, `of`, `result`, `ms` (BootROM only) | after each hello try |
| `progress` | `op` (`loader`/`read`/`write`), `name`, `done`, `total` (bytes) | at most once per MiB, and at the end |
| `status` | `key`, `value` | every `SPDHOST_STATUS_FILE` line, the same text |
| `usb` | `state`: `gone`, `reopened`, `reopen-failed` | the device dropped off the bus |
| `preflight` | `op` (`dump`), `files`, `need`, `headroom`, `avail` (-1 unknown), `slot`, `table_verified`, `ok` | `ops dump`, after the table and slot, before the first read |
| `dump-file` | `name`, `file`, `bytes`, `state` (`ok`/`failed`/`unverified`/`missing`), `sha256` (ok only) | `ops dump`, each file after the reads |
| `op` | `op` (`dump`), `state` (`ok`/`failed`/`refused`), `files`, `failed` or `why` | `ops dump` finished |
| `misc-backup` | `op`, `dir`, `file` (relative to `dir`), `bytes`, `sha256` | `ops misc-reboot`/`set-active`, the backup read back and recorded |
| `op` | `op` (`misc-reboot`/`set-active`), `target`, `state`, `misc_verify`, `ending`, `backup`, `backup_state`, or `why` | a misc op finished or refused |
| `dropped` | `count`, `total` (no `seq`) | events were lost, see below |
| `end` | `rc`, `dropped` | last line; `rc` -1 when the run stopped by `exit()` mid-command |

`hello` `result` is `ver` (answered), `timeout`, `response` (something
other than VER), `send-timeout`, `send-error`, `recv-error`, `gone` or `wall`
(the hello's time budget ran out; `try` is then the tries done). A command's
`ok`/`failed` is settled when the next command starts or the run ends. A
sample (`--dry-run exec_addr ... fdl ... fdl ...`):

```
{"v":1,"seq":1,"t":0,"ev":"start","build_sha":"0123456789abcdef0123456789abcdef01234567","build_dirty":"0","protocol":1,"pid":4242}
{"v":1,"seq":2,"t":0,"ev":"session","usb":"dry"}
{"v":1,"seq":3,"t":0,"ev":"stage","stage":"brom"}
{"v":1,"seq":4,"t":0,"ev":"cmd","name":"exec_addr","state":"start"}
{"v":1,"seq":5,"t":0,"ev":"cmd","name":"exec_addr","state":"ok"}
{"v":1,"seq":6,"t":0,"ev":"cmd","name":"fdl","state":"start"}
{"v":1,"seq":7,"t":0,"ev":"hello","stage":"brom","try":1,"of":15,"result":"ver","ms":0}
{"v":1,"seq":8,"t":1,"ev":"progress","op":"loader","name":"/sdcard/spd/fdl1-dl.bin","done":61624,"total":61624}
{"v":1,"seq":9,"t":1,"ev":"hello","stage":"loader","try":1,"of":10,"result":"ver"}
{"v":1,"seq":10,"t":1,"ev":"stage","stage":"fdl1"}
{"v":1,"seq":11,"t":1,"ev":"cmd","name":"fdl","state":"ok"}
{"v":1,"seq":12,"t":1,"ev":"cmd","name":"fdl","state":"start"}
{"v":1,"seq":13,"t":6,"ev":"progress","op":"loader","name":"/sdcard/spd/fdl2-dl.bin","done":1040008,"total":1040008}
{"v":1,"seq":14,"t":6,"ev":"stage","stage":"fdl2"}
{"v":1,"seq":15,"t":6,"ev":"cmd","name":"fdl","state":"ok"}
{"v":1,"seq":16,"t":6,"ev":"end","rc":0,"dropped":0}
```

**The channel never waits for its reader**, so it cannot slow the transfer
or the BootROM hello. Each event is one line of at most 1024 bytes (under
`PIPE_BUF`, so a pipe takes a line whole or not at all), written once without
blocking: `send(MSG_DONTWAIT|MSG_NOSIGNAL)` on a socket; on a pipe, FIFO or
tty, spdhost opens its own description of it (`/proc/self/fd/N`, with
`O_NONBLOCK`) and writes there, so the flags of the caller's descriptor,
and of spdhost's own stdout and stderr when FD is one of them
(`--events 3 3>&1`), are never changed; a regular file is written plainly.
If that private description cannot be had, spdhost refuses an FD that is
its own stdout or stderr (`events: fd N: ...; events off`), and otherwise
sets `O_NONBLOCK` on the shared descriptor for the run and puts it back at
the end (a killed run cannot put it back); if even that fails, events go
off rather than risk a blocking write. A line the reader has no room for right now is dropped and
counted; the next line that does get through is preceded by a
`{"v":1,"t":..,"ev":"dropped","count":N,"total":T}` line, and `end` repeats
the total. `dropped` lines have no `seq`, so the gaps in `seq` are exactly
the lost events. A reader that went away (`EPIPE`) turns the channel off
for the rest of the run; SIGPIPE is ignored while events are on, so it
cannot kill spdhost (child processes it starts inherit that). A hello event
is sent only after its try finished, never between the send and the reply.
With events off, nothing of this runs. `SPDHOST_STATUS_FILE` is unchanged;
every line it gets is also a `status` event.

Strings in events (names, paths, status values) are always valid UTF-8:
non-ASCII text is kept as it is, a byte that is not valid UTF-8 becomes
`\ufffd`, and a string too long for its field is cut on a character
boundary and ends in `\u2026` (`…`), so a cut name can be told from a
whole one.

For the app (or any other reader):

- **Use a pipe or a socket**, passed as `--events FD`. A PATH is for
  debugging: a regular file is written synchronously, and on Android's
  `/sdcard` (FUSE) a write can stall for milliseconds under I/O load, on the
  same thread that runs the hello and the transfer. Do not point
  `--events` at a file under `/sdcard`.
- **The process exit status is authoritative.** `end` is best-effort: it is
  dropped like any other event if the reader is behind when spdhost exits,
  and a run that stopped by `exit()` mid-command reports `end` `rc` -1 with
  that command's `ok`/`failed` never sent. Take success or failure from the
  exit status, and treat `end` and the last `cmd` result as optional.

### Options

Options go before the commands, and never in front of the device path.

```
--version         print CLI version (2.2.0) and exit
--usb-fd N        adopt an already-open usbfs descriptor
--usb-fd-sock PATH take the descriptor from the Android app's unix socket (see "USB fd socket")
--vid/--pid       desktop enumeration (default 1782:4d00; validated 0x0001..0xffff)
--wait N          desktop: poll up to N seconds for the USB device to arrive
--stage [N]       reconnect to an already-running stage (-r / --reconnect; auto-probes BROM/FDL1/FDL2 + SPRD4)
--kick            send AUTODLOADER on diag port (1782:4d03) and wait for BootROM (1782:4d00)
--kickto MODE     send diag mode-switch (0..127) on 1782:4d03 and wait for 1782:4d00
--timeout MS      bulk timeout (default 1000)
--step N          partition chunk size, decimal or 0x hex; clamped to 0xf800
                  and rounded up to a multiple of 0x800 (spd_dump blk_size; auto 0xf800 on UFS)
--no-line-state   skip the smartphone line-state control transfer
--keep-going      a failed read-part is logged and the next command runs
--yes             skip the typed yes for write/erase/repartition/reboot-*
--dangerous       authorize verity/frp-reset/danger-erase without a typed word
--confirm-plan SHA256    run exactly the plan `spdhost plan` printed (see "Confirm-plan")
--confirm-token SHA256   authorize one misc write whose bytes hash to it
--part-xml DIR    leave partition_<unixtime>.xml in DIR on every table read
                  (env SPDHOST_PART_XML_DIR; "" = off). The menu sets it to the
                  dump folder's meta/, as spd_dump leaves that file behind itself
--verbose
--dry-run         no USB: fake replies, print each packet for sequence tests
--events FD|PATH  JSON-lines progress events; never waits (see "Event channel")
--self-test       framing check, no device
```

`--step` defaults to 4096, or 0xf800 once an `fdl` goes to `0x5500` or
`0x65000800` (spd_dump's highspeed `blk_size`). sc9863a (FDL1 at `0x5000`)
stays at 4096, as it does in spd_dump, so a full dump there is slow. To try
bigger chunks, start the menu with `SPDHOST_STEP=0xf800 bash scripts/menu.sh` (or pass
`--step 0xf800` to spdhost); it is not the default because it has not been
confirmed on a sc9863a loader. If reads then time out, drop it again. Loader downloads are always
sent in 528-byte chunks; `--step` is for partition reads and writes only.
`--keep-going` lists the failures at the end and exits 1; USB timeouts and a
device reset still stop the run. The menu's `all`/`all_lite` use it, check
each file's size, rename short ones to `NAME.img.partial`, and add the good
ones to `meta/SHA256SUMS` in the dump folder. The names in it are relative to
the dump folder itself, so check a dump from there:

```sh
cd /sdcard/Download && sha256sum -c meta/SHA256SUMS
```

(`cd meta && sha256sum -c SHA256SUMS` does not work: the lines say
`boot_a.img`, not `../boot_a.img`.) An older dump with `SHA256SUMS` at the
top of the folder is checked with `sha256sum -c SHA256SUMS` there.

If more than one USB device is plugged in, `spdhost-usb` stops and lists
them; copy a path from `termux-usb -l` and put it first, before the `--`:

```sh
spdhost-usb /dev/bus/usb/001/002 -- \
  fdl fdl1.bin FDL1_ADDR fdl fdl2.bin FDL2_ADDR parts
```

`TERMUX_USB_FD` (or `SPD_USB_FD`) is the same as `--usb-fd` when neither is
given.

### USB fd socket

`--usb-fd-sock PATH` is how the **Spdhost Android App (`v1.0.0`)** hands
`libspdhost.so` the phone without Termux: the app holds the
`UsbDeviceConnection`, listens on a filesystem-path unix stream socket in its
private directory (`FdSocketServer`), and starts the engine with this option.
Termux users never need it; `spdhost-usb`, `--usb-fd` and `TERMUX_USB_FD` work
as before.

```
spdhost -> app   connect(PATH); the app's uid must equal spdhost's (SO_PEERCRED),
                 otherwise spdhost refuses and sends nothing
spdhost -> app   "HELLO 1\n"
app -> spdhost   1 byte 'F' carrying the usbfs fd (SCM_RIGHTS)
                 (a byte without an fd, EOF, or nothing within 10 s = refused, exit 1)
... the session runs on that fd, exactly as with --usb-fd ...
spdhost -> app   "REACQ vid=1782\n"   after a post-FDL USB reset if the device dropped off the bus
app -> spdhost   1 byte 'F' + new fd (SCM_RIGHTS) if reacquired, or 'N' (no fd) on decline/timeout
spdhost closes the socket when the session ends.
```

- PATH must be shorter than 108 bytes (`sun_path`). Use a path socket in an
  app-private directory, not the abstract namespace, and unlink it after the
  session.
- Post-FDL `REACQ` allows the Android App to hand over a freshly opened
  `UsbDeviceConnection` fd if the target re-enumerates after FDL1/FDL2 exec
  (reacquire never runs mid-BootROM hello).
- Cannot be combined with `--usb-fd` or `--dry-run` (exit 2). When it is
  given, `TERMUX_USB_FD`/`SPD_USB_FD` are ignored.
- `--events` reports `"usb":"sock"` in the `session` event.

## misc BCB images (phone data, not host ISA)

`no-root/misc/` ships opaque 2048-byte Android bootloader control block
images for partition `misc` at offset 0. They are **target phone BCB**, not
host-architecture binaries and not chip loaders; the same files work on
arm32 and arm64 Termux hosts.

| File | Contents | sha256 |
|------|----------|--------|
| `misc/misc-recovery.bin` | `boot-recovery` @0 | `7b3d5382b8a753269520c60f01124f5dcea1a3c2e2e8c304623a46df79d046aa` |
| `misc/misc-fastbootd.bin` | + `recovery\n--fastboot\n` @0x40 | `d5e5251516f466735c7bdd54b470902260bfc70c3d1aa7fe7b0092d76413ac26` |
| `misc/misc-wipe.bin` | + `recovery\n--wipe_data\n` @0x40 | `bd6b67e852d6072e6fb87040f2ac40216d5b661b7fa661e7024569ecf8ddb3a7` |

Each file is exactly 2048 (`0x800`) bytes; A/B `bootloader_control` lives at
`0x800`. Do not `erase-part misc` as a shortcut. spdhost never sends a bare
2048-byte write. A BCB, whether from `reboot-*` or `write-part misc
<2048-byte file>`, is spliced into the misc image the session just read, and
the whole partition is written and read back. spd_dump writes the 2048 bytes
alone, so a loader that programs misc in 4 KiB (or larger) units zero-fills
`0x800..0xfff` and loses the slot block. The `--confirm-token` for a BCB is
still the sha256 of those 2048 bytes.

`reboot-recovery` and `reboot-fastboot` synthesize the same BCB TomKing
uses after two matching loaders, write it into `misc` (whole-partition
read-modify-write), then reset. fastbootd is part of recovery and only exists
on an Android 10+ recovery image. They ask
you to type `yes` unless you pass `--yes` (CLI automation only); the menu
uses `--confirm-token` instead, as described above.

The reboot submenu under `[2]` also has `[5]` wipe userdata (writes
`misc/misc-wipe.bin` then `reset`; recovery honors `--wipe_data` and erases
userdata on the next boot) and `[6]` restore misc from one of the
`misc-before-*.img` copies in the dump folder's `meta/`. The wipe item does **not** erase
`persist` or `userdata` itself — the separate FRP command does that, and it
is labeled dangerous. Use only on a sacrificial device.


## Command order

`fdl` the first time speaks BootROM: line-state control transfer, CRC-16
check-baud, connect, download, execute, then check-baud again with the
additive checksum. The second `fdl` downloads the next loader and executes
it. `ping` is only a handshake; `ping --fdl` uses the FDL checksum and marks
the session as already in FDL1, so a following `fdl` sends the second loader
instead of talking to BootROM again. Partition commands assume you are
already talking to a loader that understands them.

If execute makes the phone drop off the bus, spdhost closes the dead handle
and reopens: on Termux by calling `termux-usb` again for a new descriptor
over a socket (`grab_termux` / `spd_usb_reacquire`), on the desktop by
scanning for vendor `1782` (any product id, which is logged; the vendor must
stay `1782`). A reset during `read-part` or `write-part` aborts that command
instead of resending the chunk. Reconnect is **not** attempted mid-BootROM
hello.

The Termux reopen speaks both descriptor forms. `termux-usb -E` exports the
descriptor as `TERMUX_USB_FD`; an older `termux-usb` without `-E` passes it as
the launcher's `argv[1]` instead. Both sides handle both: the wrapper probes
for `-E` once and its launcher reads `${TERMUX_USB_FD:-${1:-}}`, and the
reopen child probes the same way before choosing its `termux-usb` arguments
rather than hardcoding `-E`. Without that, a phone that resets after a loader
step on an older Termux:API could never be reopened — the handle stayed dead
and every following transfer timed out.
