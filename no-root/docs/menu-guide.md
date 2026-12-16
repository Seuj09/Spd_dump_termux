# spdhost Interactive Menu Guide

Back to [no-root/README.md](../README.md).

## The menu

`scripts/menu.sh` is a front end over the same commands. Copy it into
`$PREFIX/bin/`, or run `bash scripts/menu.sh` from the package root (or from
`scripts/`) with a built or release-prebuilt `spdhost` in the package root.

```
[1] Dump partitions (one name, several names, all, all_lite, or imei)
[2] Reboot into a mode
[3] Change loader files (shipped models, or your own paths)
[4] List partitions only
[5] Smoke test (safe checks, no writes)
[6] Flash images from the flash folder (Download/, or input/ in the package)
[7] Restore a backup folder
[8] Repartition from XML ('new' dumps the phone's own table first)
[9] Copy dumped images into the flash folder
[10] Extra (slot, hex mode, DANGEROUS unlock / verity / FRP)
[0] Quit
```

**On the first run the menu asks for the phone's chip first**, before it
prints anything else, and then for the loaders:

```
Phone setup. First: which chip is this phone? ...
[1] ums9230   FDL1 0x65000800
[2] sc9863a   FDL1 0x5000
[3] ums512    FDL1 0x5500
[4] ums312    FDL1 0x5500
[5] another chip, or type custom loader paths and addresses
[0] skip for now (menu [3] sets this later)
Chip (no default):
```

Neither question has a default: pressing Enter loads nothing. After `ums9230`
or `ums312`, `[1] universal` is offered for generic loaders (`fdl/ums9230/universal/`
or `fdl/ums312/universal/`). It is not offered for `sc9863a` or `ums512`, and it
still asks for `yes` before saving, because a wrong chip or address can brick
the phone. `[2]` picks a shipped brand/model of the chip you named, `[3]` takes
your own paths. Choosing **another chip** (`[5]`) lets you enter custom `FDL1`
and `FDL2` files/addresses plus an optional custom BootROM exec stub file and
hex address (saved as `EXEC_STUB=` and `EXEC_ADDR=` in `~/.spdhost-menu.conf`;
leave blank for plain BSL EXEC). Arbitrary custom `SOC=` values in the config
are preserved across launches. The prompt is skipped when a complete loader
config is already saved, when stdin is not a terminal (so a script or a piped
run is never blocked), and when `SPDHOST_ALLOW_DEFAULT_FDL=1` applies the
shipped `ums9230` `infinix` pair without asking.

`[3]` selects a chip and sets its FDL and exec addresses. The shipped pairs
cover `ums9230` (Infinix, Itel, Realme, Tecno, **universal** and the `alternatif`
models), `ums512` (Infinix, Realme), `ums312` (**universal**), and `sc9863a`
(Itel, Realme), each with its primary exec stub and hex-mode alternate (even
though `ums512` and `ums312` share the same stub address `0x3ee8`/`0x3f48`,
each chip resolves its own stub binary). The addresses are a function of the
chip, so the saved config is checked against itself on every launch: a config
whose loaders are one chip's and whose addresses are another's is refused with
both names. Stale addresses are repaired from the chip, and an empty `SOC`
beside a shipped loader path is filled in from the path rather than used as a
way around the check.

The dump folder is what `[1]` writes into and `[7]` restores from; the flash
folder is what `[6]` reads. `[9]` copies images from the dump folder into the
flash folder when the two are different folders.

The top of the dump folder holds **only** the partition images a flash can
write (`NAME.img`). Everything else goes into `meta/` inside it:
`SHA256SUMS`, `dump-manifest.txt`, `partition_list.txt`,
`partition_bytes.txt`, `partition_*.xml` / `partitions-*.xml`,
`sprdpart.bin`, `pgpt.bin`, `misc-slotinfo.img`, `[14]`'s
`*-slota.img` / `*-slotb.img`, every `*-before-*.img` backup (misc,
persist, frp, vbmeta), and unlock backups (`meta/unlock-<timestamp>/`). The flash pickers `[6]`/`[7]`/`[9]` list
only the top-level images. A dump made by an older build, with those files
at the top, still loads: readers look in `meta/` first, then fall back to the
top of the folder. To check a dump, from the dump folder:
`sha256sum -c meta/SHA256SUMS`.

