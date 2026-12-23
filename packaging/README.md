# Packaging & Distribution Recipes

This directory holds ready-to-submit recipes and configs for distributing **spdhost** through trusted open-source channels.

> **Note:** IzzyOnDroid / Codeberg are intentionally skipped due to their policies banning repositories/apps built with generative AI assistance.

---

## 1. Obtainium

Users can add **spdhost** directly via:
- The one-tap Obtainium badge in the root [`README.md`](../README.md) (uses self-hosted [`obtainium/badge_obtainium.png`](obtainium/badge_obtainium.png)).
- Direct JSON import: [`obtainium/spdhost.json`](obtainium/spdhost.json) (**Add App -> Import Obtainium JSON**), or paste `https://github.com/Seuj09/Spd_dump_termux` with APK filter regex `spdhost-app-.*-release\.apk$`.

Note on the crowdsourced directory (`ImranR98/apps.obtainium.imranr.dev`): its `APP_CRITERIA.md` requires at least **100 GitHub stars** and **8 months** of repository age before submitting a listing PR. `spdhost` clears the age threshold (~11 months old) and is currently at 5 stars — submit there once it reaches 100 stars.

---

## 2. Termux User Repository (TUR)

Recipe: [`termux-tur/spdhost/build.sh`](termux-tur/spdhost/build.sh)

- **Upstream PR:** https://github.com/termux-user-repository/tur/pull/3379

Update `TERMUX_PKG_VERSION` and `TERMUX_PKG_SHA256` on new releases (or let TUR's auto-updater pick up new `v*` tags).

---

## 3. F-Droid (`fdroiddata`)

Recipe: [`fdroid/io.github.seuj09.spdhost.yml`](fdroid/io.github.seuj09.spdhost.yml)

- **Upstream MR:** https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63801

The recipe builds `libspdhost.so` (`arm64-v8a` + `armeabi-v7a`) **100% offline** from source inside F-Droid's isolated build VM using:
- `srclibs: libusb@v1.0.27` (no network download during build)
- `ndk: r26c` (Android NDK clang toolchain, PIE static-libusb binaries)
- `rm:` removing `android/app/src/test/resources/e2`, `no-root/fdl`, and `no-root/misc` before F-Droid's binary scanner runs
- `build:` compiling `libusb-1.0.a` and `libspdhost.so` for both ABIs before `gradle:` runs

To submit the Merge Request on GitLab:

```sh
git clone https://gitlab.com/<your-user>/fdroiddata.git
cd fdroiddata
cp /path/to/Spd_dump_termux/packaging/fdroid/io.github.seuj09.spdhost.yml metadata/io.github.seuj09.spdhost.yml
# Validate locally if fdroidserver is installed:
#   fdroid readmeta && fdroid lint io.github.seuj09.spdhost
git checkout -b add-spdhost
git add metadata/io.github.seuj09.spdhost.yml
git commit -m "New App: io.github.seuj09.spdhost"
git push -u origin add-spdhost
```

Then open a Merge Request on `https://gitlab.com/fdroid/fdroiddata`.
