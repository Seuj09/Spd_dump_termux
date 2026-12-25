// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import io.github.seuj09.spdhost.dump.DumpRepo
import io.github.seuj09.spdhost.dump.ExportRepo
import io.github.seuj09.spdhost.engine.ArmController
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineController
import io.github.seuj09.spdhost.engine.PacRunner
import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.SessionOptionsRepo
import io.github.seuj09.spdhost.engine.TransportMode
import io.github.seuj09.spdhost.engine.UnlockRepo
import io.github.seuj09.spdhost.loader.LoaderRepo
import io.github.seuj09.spdhost.ui.GlassIntensity
import io.github.seuj09.spdhost.ui.ThemeCanvas
import io.github.seuj09.spdhost.ui.ThemeMode
import io.github.seuj09.spdhost.ui.UiAppearance
import io.github.seuj09.spdhost.update.UpdateRepo
import io.github.seuj09.spdhost.usb.RootController
import io.github.seuj09.spdhost.usb.ShizukuController
import io.github.seuj09.spdhost.usb.ShizukuGrantResult
import io.github.seuj09.spdhost.usb.UsbBroker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pending session start awaiting the Android 13+ notification permission dialog (survives rotation). */
data class PendingEngineStart(
    val commands: List<String>,
    val frpPart: String?,
    val transport: TransportMode = TransportMode.NO_ROOT,
    val rootWaitSec: Int = SessionOptions.DEFAULT_ROOT_WAIT_SEC,
)

/** Process-wide holders: USB broker, core probe, loaders, dumps, exports, options, pac, updates, theme, armed action, and plans survive Activity recreation. */
open class SpdhostApp : Application() {
    lateinit var broker: UsbBroker
        private set

    /** Opt-in Root Direct USB probe & `/dev/bus/usb` scanner (never auto-probed on startup). */
    val root by lazy { RootController(this) }

    /** Opt-in Shizuku zero-popup UsbManager auto-grant bridge (never initialized in default No-Root mode). */
    val shizuku by lazy { ShizukuController(this) }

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

    private val _appearance = MutableStateFlow(UiAppearance.Default)
    val appearance: StateFlow<UiAppearance> = _appearance.asStateFlow()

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

    fun setAppearance(value: UiAppearance) {
        UiAppearance.saveTo(prefs, value)
        _appearance.value = value
        _themeMode.value = value.toLegacyThemeMode()
        _liquidGlass.value = value.isGlassEnabled
    }

    fun resetAppearance() = setAppearance(UiAppearance.Default)

    fun setThemeMode(mode: ThemeMode) {
        val canvas = when (mode) {
            ThemeMode.AMOLED -> ThemeCanvas.AMOLED
            ThemeMode.DARK -> ThemeCanvas.SLATE_DARK
            ThemeMode.LIGHT -> ThemeCanvas.LIGHT
            ThemeMode.SYSTEM -> ThemeCanvas.SYSTEM
        }
        setAppearance(_appearance.value.copy(canvas = canvas))
    }

    fun setLiquidGlass(enabled: Boolean) {
        val cur = _appearance.value
        val nextIntensity = when {
            !enabled -> GlassIntensity.OFF
            cur.glassIntensity == GlassIntensity.OFF -> GlassIntensity.BALANCED
            else -> cur.glassIntensity
        }
        setAppearance(cur.copy(glassIntensity = nextIntensity))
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
        val loadedAppearance = UiAppearance.loadFrom(prefs)
        _appearance.value = loadedAppearance
        _themeMode.value = loadedAppearance.toLegacyThemeMode()
        _liquidGlass.value = loadedAppearance.isGlassEnabled
        val welcomed = shouldSkipWelcomeGate() ||
            prefs.getInt(KEY_WELCOME_ACCEPTED_VERSION, 0) >= WELCOME_VERSION
        _welcomeAccepted.value = welcomed
        val neverChangelog = prefs.getBoolean(KEY_CHANGELOG_NEVER_SHOW, false)
        _changelogNeverShow.value = neverChangelog
        _showChangelogOnStart.value = !shouldSkipWelcomeGate() && welcomed && !neverChangelog
        if (options.state.value.transportMode == TransportMode.SHIZUKU) {
            shizuku.refreshStatus()
        }
        broker = UsbBroker(
            context = this,
            tryAutoGrant = { dev ->
                if (options.state.value.transportMode == TransportMode.SHIZUKU) {
                    val usbManager = getSystemService(Context.USB_SERVICE) as? UsbManager
                    usbManager != null &&
                        shizuku.grantUsbPermission(dev, usbManager) is ShizukuGrantResult.Granted
                } else {
                    false
                }
            },
        ).also { it.start() }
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
        private const val KEY_WELCOME_ACCEPTED_VERSION = "welcome_accepted_version"
        private const val KEY_CHANGELOG_NEVER_SHOW = "changelog_never_show"
    }
}
