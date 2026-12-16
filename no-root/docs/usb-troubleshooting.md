# BootROM Hello, USB Troubleshooting & spd_dump Differences

Back to [no-root/README.md](../README.md).

## BootROM hello and USB troubleshooting

The BootROM window is short and the first permission dialog usually outlasts
it. Cold-unplug the target ≥5 s between sessions; success once does not make
later tries stickier without a replug.

Nothing that talks to Termux:API *blocks* between "the device was found" and
`termux-usb` being spawned. That gap is the whole window, and every API call
is a broadcast round trip through the same app that has to raise the
permission dialog. Detection is a poll of `termux-usb -l` about every 0.3 s.
A list that itself took longer is not followed by another full pause, so a
slow answer does not stack on top of the interval. "found" still lands up to
one poll after the device appeared; `usb: listed … @Xms` and
`usb: child start fd=N @Zms` in the wrapper output are the two timestamps to
compare when a session dies right after detection.

The first poll is only a snapshot. A phone that appears on the next poll,
while a charger was already listed, is the device that gets opened. When the
listing names `vendor_id`, or when `/sys/bus/usb/devices` is readable, vendor
1782 is the download-mode phone (BootROM and diag both use it) and any other
vendor is left alone. One new path with no vendor, and a single
already-attached path with no vendor, stay the old rules, so a Termux:API
that prints only paths is unchanged. `SPD_USB_NO_SYSFS=1` skips the sysfs
read. An explicit `/dev/bus/usb/N/M` argument skips the wait entirely.

The wake lock is taken *before* the wait loop (after argument/binary validation,
so error paths never hold a lock, and completely off the detection →
`termux-usb -r -e` critical path). Set `SPD_WAKE_LOCK=0` to skip it.
Device-found toast and vibrate are intentionally *not* fired right before
`termux-usb -r -e`, because any Termux:API Binder IPC there races with the USB
permission dialog; toast and vibrate still fire after the session finishes
(`SPD_USB_NOTIFY=0` turns both off). Both `usb-wrap.sh` and `usb-pick.sh`
export `LC_NUMERIC=C` so timing/sleep calculations never break on comma-decimal
locales.

Stay in the package root so `scripts/spdhost-usb` finds `./spdhost`. Set
`SPDHOST_BROM_TRACE=1` for claim→try breadcrumbs (`brom: open/claim`,
`brom: line-state done`, `brom: try N`), including device speed and endpoint
addresses. The wrapper always prints thin USB timing lines
(`usb: listed … @Xms`, `usb: child start fd=N @Zms`) with no env needed.
BootROM hello send/recv uses `SPDHOST_BROM_TIMEOUT` only, not
`max(--timeout, BROM_TIMEOUT)`, and each try's own timeout ramps from
`SPDHOST_BROM_TIMEOUT_MIN` up to that ceiling over
`SPDHOST_BROM_TIMEOUT_RAMP` tries, so more tries land inside the window.
Each BootROM start prints a line like
`brom: hello hello_to=250..3000(x6) wall=46000(auto) tries=15`.

`SPDHOST_USB_CAPS=1` asks usbfs what the host kernel supports
(`USBDEVFS_GET_CAPABILITIES` on the termux-usb descriptor, the same ioctl
libusb runs when it opens the device) and prints the raw mask, the decoded
flags (`ZERO_PACKET`, `BULK_CONTINUATION`, `NO_PACKET_SIZE_LIM`,
`BULK_SCATTER_GATHER`, `REAP_AFTER_DISCONNECT`, `MMAP`, `DROP_PRIVILEGES`)
and the bulk path that puts libusb on:

- `BULK_SCATTER_GATHER` or `NO_PACKET_SIZE_LIM`: a single URB per transfer;
- otherwise the transfer is split into 16384-byte (`MAX_BULK_BUFFER_LENGTH`)
  URBs, with `BULK_CONTINUATION` when the kernel has it and without it when
  it does not.

If the ioctl fails it prints the errno; libusb then assumes
`BULK_CONTINUATION` only (linux_usbfs.c:1344). It is read-only and sends
nothing to the phone; with the variable unset (or anything but `1`) it does
nothing at all. spdhost caps every bulk IN at 16 KiB, which is a single URB
in every one of those branches. Why bigger reads failed on the Android 10 Go
host is not proven yet: run once with `SPDHOST_USB_CAPS=1
SPDHOST_BROM_TRACE=1` and keep the output to settle it.