**By default they are the same folder, and it is the phone's own Download
folder.** On Termux, after `termux-setup-storage` has been run and allowed:

```
/sdcard/Download        dumps land here (menu [1]); flashes read here (menu [6])
/sdcard/Download/meta   SHA256SUMS, dump-manifest.txt, partition_list.txt,
                        partition_<unixtime>.xml (every table read), and the
                        *-before-*.img backups
```

A dump is therefore immediately visible to a file manager or a browser
download, and the image you downloaded is already in the folder `[6]` flashes
from — there is nothing to move. Because one folder serves both directions,
`[9]` says so and does nothing rather than reporting an empty copy, `[6]`
never renames anything it finds there (a `boot.bin` is flashed as `boot`, the
file itself is untouched), and `[7]` will list any partition image you dropped
there to flash, which is expected.

The tool creates the folder on first run. Without storage permission it falls
back to `input/` and `backup/` inside the folder it was unzipped into — two
separate folders, where `[9]` still does the copying — and says which layout it
is using in the header. Extra `[15]` shows the folders in use and switches
between the two layouts. These settings control it, in order of precedence:

| Setting | Effect |
| --- | --- |
| `SPDHOST_INPUT_DIR` / `SPDHOST_DUMP_DIR` | names one folder outright; the layout below is ignored |
| `SPDHOST_STORAGE=auto\|shared\|package` | this run only; beats the saved config |
| `STORAGE=` in `~/.spdhost-menu.conf` | what `[15]` saves; `auto` means shared storage when it is visible, the package folders when it is not |
| `SPDHOST_SHARED_DIR=/some/dir` | the only shared path searched, under which `Download/` is created (used by the tests, and by anyone who wants the images somewhere else) |

When the two folders differ (the `package` layout, or an explicit
`SPDHOST_INPUT_DIR` / `SPDHOST_DUMP_DIR`), `[9]` copies the partition images
from the dump folder into the flash folder. It only adds files: an image
already there at the same size is left alone, and one of a different size is
reported and skipped rather than replaced, because the flash folder also holds
the images you actually meant to flash.

Dump `[1]` fetches the live table into `meta/partition_list.txt` in the dump folder,
prints it like the rooted menu's LIST PARTISI, then resolves what you type to
the closest name (`boot.img` or `boot` → `boot_a` when that slot exists) and
uses that row's size. Flash `[6]` reads the flash folder — `Download/`, or
`input/` beside `fdl/` in the package layout — and accepts `.img` or `.bin`;
name each file after the partition (`boot.img`, `vbmeta.img`). Restore `[7]`
offers to force the other slot (`write-parts-a` / `write-parts-b`). `[4]` only
refreshes the list.

After a flash, restore, repartition, slot change or dump, the menu runs the
ending the release menu does: system (`reset`), recovery, fastbootd, or
power off. That ending is a setting, not a per-run choice — Extra `[10]`
saves it to `~/.spdhost-menu.conf` alongside the loaders and `exec_addr`,
and it defaults to `reset`.

Extra:

```
[1] Factory reset (recovery wipe BCB; does not erase persist)
[2] Set active slot (a/b)
[3] Power off
[4] DANGEROUS: verity (vbmeta byte 0x7B)
[5] DANGEROUS: reset FRP (backup frp or persist, then erase it)
[6] Reboot recovery          [7] Reboot fastbootd
[8] DANGEROUS: unlock bootloader (erases splloader until the last step)
[9] Hex mode (exec_addr)     [10] Boot mode after flash / restore
[11] Read the chip UID (read-only)
[12] Check one partition's live size (read-only)
[13] DANGEROUS: erase one partition
[14] Build a slot a/b misc image from a dump (offline, no phone)
[15] Storage folders: shared storage (/sdcard) or the package
[16] Extract a PAC firmware (offline, no phone)
```

