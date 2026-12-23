# Packaging & Distribution Recipes

This directory holds ready-to-submit recipes and configs for distributing **spdhost** through trusted open-source channels.

---

## 1. IzzyOnDroid (GitHub Release + Fastlane Metadata)

IzzyOnDroid distributes your **official signed GitHub Release APK** directly and pulls store listing metadata + icon from `fastlane/metadata/android/en-US/` **at the release tag**.

> **Note:** Release tag `v2.2.1` (`App v2.0.1`) and later include `fastlane/metadata/android/en-US/images/icon.png` so IzzyOnDroid's parser picks up the icon and descriptions automatically.

Open a new issue at https://codeberg.org/IzzyOnDroid/repo/issues (choose the **App Inclusion Request** template, or go directly to https://codeberg.org/IzzyOnDroid/repo/issues/new once logged into Codeberg) with:

```markdown
- **App Name:** spdhost
- **Package ID:** `io.github.seuj09.spdhost`
- **Source Code:** https://github.com/Seuj09/Spd_dump_termux
- **Releases:** https://github.com/Seuj09/Spd_dump_termux/releases
- **License:** GPL-3.0-or-later
- **APK Filter:** `spdhost-app-.*-release\.apk$`
- **Categories:** System
- **Description:** Unisoc / Spreadtrum BROM dump, flash & recovery utility (Root & No-Root) over USB OTG.
- **Anti-Features:** None (zero ads, zero telemetry, no proprietary SDKs, no vendor `.bin` blobs bundled in the APK).
- **Reproducible / DependenciesInfo:** `dependenciesInfo { includeInApk = false; includeInBundle = false }` is enabled in `android/app/build.gradle.kts`.
- **Fastlane Metadata:** Present in `fastlane/metadata/android/en-US/` (including `images/icon.png` and `changelogs/`).
- **Signing Key SHA-256:** `60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE`
```

---

## 2. Termux User Repository (TUR)

Recipe: [`termux-tur/spdhost/build.sh`](termux-tur/spdhost/build.sh)

```sh
git clone https://github.com/<your-user>/tur.git
cd tur
mkdir -p tur/spdhost
cp /path/to/Spd_dump_termux/packaging/termux-tur/spdhost/build.sh tur/spdhost/build.sh
git checkout -b add-spdhost
git add tur/spdhost/build.sh
git commit -m "spdhost: add package (2.2.0)"
git push -u origin add-spdhost
```

Then open a PR against `termux-user-repository/tur`. Update `TERMUX_PKG_VERSION` and `TERMUX_PKG_SHA256` on new releases (or let TUR's auto-updater pick up new `v*` tags).

---

## 3. F-Droid (`fdroiddata`)

Recipe: [`fdroid/io.github.seuj09.spdhost.yml`](fdroid/io.github.seuj09.spdhost.yml)

```sh
git clone https://gitlab.com/<your-user>/fdroiddata.git
cd fdroiddata
cp /path/to/Spd_dump_termux/packaging/fdroid/io.github.seuj09.spdhost.yml metadata/io.github.seuj09.spdhost.yml
# Validate locally if fdroidserver is installed:
#   fdroid readmeta && fdroid rewritemeta io.github.seuj09.spdhost
git checkout -b add-spdhost
git add metadata/io.github.seuj09.spdhost.yml
git commit -m "New App: io.github.seuj09.spdhost"
git push -u origin add-spdhost
```

Then open a Merge Request on `https://gitlab.com/fdroid/fdroiddata`. Note: `prebuild` builds the static `libspdhost.so` native cores via `make -C no-root cross` (requires `zig` + `autoconf`/`libtool` in F-Droid's `srclibs`/build deps or reproducible-build verification).

---

## 4. Obtainium

Import [`obtainium/spdhost.json`](obtainium/spdhost.json) directly inside Obtainium (**Add App -> Import Obtainium JSON**), or paste `https://github.com/Seuj09/Spd_dump_termux` with APK filter regex `spdhost-app-.*-release\.apk$`.