The floor of that ramp is `SPDHOST_BROM_TIMEOUT_MIN`, default **250 ms** —
the value the known-good build (`spdhost-exp-write-a6cb72d`, the one a real
phone was detected and flashed with) ships, and what this menu's own smoke
test text has always said. It was raised to 1000 ms for a while, on the
theory that a 250 ms floor lets a BootROM that answers try 1 *while* try 2 is
being sent emit two VER frames, the second of which the next command reads as
`unexpected response 0x0081`. That theory did not survive contact with
hardware: every release with the 1000 ms floor detected the device and then
timed out. If you are chasing that frame race on your own host, raise it
yourself with `SPDHOST_BROM_TIMEOUT_MIN=1000`.

A mid-hello USB reacquire was removed: it hit `LIBUSB_ERROR_BUSY` and a
second Allow dialog. `SPDHOST_BROM_REACQ` therefore defaults to **0**, and
BootROM OUT `LIBUSB_ERROR_TIMEOUT` during check-baud is soft — the remaining
tries continue on the same handle. If claim returns `BUSY` (a leftover claim
after an unclean exit) stderr prints an unplug/replug hint; spdhost also
releases the interface before close and on `atexit` so the next run can
claim cleanly. Ctrl-C during a hello, read-part, write-part or erase-part
stops that operation at its next checkpoint and exits normally, so that
release runs; a second Ctrl-C restores the default action.

On a Linux PC that can open the device node, drop `spdhost-usb` and call the
binary directly; the command words after that are the same.

