# spdhost

A small Unisoc/Spreadtrum download-mode client: one process, one USB device
per run, no GUI. It talks to a phone in BootROM or FDL over libusb bulk
transfers. On a phone (Termux, no root) the `spdhost-usb` wrapper takes the
descriptor from `termux-usb`; on a PC it opens the device node itself.

New here? Start with the [setup tutorial](TUTORIAL.md) and the [FAQ](FAQ.md)
(both are also inside the release zips, next to this README).

Prebuilt static binaries, libusb included, are on the
[spdhost-source](https://github.com/Seuj09/Spd_dump_termux/releases/tag/spdhost-source)
release:

- `spdhost-arm32` for `uname -m` of `armv7l` or `armv8l`
- `spdhost-arm64` for `aarch64`

Copy the one that matches the host phone. An arm64 binary will not start on
a 32-bit phone. The release zip's `spd_dump` is arm64 only; this tree
replaces it for a 32-bit host.

That release is the curated one. Builds made from each commit land as
pre-releases (`spdhost-exp-…`) on the [Releases
page](https://github.com/Seuj09/Spd_dump_termux/releases); see
[Cross-compiling](#cross-compiling-for-a-phone-optional).

```sh
uname -m
curl -L -o spdhost https://github.com/Seuj09/Spd_dump_termux/releases/download/spdhost-source/spdhost-arm64
chmod +x spdhost
./spdhost --self-test
cp spdhost "$PREFIX/bin/"
```

`spdhost-source-arm32-arm64.zip` on the same release has the source tree
(the C sources, `scripts/menu.sh`, the ums9230 Infinix loaders) for building
on the phone. The full TomKing `spd_dump` client is vendored separately
under [`spd_dump/`](spd_dump/) ([TERMUX.md](spd_dump/TERMUX.md)).

## Build

Build inside `no-root/`. This is not the rooted chroot: do not run these
commands in Ubuntu, and do not follow `root/setup.sh` for this binary.

One source tree builds for arm32 and arm64. `make` compiles for the phone
you are typing on and prints `spdhost: compiling for`. A binary built on a
64-bit phone, or on a PC, will not start on a 32-bit phone.

### Termux, no root

Install [Termux](https://f-droid.org/packages/com.termux/) and
[Termux:API](https://f-droid.org/packages/com.termux.api/) from F-Droid. The
Play Store Termux is an old build and will not work. Termux:API must be
**both** the app and the `termux-api` package, and the two must be signed by
the same key, which they are when both come from F-Droid. Without the app,
`termux-usb` cannot show the USB permission dialog or open the phone.

In Termux, not in a chroot:

```sh
pkg update
pkg install git clang make pkg-config libusb termux-api
termux-setup-storage
git clone https://github.com/Seuj09/Spd_dump_termux.git
cd Spd_dump_termux/no-root
make
./spdhost --self-test
cp spdhost scripts/spdhost-usb "$PREFIX/bin/"
```

`termux-setup-storage` asks for Android's storage permission. Allow it: that
is what lets the menu read images you put on `/sdcard` and write dumps there
(see the folders paragraph under [The menu](docs/menu-guide.md)). Skip it and the menu
still works, out of `input/` and `backup/` in this directory.

`$PREFIX` is already set by Termux (`/data/data/com.termux/files/usr`).
`command -v spdhost` and `command -v spdhost-usb` must both print a path
under `$PREFIX/bin/`. `clang` is the compiler, `libusb` is how the build
finds the USB library; in Termux `apt` and `pkg` are the same tool.
`./spdhost --self-test` prints `self-test ok` when the compile and the
framing check worked. It opens no USB and needs no phone.

### Linux PC

Debian/Ubuntu: `sudo apt install git build-essential pkg-config libusb-1.0-0-dev`
Fedora/RHEL: `sudo dnf install git gcc make pkgconf-pkg-config libusb1-devel`

Then `git clone`, `cd Spd_dump_termux/no-root`, `make`, `./spdhost --self-test`.
Leave the binary in that directory and run `./spdhost`; there is no
`spdhost-usb` step on a PC. The PC must be allowed to open the device node
(root, or a udev rule for vendor `1782`).

### Cross-compiling for a phone (optional)

```sh
pip install ziglang            # C compiler with bundled musl, no Android NDK
sudo apt install git make autoconf automake libtool qemu-user
make cross-arm32               # armv7l / armv8l Termux
make cross-arm64               # aarch64 Termux
make cross                     # both, plus one zip with both trees
```

Each writes static `spdhost` and `spd_dump` (no libc or libusb needed on the
phone) plus a zip under `dist/`. The script builds libusb 1.0.27 statically
with `-D__ANDROID__`; that define is required, otherwise `libusb_init`
cannot find usbfs on a phone and fails with `LIBUSB_ERROR_OTHER`. The build
machine only runs the emulated `--self-test` and argument error paths when
`qemu-arm`/`qemu-aarch64` is installed. **Test the result on the phone
before publishing it.**

CI does the same on every push to `main` or
`experiment/brom-hello-diagnostics` that touches `no-root/`, and on demand from
the Actions tab: `.github/workflows/build.yml` runs the test suite, then
`make cross`, then publishes both single-architecture zips and the combined one
as a pre-release tagged `spdhost-exp-<slug>-<short sha>`, with the commit and
the UTC build date in the description. It proves the binaries build and that
the emulated checks pass; it never runs them on a phone.

### Tests

`tests/*.sh`, one per area (`write-seq`, `gpt-seq`, `menu-dump`,
`dhtb-tools`, `pac-tools`, …). Each builds its own binary and needs no device.
Run `bash tests/<name>.sh` from `no-root/`; the whole set runs in CI.

Most of them drive `tests/mock_fdl2.c` through the real protocol, and the
device it pretends to be is set with environment variables:

| Knob | Effect |
|---|---|
| `MOCK_PTABLE` | unset → the device **refuses** a partition table (a bare ACK to `READ_PARTITION`); empty or `1` → its built-in four-row table; a filename → `name KiB` lines |
| `MOCK_GPT` | `1` → `user_partition` holds a standard GPT (header at LBA 1, 128 entries at LBA 2: `misc` 1 MiB, `boot_a` 8 MiB, `boot_b` 10 MiB, `userdata` 20 MiB, then zeroed entries); unset → pattern bytes, so the SPRD `READ_PARTITION` fallback is taken |
| `MOCK_SLOT` | `a` / `b` — what `misc`'s bootloader_control reports |
| `MOCK_LOG` | the frame log the tests compare (`SEQ <type> len=…`) |

`MOCK_PTABLE` must list `user_partition` for the GPT read to be answered at all,
and every row must be at least 1024 KiB or spd_dump's divisor heuristic rescales
the whole table. `tests/gpt-seq.sh` is the worked example.

## Safety

**Loaders and addresses must match the exact chip.** A wrong `fdl1-dl.bin`,
`fdl2-dl.bin` or load address can brick the phone. The pair shipped under
`fdl/ums9230/infinix/` is one example; treat it as untrusted until it
matches your device's PAC or known-good package.

Three levels of gate, in increasing order:

| Gate | Covers | Notes |
|---|---|---|
| typed `yes` (or `--yes`) | `write-part`, `w-force`, `write-files`, `write-parts*`, `repartition`, `set-active`, `reboot-*` | `--yes` is for CLI automation. A `repartition` whose diff moves rows before the last is not covered by it: it asks for the typed `dangerous`.  `reset` and `power-off` are sent with no second prompt, the same as spd_dump; the menu asks before it runs them |
| the word `dangerous` (or `--dangerous`) | `verity`, `frp-reset`, `danger-erase` | `--yes` is **not** enough; without a terminal they send nothing unless `--dangerous` is passed |
| `--confirm-token SHA256` | the misc write it is passed with | authorizes one misc write whose exact bytes hash to that value; a second misc write in the same session is refused |

`erase-part` refuses `persist`, `persist_a`, `persist_b`, `all`, `splloader`
and `splloader_bak` outright, even with `--yes` or `--dangerous`.
`danger-erase` is the only way to erase the persist/splloader names, and it
takes them one at a time.

`scripts/menu.sh` never passes `--yes` or `--dangerous`. It takes its own
typed confirm, shows the sha256 of the bytes it is about to write, and
passes `--confirm-token`; spdhost then writes misc only if the bytes it is
about to send hash to exactly that value, once per session.

Not every misc write goes through that token. A misc write that is part of a
larger confirmed batch — `misc.img` inside `write-files`/`write-parts`, or the
`reboot-recovery`/`reboot-fastboot` ending the release menu appends to a flash
or a dump — is covered by that batch's own typed `yes` instead, and spdhost asks
for it in the session, not through a token. Both gates are typed and per-session;
the token adds the exact-bytes check on top.

### Confirm-plan (for a caller with no terminal)

A caller that cannot type `yes` (the app) asks for a plan first and then runs
exactly that plan. There is no `--yes` in this path, and nothing about the
default changes: without `--confirm-plan` the CLI still asks on the terminal
(and still takes `--confirm-token` for misc). `scripts/menu.sh` does not use
confirm-plan.

```
spdhost plan exec_addr ... fdl ... fdl ... parts pt.txt write-part boot_a boot.img reset
# ...prints the plan, ending in plan-sha256=<64 hex>; show it, let the user agree, then:
spdhost --usb-fd N --confirm-plan <64 hex> exec_addr ... fdl ... fdl ... parts pt.txt write-part boot_a boot.img reset
```

**`spdhost plan ARGS`** opens no USB and writes nothing to a device. It walks
the same command line the run will get (options that only pick the device,
such as `--usb-fd`, `--vid/--pid`, `--timeout`, do not belong to the plan) and
prints one canonical text:

```
spdhost-plan 1
build_sha=...            core version: build_sha, build_dirty, protocol
nonce=<32 hex>           random, single use
issued-at=T / expires-at=T+600
opt ... / env ...        options and environment that change what is written
target chip=ums9230 exec=ADDR:SHA loader1=ADDR:SHA loader2=ADDR:SHA
table-sha256=...         sha256 of the partition table the last real `parts` saved
argc=N, arg K VALUE      the command line, indices from the first command
image arg=K path=P size=S sha256=H      every image, full-file sha256
step N argi=K class=yes|dangerous op=... part=... slot=... offset=... size=... data-sha256=... verb=...
gate=yes|dangerous       the highest class of any step
end
plan-sha256=<sha256 of every line above>
```

Values are `%XX`-escaped. A command line with several gated steps (a
`write-parts` folder, `repartition` then writes, `write-part` then
`reboot-recovery`) is one plan with one `gate=`; the run then passes each step
without asking again. The plan is stored as `pending/<plan-sha256>.plan` in the
state dir. A command that cannot be planned exactly (`wof`/`wov misc`, a
command line with no saved table) is refused with exit 1 and nothing stored.

**A/B names need their suffix.** A plan step names the slot it writes. On a
table where both `NAME_a` and `NAME_b` exist, an unsuffixed `NAME` (`boot`,
`vbmeta`, ...) would follow whichever slot is active when the run starts, so
`plan` refuses it (exit 1, nothing stored): pass `boot_a` or `boot_b`. The
same check runs again when `--confirm-plan` rebuilds the plan, so a pending
plan with an unsuffixed A/B name is refused before USB opens. The argument is
never rewritten to a twin. An unsuffixed name with no `_a`/`_b` pair (a
non-A/B phone, or only one twin) still plans as `slot=active`.

**`--confirm-plan SHA`** loads `pending/SHA.plan`, rebuilds the plan from this
command line, the files on disk and the saved table **before USB opens**, and
refuses (exit 1, no USB) on any difference, printing the first differing line.
Then, still before USB opens, it checks the plan's time (expired, or issued
more than 5 s in the future, is refused) and consumes the nonce: it creates
`used/<nonce>` with `O_CREAT|O_EXCL`, fsyncs it and the directory, and removes
the pending file. Consumption is not undone by failure, a crash or Ctrl-C: a
plan runs at most once, in this or any other process, and of two processes
racing one plan exactly one gets past this point. It cannot be combined with
`--yes`, `--dangerous`, `--confirm-token`, `--dry-run` or `plan` (exit 2).

During the run every gate (`yes`, `dangerous`, the misc token, the userdata
read confirm) is answered from the plan instead of the terminal: only a step
the plan lists, at the same command, with the same class and verb, and, for
misc, the same bytes, passes, and each step passes once. Anything else is
refused, never prompted. The live partition table is hashed at the first gate
and must equal the plan's `table-sha256` (so `parts` comes before the first
gated command). The device's own hard refusals (`erase-part persist`, size
checks, the `frp`/`persist` rule, ...) still apply.

**Images.** At execute start each image is copied into
`staging/<nonce>/` while being hashed, and the write reads the copy. When there
is not room for the copy plus 64 MiB, the original file is kept open instead
and hashed as it is sent; if that running hash does not match the plan after
the last chunk, spdhost stops before anything else is sent (no reset, no
`end_session`), reports the partition as suspect and leaves any backup it
made alone. `SPDHOST_PLAN_STAGE=copy|stream` forces one mode. Staging is
removed at exit, and stale staging and expired pending plans are pruned when
the next plan or run starts. After writing `misc`, `vbmeta*`, `boot*`, `frp`
or `persist` (up to 64 MiB), spdhost reads the partition back and compares
the sha256.

**State dir.** `SPDHOST_STATE_DIR` if set, else `$XDG_STATE_HOME/spdhost`,
else `$HOME/.local/state/spdhost`; on Termux that is
`/data/data/com.termux/files/home/.local/state/spdhost`. The app sets
`SPDHOST_STATE_DIR` to a folder in its private files. It is created mode
0700 with `pending/`, `used/` and `staging/`; a state dir that is not owned
by the user or is group/world-writable is refused. `table-last` (0600) is
rewritten after every successful real `parts` (`--dry-run` never touches it).

`SPDHOST_PLAN_TTL=S` (1..600) shortens the 10-minute expiry and
`SPDHOST_PLAN_NOW=T` sets `issued-at`; both are read by `plan` only, for
tests, and neither can make a plan last longer.

## Quick Install (Termux, no root)

Run the installer script to auto-detect `arm64` (`aarch64`) vs `arm32` (`armv7l`/`armv8l`),
fetch the matching prebuilt static zip, verify its SHA-256, and unpack into `~/spdhost-<arch>`:

```sh
curl -fsSL https://raw.githubusercontent.com/Seuj09/Spd_dump_termux/main/no-root/scripts/install-termux.sh | bash
```

Pass `--tag <release-tag>` to pin a specific release, or `--help` to inspect options.
See [TUTORIAL.md](TUTORIAL.md) for the step-by-step first-time setup and plug-in order.

## Dump Folder Layout & PAC Extract Safety

- The top of the dump folder holds **only** the partition images a flash can
  read (`*.img`). Metadata (`SHA256SUMS`, `dump-manifest.txt`, `partition_list.txt`,
  `partition_bytes.txt`, `misc-slotinfo.img`, safety backups `*-before-*.img`, and
  unlock backups `unlock-<timestamp>/`) lands under `meta/` (`DIR/meta/dump-manifest.txt`).
- To verify a dump, run from the dump folder (names in `meta/SHA256SUMS` are relative to it):

```sh
cd /sdcard/Download && sha256sum -c meta/SHA256SUMS
```

- PAC extraction (`unpac` / menu `[16]`) never deletes or replaces the folder you type:
  a non-empty folder gets a new timestamped subfolder, and a failed extract removes
  only its own staging directory.

## Documentation Index

| Document | Covers |
|---|---|
| [TUTORIAL.md](TUTORIAL.md) | Step-by-step Termux setup, plug-in order, and first dump |
| [FAQ.md](FAQ.md) | Common questions, dump folder location, and USB fixes |
| [docs/cli-reference.md](docs/cli-reference.md) | All CLI commands, `--confirm-plan`, `ops`, `--events`, `loaders`, `unpac`, BCB images, and command order |
| [docs/menu-guide.md](docs/menu-guide.md) | Interactive `scripts/menu.sh` walkthrough (dump, flash, restore, repartition, unlock, verity, FRP) |
| [docs/usb-troubleshooting.md](docs/usb-troubleshooting.md) | BootROM hello tuning, USB diagnostics, and where `spdhost` differs from `spd_dump` |
| [spd_dump/TERMUX.md](spd_dump/TERMUX.md) | Vendored TomKing `spd_dump` Termux build and `spd_dump-usb` usage |
