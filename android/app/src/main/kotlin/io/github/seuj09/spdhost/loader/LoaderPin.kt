package io.github.seuj09.spdhost.loader

/**
 * The loader pack this APK accepts (plan Decision 6: CI `fdl-pack-<sha7>.zip`,
 * sha-pinned in the APK). Two pins, both checked on import:
 *  - [PACK_SHA256]: sha256 of the deterministic zip `scripts/fdl-pack.sh`
 *    builds (same tree => same bytes, whatever the sha7 in its name);
 *  - [INDEX_SHA256]: sha256 of the `fdl/index` inside it. The index lists the
 *    sha256 of every loader, so this pins every file too.
 * LoaderPinTest recomputes both from no-root/fdl, so an fdl/ change that does
 * not bump these fails the build. No loader is bundled in the APK.
 */
object LoaderPin {
    const val PACK_SHA256 = "24101d878d9314f2abecbc403b628fe8e5c515c2895bda9e6b197c11a35ce142"
    const val INDEX_SHA256 = "c894c46a9e373d003096931cf514f9fe13cf07757af82fdf95be168e746c7bc4"
}
