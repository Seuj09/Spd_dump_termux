package io.github.seuj09.spdhost.ui

/** One released app version's user-facing changelog. */
data class ChangelogRelease(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val items: List<String>,
)

/**
 * Local in-app changelog history shown once automatically after upgrading to a
 * newer version, and readable anytime from About -> Changelog.
 */
object AppChangelog {
    val releases: List<ChangelogRelease> = listOf(
        ChangelogRelease(
            versionName = "1.2.0",
            versionCode = 10200,
            title = "Fixes, Full Tool Parity & Real Liquid Glass",
            items = listOf(
                "Fixed partition table parsing so real phone tables list every partition cleanly across Backup, Flash, FRP, and Dumps.",
                "Partition table now stays remembered when creating new dump folders.",
                "Individual partition backup is always available — type names directly or pick from the searchable full partition table.",
                "Unblocked Flash, FRP Reset, and Repartition with an inline Read & Arm Table button, filename auto-fill, XML export + preview, Factory Reset (wipe BCB), live partition size probe, guarded erase, pack-slot, and a 5-step Guided Bootloader Unlock wizard.",
                "Rebuilt toggleable Liquid Glass across every bar, card, button, chip, input, and sheet with live Android 12+ modal blur and smooth transitions.",
                "Replaced the onboarding wall with a compact frosted Welcome + 3-step quick guide modal, added once-per-update changelogs, clearer network/session messages, and upgraded Logs with filters, search, and file saving.",
            ),
        ),
        ChangelogRelease(
            versionName = "1.1.0",
            versionCode = 10100,
            title = "Online FDL Updater, Update Notifier & AMOLED UI",
            items = listOf(
                "Added automatic GitHub Release update checks and online FDL pack downloads verified against SHA-256 checksums.",
                "Added pure AMOLED dark theme, toggleable glass styling, and custom vector app icon.",
                "Added first-launch safety notice.",
            ),
        ),
        ChangelogRelease(
            versionName = "1.0.0",
            versionCode = 10000,
            title = "Initial Rootless Android Release",
            items = listOf(
                "Rootless Unisoc BROM/FDL flashing and backup over USB OTG using libspdhost.so.",
                "Arm-and-Wait connect mode, verified FDL loader packs + Custom BYO Loaders, PAC extractor, and --confirm-plan write safety.",
            ),
        ),
    )

    fun latest(): ChangelogRelease = releases.first()

    fun forVersionCode(code: Int): ChangelogRelease =
        releases.firstOrNull { it.versionCode == code } ?: latest()
}