| Variable | Default | Effect |
|---|---|---|
| `SPDHOST_BROM_TRIES` | 15 | hello attempts |
| `SPDHOST_BROM_TIMEOUT` | 3000 | per-try ceiling (ms), hello only |
| `SPDHOST_BROM_TIMEOUT_MIN` | 250 | ramp floor (the known-good build's value) |
| `SPDHOST_BROM_TIMEOUT_RAMP` | 6 | tries spent reaching the ceiling |
| `SPDHOST_BROM_NO_RAMP` | 0 | `1` = every try uses the ceiling |
| `SPDHOST_BROM_WALL_MS` | auto | overall wall; explicit wins, capped at 120000 |
| `SPDHOST_BROM_PAUSE_MS` | 500 | pause between tries |
| `SPDHOST_BROM_SETTLE_MS` | 100 | pause after line-state, before hello |
| `SPDHOST_BROM_DRAIN` | 0 | `1` = short bulk-IN drain after settle |
| `SPDHOST_BROM_REACQ` | 0 | soft same-handle settle+retry after a miss (`1`/`2`) |
| `SPDHOST_NO_CLEAR_HALT` | 0 | `1` = omit `libusb_clear_halt` on the bulk endpoints before the hello |
| `SPDHOST_NO_SET_CONFIG` | 0 | `1` = omit `SET_CONFIGURATION(1)` when the device reads as config 0 |
| `SPDHOST_NO_SEND_ZLP` | 0 | `1` = omit the zero-length OUT packet after a 512-byte-multiple bulk write |
| `SPDHOST_BROM_TRACE` | 0 | `1` = breadcrumb timestamps without `--verbose` |
| `SPDHOST_USB_CAPS` | 0 | `1` = print the usbfs capability mask and the libusb bulk path it implies (read-only) |
| `SPD_USB_ATTACHED_GRACE` | 0 | wrapper grace before it gives up on the device |
| `SPD_USB_SKIP_REQUEST` | 0 | `1` = omit `-r` on a warm, already-authorized run |
| `SPD_USB_NO_SYSFS` | 0 | `1` = do not read `idVendor` from sysfs when the listing has no vendor |

**Warn:** `SPD_USB_SKIP_REQUEST=1` fails open if the grant was never given
(permission denied / never started). Keep the default `-r` for a cold first
plug, and do not export it as a global default in menus.

The three `SPDHOST_NO_*` rows before `SPDHOST_BROM_TRACE` each turn **off**
one piece of traffic that is **on by default**:

- `CLEAR_FEATURE(ENDPOINT_HALT)` on both bulk endpoints, right after
  line-state and before the first `0x7e`;
- `SET_CONFIGURATION(1)` when the device reports configuration 0;
- a zero-length OUT packet after any bulk write that exactly fills a 512-byte
  high-speed or 64-byte full-speed packet.

That default is the known-good build's. The vendor reference
(`spd_dump/common.c`) sends none of them, and a release was cut that followed
the reference and turned all three off — after which every phone was detected
and then died, with `device exited immediately after being detected` and a
blanket `LIBUSB_ERROR_TIMEOUT`. Matching the build that worked is therefore
the rule, and the reference is not the last word. Keep all three on; use the
`SPDHOST_NO_*` switches only to A/B a specific host that dislikes one, not to
fix a general failure.


## Where this deliberately differs from spd_dump

Everything the two tools share is meant to put the same bytes on the wire, and
the sequence tests compare frame for frame against a build of spd_dump. These
are the places where spdhost knowingly does something else:

- **The verbs that only make sense inside spd_dump's own debug loop are not
  ported**: `send`, `write_flash`, `write_word`, `sendloop`, `end_data`,
  `transcode`, `disable_transcode`, `blk_size`/`bs`, `fblk_size`/`fbs`,
  `read_pactime`, `baudrate`, `slot`, `timeout` and `verbose`. Each is either a
  raw packet injector, a knob our CLI already has as an option (`--timeout`,
  `--verbose`, `--step`), or, in the case of `baudrate`, compiled out of
  spd_dump itself under `USE_LIBUSB` (`spd_dump.c` line 794). Transcode
  (`DISABLE_TRANSCODE` after FDL2) is honoured automatically from `Da_Info`,
  while `rawdata 0|1|2` and `nand_id ID` are supported as CLI commands in v2.0.0.
- **`--kick`, `--kickto N`, `--wait N`, and `--stage`/`-r` (v2.0.0):** desktop
  libusb sessions support `--wait N` (polling for device arrival), `--kick` /
  `--kickto N` (sending `AUTODLOADER` / mode-switch on diag port `1782:4d03`
  and waiting for `1782:4d00`), and `--stage [N]` / `-r` (probing an
  already-running BROM/FDL1/FDL2 stage including `SPRD4` banners). On Termux
  under `termux-usb`, `SPD_USB_WAIT` (default 90 s) in `spdhost-usb` handles
  waiting for the device to appear before opening the FD.
- **`erase_all` and `erase_part all` are not offered.** `spd_dump.c:1068,1088`
  send `erase_partition("all")` after a typed confirmation. spdhost refuses
  `all` in `erase-part` even with `--yes` or `--dangerous`; `danger-erase` is
  the only path to a whole-partition erase, and it is limited to `persist` and
  `splloader` names.
- **`exec` is not a separate verb.** The reference sends `EXEC_DATA` for the
  FDL2 loader from an `exec` command that must follow the two `fdl`s; spdhost's
  second `fdl` sends it itself. `fdl ... fdl ...` therefore reaches FDL2 where
  the reference needs `fdl ... fdl ... exec skip_confirm 1`.
- **`exec_addr` refuses a missing stub; the reference drops it.** spd_dump's
  `exec_addr` path (`spd_dump.c:815`) zeroes `exec_addr` when
  `custom_exec_no_verify_<hex>.bin` is not on disk and then flashes a plain
  download — the run proceeds without the no-verify stub, which is the one
  variable that decides whether FDL1 is signature-checked. spdhost names the
  missing file and stops (rc 1) instead of starting that run.
- **Verb spellings.** The reference's one-letter aliases `r`, `w` and `e` are
  not accepted; they are `dump`, `write-part` and `erase-part` here, and `dump`
  takes an explicit output directory rather than writing to the working
  directory. Wherever the reference spells a verb with an underscore
  (`read_part`, `check_part`, `partition_list`, `read_parts`, `size_part`,
  `w_force`, `keep_charge`, `read_flash`, `read_mem`, `erase_flash`) that
  spelling still works.
- **`skip_confirm` is `--yes`.** The reference's `skip_confirm 1` turns off its
  own typed prompts; spdhost spells that `--yes`, and the menu never passes it.
- **Exit codes.** spd_dump reaches `FDL2 >` and keeps reading commands, so a
  scripted run of it ends on a timeout; spdhost runs the command list and
  exits, nonzero on the first failure unless `--keep-going`.
- **Where the text goes.** spd_dump prints everything, including its table, to
  stderr. spdhost prints command *data* (`print`, `parts`, `part-size`,
  `check-part`, `chip-uid`) to stdout and its progress to stderr, so the output
  can be piped. The messages a test greps for are the same strings.
- **Up to 862 list entries.** spd_dump's partition-list parser stops at 128
  (`spd_dump.c` `dump_partitions`), while the frame it sends can hold 862;
  spdhost takes the larger bound.
- **The standard-GPT parse is bounded where the reference is not.** spd_dump's
  `gpt_info()` trusts whatever the 32 KiB `user_partition` dump happens to
  contain: a header at sector 0 makes its `real_SECTOR_SIZE` zero, it then seeks
  and reads with that, and a table claiming more entries than the dump holds is
  read past the end of the buffer. spdhost refuses the zero-sector header with a
  message, reads only the entries the 32 KiB dump actually contains (and says
  how many it trimmed), caps the count at 4096, and refuses an entry size below
  the 128 bytes a record needs. The tables a real phone answers with are parsed
  identically to the reference — the row names, sizes and the resulting XML are
  byte for byte the same (`tests/gpt-seq.sh` asserts that against the vendored
  spd_dump).
- **A full GPT with no empty entry.** spd_dump calls the count "the index of the
  first entry whose LBA range is all zero" (`common.c:1029`); when every entry is
  used, that index never arrives and its count stays 0, which it then reports as
  no table at all. spdhost takes all the entries in that one case, so the rows
  are not lost. A phone always leaves the array padded with zeroed entries, so
  this only matters for a table packed to the last record.
- **A read the device will not size falls back to the table.** spd_dump's
  `check_partition` returns 0 when the loader refuses to answer, and a
  `read_parts` row of `0xffffffff` then reads nothing. spdhost uses the table's
  own size for that row instead and says so, so a list dumped from one phone
  still reads on a loader that will not answer the probe. `read-part
  splloader 0 -` is the other side of the same coin: the reference refuses the
  name, spdhost keeps its fixed 256 KiB. A name the live table has no row for
  is refused by the reference — it says `part not exist` and skips the row — but
  the single `read-part` still sends the read when an explicit size was given,
  which is how a raw region with no table row is read without inventing a
  partition first. In a `read_parts` **list** the row is skipped instead, by
  both tools (`common.c:1757`).
- **NAND.** spdhost tracks the storage type and honours its consequences
  (no automatic table read, `w-force` refused, no `_bak` twin), and in v2.0.0
  supports `nand_id ID`, `ubi<N>m` size specs, and no-table fallback reads
  (`dump NAME`, `read-part NAME 0 full`, `check-part`, `part-size`) via
  `check_partition`. eMMC and UFS (auto `0xf800` step) remain the most tested
  paths.
- **Raw-data writes.** `Da_Info.bSupportRawData` and `dwFlushSize` are parsed
  and reported. Raw-data writes default to **off (`rawdata 0`)** on libusb so
  plain HDLC-disabled writes never regress on Android OTG hubs, and can be
  opted in explicitly with `rawdata 1` or `rawdata 2` when the loader advertises
  support.

## What this is not

Not a replacement for PC `sfd_tool` or direct `.pac` flashing. For a graphical
UI on Android without Termux, use the **Spdhost Android App (`v1.0.0`)** APK
from [Releases](https://github.com/Seuj09/Spd_dump_termux/releases/latest).
`unpac` (in both the CLI and the Android App) lists, checks and extracts a
`.pac`; it does not flash one directly — extract it first, then flash the
extracted images. Reopen covers a USB reset between loader stages; it does not
resume a partition read or write that was cut in half.

spdhost does not implement a BootROM exploit. It builds the loader the
published one uses (`gen-spl-unlock`, `gen-spl-unlock-legacy`,
`gen-fdl1-dl`, `chsize`), so `spl-unlock.bin` can be made on the phone from
your own dump.

`spdhost` is original, MIT-licensed code (`LICENSE`). It is not a fork of
the other Termux clients. Two credits worth stating: the four image tools in
`src/dhtb.c` are transcriptions of TomKing062's published CVE-2022-38694
sources (said so in that file's header), and spdhost follows spd_dump's
on-wire behaviour throughout. The TomKing / ilyakurdyukov client vendored
under [`spd_dump/`](spd_dump/) is a separate work with its own `NOTICE` and
pin.
