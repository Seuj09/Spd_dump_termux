package io.github.seuj09.spdhost.ui

enum class ChangelogTag(val label: String) {
    FIX("Fix"),
    NEW("New"),
    UI("UI"),
    TOOLS("Tools"),
}

data class ChangelogEntry(
    val tag: ChangelogTag,
    val text: String,
)

/** One released app version's user-facing changelog. */
data class ChangelogRelease(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val entries: List<ChangelogEntry>,
) {
    val items: List<String> get() = entries.map { it.text }
}

/**
 * Local in-app changelog history shown on startup (until the user selects
 * "Don't show on startup again") and readable anytime from Settings -> Changelog.
 */
object AppChangelog {
    val releases: List<ChangelogRelease> = listOf(
        ChangelogRelease(
            versionName = "2.2.2",
            versionCode = 20202,
            title = "Shizuku Zero-Popup USB, Root Flash Fix & UI Polish",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Added Shizuku as a 3rd USB transport mode (No-Root | Shizuku | Root USB) to auto-grant Android USB permission dialogs via Shizuku with automatic fallback to the standard prompt."),
                ChangelogEntry(ChangelogTag.FIX, "Fixed Root USB plan confirmation failing when uid 0 verified app-owned state directories, restoring Root flashing, erases, slot switches, and unlock writes."),
                ChangelogEntry(ChangelogTag.UI, "Fixed dark-on-dark banner text contrast on dark themes, wrapped Logs filter chips cleanly on narrow screens, and tuned the 3-way transport selector and Shizuku health diagnostics."),
                ChangelogEntry(ChangelogTag.TOOLS, "Unified app and CLI versioning to v2.2.2 with a deterministic NDK native build script for F-Droid reproducible builds."),
            ),
        ),
        ChangelogRelease(
            versionName = "2.0.1",
            versionCode = 20001,
            title = "USB Handshake Fixes, Magisk v31.1 & FOSS Packaging",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Refreshed UsbDeviceConnection immediately before every No-Root session and auto-armed plans if the phone left BROM during review, fixing LIBUSB_ERROR_IO on flash."),
                ChangelogEntry(ChangelogTag.FIX, "Added automatic USB socket REACQ recovery on stale initial handles, soft-retry on post-FDL1 bulk OUT timeouts, and full 15s (100s sparse) timeouts for writes and erases in both Root and No-Root modes."),
                ChangelogEntry(ChangelogTag.FIX, "Updated Root probe for Magisk v31.1+ / Android 15 using su --mount-master (with su -c fallback), added pkg/app uid display in Expert Diagnostics, and clear pre-authorization guidance."),
                ChangelogEntry(ChangelogTag.TOOLS, "Enabled reproducible APK packaging (dependenciesInfo omitted) and Fastlane store metadata for IzzyOnDroid and F-Droid distribution."),
            ),
        ),
        ChangelogRelease(
            versionName = "2.0.0",
            versionCode = 20000,
            title = "Unified Root + No-Root USB & Hardware Diagnostics",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Added opt-in Root Direct USB mode (Magisk, KernelSU, APatch) alongside default No-Root OTG with instant --wait BROM catch and zero USB permission popups."),
                ChangelogEntry(ChangelogTag.NEW, "Added Expert Diagnostics sheet for su/SELinux health, live /dev/bus/usb inspection, NAND ID probe, Diag auto-kick, and reconnect stage checks."),
                ChangelogEntry(ChangelogTag.TOOLS, "Added post-flash Recovery/Fastboot endings, opt-in rawdata fast flash, guarded SHA-256 verified misc backup restore, and live active A/B slot & ETA indicators."),
                ChangelogEntry(ChangelogTag.FIX, "Added direct SAF export for extracted .pac folders, exported partition XMLs, and packed misc slot images on Android 11+."),
                ChangelogEntry(ChangelogTag.FIX, "Fixed SPRD4 single-loader handshakes, NAND/UBI partition reads, and batched live progress updates to prevent UI stutter during fast transfers."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.4.0",
            versionCode = 10400,
            title = "Core Reliability Fixes & Appearance Studio",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Fixed rawdata flashing timeouts, A/B FRP detection on small partitions, offline pack-slot misc builds, and SAF SHA256SUMS export."),
                ChangelogEntry(ChangelogTag.FIX, "Hardened Bootloader Unlock with preflight checks, fail-closed restore tracking, and chip exec_addr stub support on Step 5."),
                ChangelogEntry(ChangelogTag.FIX, "Hardened USB reconnect recovery, EngineService stop/startup races, all-digit partition name validation, and 16-partition dump limits."),
                ChangelogEntry(ChangelogTag.NEW, "Added a dedicated Settings tab and live-preview Appearance Studio with canvas themes, custom HEX accents, Material You, glass intensity, corner style, density, motion, and haptics."),
                ChangelogEntry(ChangelogTag.UI, "Fixed dialog rotation loss, log filter/export mismatches, narrow-screen button clipping, and simplified copy across every screen."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.3.0",
            versionCode = 10300,
            title = "Redesigned Layout & Segmented Flash Hub",
            entries = listOf(
                ChangelogEntry(ChangelogTag.UI, "Rebuilt Device, Flash, and Dumps with compact action tiles, unified status cards, and a floating bottom navigation bar."),
                ChangelogEntry(ChangelogTag.UI, "Split the Flash tab into Flash, System, and Danger panels to cut down vertical scrolling."),
                ChangelogEntry(ChangelogTag.NEW, "Added a storage summary tile and direct .pac extractor launcher on the Dumps tab."),
                ChangelogEntry(ChangelogTag.UI, "Unified modal dialogs for Plan Review, Custom Loaders, Delete Confirmation, and PAC Extraction."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.2.1",
            versionCode = 10201,
            title = "Signed Updates & High-Contrast Controls",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Switched CI builds to a permanent release signing key so updates install in-place without uninstalling."),
                ChangelogEntry(ChangelogTag.FIX, "Fixed the top-bar 'No USB' badge wrapping vertically on narrow screens."),
                ChangelogEntry(ChangelogTag.UI, "Combined Welcome, Quick Start, and Safety Warning into a single first-run screen."),
                ChangelogEntry(ChangelogTag.UI, "Raised contrast on icons, chips, text fields, and bottom navigation across all themes."),
                ChangelogEntry(ChangelogTag.NEW, "Added a startup changelog dialog with a 'Don't show on startup again' option."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.2.0",
            versionCode = 10200,
            title = "Partition Table Fixes & Full Tool Parity",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Fixed 2-column partition table parsing so every device partition shows up across Backup, Flash, FRP, and Dumps."),
                ChangelogEntry(ChangelogTag.FIX, "Kept the saved partition table across new dump folders and added an inline Read & Arm Table action."),
                ChangelogEntry(ChangelogTag.TOOLS, "Added Individual Backup, full Partition Table sheet, Factory Reset (wipe BCB), live part-size, guarded erase-part, pack-slot, Smoke Test, and the 6-step Bootloader Unlock wizard."),
                ChangelogEntry(ChangelogTag.UI, "Added plain-English error messages and searchable, saveable Session & USB logs."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.1.0",
            versionCode = 10100,
            title = "Online FDL Updater & AMOLED Theme",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Added GitHub Release update checks and SHA-256 verified online FDL pack downloads."),
                ChangelogEntry(ChangelogTag.UI, "Added true-black AMOLED theme, toggleable glass surfaces, and a vector app icon."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.0.0",
            versionCode = 10000,
            title = "Initial Rootless Android Release",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Rootless Unisoc BROM/FDL flashing and backup over USB OTG with Arm-and-Wait mode, PAC extractor, Custom Loaders, and plan-verified writes."),
            ),
        ),
    )

    fun latest(): ChangelogRelease = releases.first()

    fun forVersionCode(code: Int): ChangelogRelease =
        releases.firstOrNull { it.versionCode == code } ?: latest()
}
