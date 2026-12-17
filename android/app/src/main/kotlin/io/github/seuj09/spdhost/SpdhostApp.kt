package io.github.seuj09.spdhost

import android.app.Application
import android.content.Context
import io.github.seuj09.spdhost.dump.DumpRepo
import io.github.seuj09.spdhost.dump.ExportRepo
import io.github.seuj09.spdhost.engine.ArmController
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineController
import io.github.seuj09.spdhost.engine.PacRunner
import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.engine.SessionOptionsRepo
import io.github.seuj09.spdhost.engine.UnlockRepo
import io.github.seuj09.spdhost.loader.LoaderRepo
import io.github.seuj09.spdhost.ui.ThemeMode
import io.github.seuj09.spdhost.update.UpdateRepo
import io.github.seuj09.spdhost.usb.UsbBroker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pending session start awaiting the Android 13+ notification permission dialog (survives rotation). */
data class PendingEngineStart(val commands: List<String>, val frpPart: String?)

/** Process-wide holders: USB broker, core probe, loaders, dumps, exports, options, pac, updates, theme, armed action, and plans survive Activity recreation. */
open class SpdhostApp : Application() {
    lateinit var broker: UsbBroker
        private set

    /** Engine session state (P1-3); the session itself runs in EngineService. */
    val engine = EngineController()

    /** Arm-and-Wait BROM mode controller. */
    val arm = ArmController()

    /** Persisted multi-phone compatibility & session options (v1.0.0). */
    val options by lazy { SessionOptionsRepo(this) }

    /** Imported loader pack (offline pinned or online GitHub Release) + BYO custom loaders. */
    val loaders by lazy { LoaderRepo(this) }

    /** Saved dump folders, saved table, images list, SHA-256 verification. */
    val dumps by lazy { DumpRepo(this) }

    /** SAF export with live progress and dataSync FGS wake protection. */
    val exports by lazy { ExportRepo(this) }

    /** Offline P2/V1.0 image/XML/batch staging and `spdhost plan` runner. */
    val plans by lazy { PlanRunner(this) }

    /** Offline `.pac` firmware inspector and extractor (`libspdhost.so unpac`). */
    val pac by lazy { PacRunner(this) }

    /** Automatic GitHub Release update notifier + online FDL metadata checker (v1.1.0). */
    val updates by lazy { UpdateRepo(this) }

    /** Crash-safe Guided Bootloader Unlock & lock status state holder (v1.2.0). */
    val unlock by lazy { UnlockRepo(this) }

    /** Survives Activity recreation while Android 13+ POST_NOTIFICATIONS dialog is visible. */
    @Volatile var pendingStart: PendingEngineStart? = null

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    private val _themeMode = MutableStateFlow(ThemeMode.AMOLED)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _liquidGlass = MutableStateFlow(true)
    val liquidGlass: StateFlow<Boolean> = _liquidGlass.asStateFlow()

    private val _welcomeAccepted = MutableStateFlow(false)
    val welcomeAccepted: StateFlow<Boolean> = _welcomeAccepted.asStateFlow()

    private val _showChangelogOnStart = MutableStateFlow(false)
    val showChangelogOnStart: StateFlow<Boolean> = _showChangelogOnStart.asStateFlow()

    private val _changelogNeverShow = MutableStateFlow(false)
    val changelogNeverShow: StateFlow<Boolean> = _changelogNeverShow.asStateFlow()

    private val _core = MutableStateFlow<CoreProbe?>(null)
    val core: StateFlow<CoreProbe?> = _core.asStateFlow()
    @Volatile private var probing = false

    /** Overridden to false in Robolectric E8 tests so unit tests never touch the network. */
    open fun shouldAutoCheckUpdates(): Boolean = true

    /** Overridden in Robolectric E8 tests if needed. */
    open fun shouldSkipWelcomeGate(): Boolean = false

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
        _themeMode.value = mode
    }

    fun setLiquidGlass(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply()
        _liquidGlass.value = enabled
    }

    fun acceptWelcome() {
        prefs.edit()
            .putInt(KEY_WELCOME_ACCEPTED_VERSION, WELCOME_VERSION)
            .apply()
        _welcomeAccepted.value = true
        _showChangelogOnStart.value = false
    }

    fun dismissChangelog(neverShowAgain: Boolean = false) {
        if (neverShowAgain) {
            prefs.edit().putBoolean(KEY_CHANGELOG_NEVER_SHOW, true).apply()
            _changelogNeverShow.value = true
        }
        _showChangelogOnStart.value = false
    }

    fun setChangelogNeverShow(never: Boolean) {
        prefs.edit().putBoolean(KEY_CHANGELOG_NEVER_SHOW, never).apply()
        _changelogNeverShow.value = never
    }

    override fun onCreate() {
        super.onCreate()
        _themeMode.value = ThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, null))
        _liquidGlass.value = prefs.getBoolean(KEY_LIQUID_GLASS, true)
        val welcomed = shouldSkipWelcomeGate() ||
            prefs.getInt(KEY_WELCOME_ACCEPTED_VERSION, 0) >= WELCOME_VERSION
        _welcomeAccepted.value = welcomed
        val neverChangelog = prefs.getBoolean(KEY_CHANGELOG_NEVER_SHOW, false)
        _changelogNeverShow.value = neverChangelog
        _showChangelogOnStart.value = !shouldSkipWelcomeGate() && welcomed && !neverChangelog
        broker = UsbBroker(this).also { it.start() }
        probeCore()
        loaders.load()
        dumps.load()
        unlock.load()
        plans.pruneStaleStaging()
        if (shouldAutoCheckUpdates()) {
            updates.checkIfOnlineAndStale()
        }
    }

    /** Runs `libspdhost.so caps` off the main thread. */
    fun probeCore() {
        if (probing) return
        probing = true
        _core.value = null
        Thread {
            try {
                _core.value = CoreRunner.probeCaps(this)
            } finally {
                probing = false
            }
        }.apply { name = "core-caps"; isDaemon = true; start() }
    }

    companion object {
        const val WELCOME_VERSION = 1
        private const val PREFS_NAME = "spdhost_prefs"
        private const val KEY_THEME_MODE = "ui_theme_mode"
        private const val KEY_LIQUID_GLASS = "ui_liquid_glass"
        private const val KEY_WELCOME_ACCEPTED_VERSION = "welcome_accepted_version"
        private const val KEY_CHANGELOG_NEVER_SHOW = "changelog_never_show"
    }
}