`[13]` refuses `persist`, `splloader` and `all` outright. `[14]` runs
`pack-slot` with no phone attached, writes `meta/<name>-slot<a|b>.img` and
records it in `meta/SHA256SUMS`.
`[16]` lists a `.pac`, verifies its CRCs and extracts it, all through the
built-in `unpac` — the release only ships `extrac.sh` plus an x86-64
`pacextractor`, which cannot run on the phone. The default output is
`INPUT_DIR/extract`. **It never deletes or replaces the folder you type:** a
folder that does not exist yet, or an empty one, receives the entries; any
other folder (the flash/dump folder itself, `~`, a folder with an earlier
extract) gets a new `pac-extract-<date>-<time>` subfolder and nothing already
in it is touched. A path that is a file is refused. The extract is staged in
a hidden folder beside the target and renamed into place, so a failed
extract leaves nothing behind. In CLI v2.0.0, `unpac check` exits non-zero on a
CRC mismatch (and `[16]` also checks the output text for older binaries).

Unlock `[8]` sends nothing until it can see `fdl2-cboot.bin` and a way to
obtain `spl-unlock.bin` (either beside `FDL1` or built on-device via `spdhost`'s
built-in `gen-spl-unlock`, requiring `cap=image-tools`). `fdl2-cboot.bin` is searched for next to the
loaders of the model you selected. Once a model is selected (`DEVICE` set),
that folder is the only place searched; no parent or working-directory fallback is used. Another model's
`fdl2-cboot.bin` must never be picked up: this file is written to `uboot` right
after `splloader` is erased, so the wrong phone's image is a brick. That is
why the lookup doesn't climb out of an `alternatif/<model>/` folder to the
brand-level copy.
`fdl2-cboot.bin` is a vendor blob (the model's own `fdl2-dl.bin` with some
`NOP`s patched into branches) and can't be derived from anything else in
the tree. One copy ships per chip and brand (`fdl/<chip>/<brand>/`) and per
ums9230 `alternatif/<model>/` (11 models, taken from the root release package
after checking that each model's `fdl1-dl.bin`/`fdl2-dl.bin` match ours byte for
byte). The `ums9230/universal` set ships no `fdl2-cboot.bin` (the vendor zip's
copy there was byte-identical to its `fdl2-dl.bin`), whereas `ums312/universal`
ships its own distinct `fdl2-cboot.bin`; as a safety guard, unlock still refuses
`DEVICE=universal` outright. Before unlocking, the menu prefers `uboot_<active
slot>.img` from the dump.
`spl-unlock.bin` is generated from
your own splloader dump. Each run stores a fresh backup in
`$DUMP_DIR/meta/unlock-<timestamp>/` (never reusing an earlier run). The unlock is several sessions: it reads splloader
as 256 KiB, erases only after that backup exists, and the last session loads
`parts` before writing splloader and the active uboot name back. A failed
erase skips the unlock loader and still writes that backup back.
Right after the backup session, before anything is erased, the menu checks
the table it just read and refuses the unlock (nothing erased or written) when
the table's size unit is unverified, when `fdl2-cboot.bin` is bigger than the
uboot row, or when the phone is **not A/B** (no `uboot_a`/`uboot_b`). Non-A/B
is refused for now because spd_dump writes uboot there through a temporary
repartition and also copies the image into `uboot_bak`, all while splloader
is erased, and a plain `uboot` write has not been proven on a real non-A/B
phone. The cboot image goes to `uboot` only (`write-part-plain`), and the
final restore reports the splloader write and the uboot write separately.
If neither signature pattern matches the dumped SPL, the unlock stops before
the erase. Experts only: `SPDHOST_UNLOCK_FORCE_UNPATCHED=1` continues with an
unpatched `spl-unlock.bin` (the stock SPL) — that is almost never useful.

Smoke test `[5]` is a safe, read-only check: `--self-test`, an environment
check (`termux-usb`, `termux-toast`/`termux-vibrate`), and — only if
`termux-usb -l` already lists a device — a short bounded `ping` probe plus a
second probe to confirm the interface was not left claimed. It never runs
`fdl`, a partition write, an erase or a reboot.

Menu sessions always pass `--timeout` (default 3000 ms, override with
`SPDHOST_TIMEOUT`) and `--verbose` when `SPDHOST_VERBOSE=1`. The CLI default
timeout stays 1000 ms. `SPDHOST_BIN=/abs/path/to/spdhost` makes the menu use
that binary for its own checks instead of resolving one the way
`scripts/spdhost-usb` does; it does not change which binary the wrapper
launches.
