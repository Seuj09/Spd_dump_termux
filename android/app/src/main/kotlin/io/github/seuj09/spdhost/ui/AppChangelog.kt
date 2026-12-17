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
 * "Don't show again") and readable anytime from About -> Changelog.
 */
object AppChangelog {
    val releases: List<ChangelogRelease> = listOf(
        ChangelogRelease(
            versionName = "1.3.0",
            versionCode = 10300,
            title = "Dribbble Dark-Glass & Bento UI Remaster",
            entries = listOf(
                ChangelogEntry(ChangelogTag.UI, "Remastered Device, Flash, Dumps, and About with Bento action tiles, GlassIconTile headers, and a detached floating glass dock (still toggleable to flat AMOLED)."),
                ChangelogEntry(ChangelogTag.UI, "Reorganized the Flash tab into a clean 3-panel segmented hub (Flash, System, Danger) for instant access with less scrolling."),
                ChangelogEntry(ChangelogTag.NEW, "Added a 2-column Bento storage summary and one-tap Firmware .pac launcher to Dumps, plus a 2x2 Bento quick-link grid and hero card on About."),
                ChangelogEntry(ChangelogTag.UI, "Upgraded Plan Review, Custom Loaders, Delete Confirmation, and PAC Extractor modals to unified frosted glass cards, text fields, and buttons."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.2.1",
            versionCode = 10201,
            title = "Signed Release Updates & High-Contrast Glass UI",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Switched CI builds to a permanent release signing key so future updates install cleanly in-place without package conflicts."),
                ChangelogEntry(ChangelogTag.FIX, "Fixed the top-bar 'No USB' badge wrapping vertically into a tall oblong shape."),
                ChangelogEntry(ChangelogTag.UI, "Combined Welcome, Quick Tutorial, and Safety Warning into one cohesive first-install page."),
                ChangelogEntry(ChangelogTag.UI, "Boosted icon, chip, text field, and floating dock contrast across AMOLED, Dark, Light, and Liquid Glass themes."),
                ChangelogEntry(ChangelogTag.NEW, "Changelogs now show on app startup with a 'Don't show again' option (and can be toggled anytime in About)."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.2.0",
            versionCode = 10200,
            title = "Partition Fixes, Full Tool Parity & Liquid Glass",
            entries = listOf(
                ChangelogEntry(ChangelogTag.FIX, "Fixed 2-column partition table parsing so real device tables list every partition across Backup, Flash, FRP, and Dumps."),
                ChangelogEntry(ChangelogTag.FIX, "Kept the partition table remembered across new dump folders and unblocked Flash, FRP, and Repartition with an inline Read & Arm Table button."),
                ChangelogEntry(ChangelogTag.TOOLS, "Added always-visible Individual Backup + Full Partition Table sheet, Factory Reset (wipe BCB), live part-size, guarded erase-part, pack-slot, Smoke Test, and 6-step Guided Bootloader Unlock wizard."),
                ChangelogEntry(ChangelogTag.UI, "Rebuilt toggleable Liquid Glass, subtle animations, plain-English error messages, and searchable/saveable Logs."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.1.0",
            versionCode = 10100,
            title = "Online FDL Updater, Update Notifier & AMOLED UI",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Added automatic GitHub Release update checks and online SHA-256 verified FDL pack downloads."),
                ChangelogEntry(ChangelogTag.UI, "Added AMOLED dark theme, toggleable glass styling, and custom vector app icon."),
            ),
        ),
        ChangelogRelease(
            versionName = "1.0.0",
            versionCode = 10000,
            title = "Initial Rootless Android Release",
            entries = listOf(
                ChangelogEntry(ChangelogTag.NEW, "Rootless Unisoc BROM/FDL flashing and backup over USB OTG with Arm-and-Wait mode, PAC extractor, Custom Loaders, and --confirm-plan write safety."),
            ),
        ),
    )

    fun latest(): ChangelogRelease = releases.first()

    fun forVersionCode(code: Int): ChangelogRelease =
        releases.firstOrNull { it.versionCode == code } ?: latest()
}
