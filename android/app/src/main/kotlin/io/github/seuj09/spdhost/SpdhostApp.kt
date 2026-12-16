package io.github.seuj09.spdhost

import android.app.Application
import io.github.seuj09.spdhost.dump.DumpRepo
import io.github.seuj09.spdhost.dump.ExportRepo
import io.github.seuj09.spdhost.engine.ArmController
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineController
import io.github.seuj09.spdhost.engine.PacRunner
import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.engine.SessionOptionsRepo
import io.github.seuj09.spdhost.loader.LoaderRepo
import io.github.seuj09.spdhost.usb.UsbBroker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pending session start awaiting the Android 13+ notification permission dialog (survives rotation). */
data class PendingEngineStart(val commands: List<String>, val frpPart: String?)

/** Process-wide holders: USB broker, core probe, loaders, dumps, exports, options, pac, armed action, and plans survive Activity recreation. */
open class SpdhostApp : Application() {
    lateinit var broker: UsbBroker
        private set

    /** Engine session state (P1-3); the session itself runs in EngineService. */
    val engine = EngineController()

    /** Arm-and-Wait BROM mode controller. */
    val arm = ArmController()

    /** Persisted multi-phone compatibility & session options (v1.0.0). */
    val options by lazy { SessionOptionsRepo(this) }

    /** Imported loader pack + BYO custom loaders + persisted selection. */
    val loaders by lazy { LoaderRepo(this) }

    /** Saved dump folders, saved table, images list, SHA-256 verification. */
    val dumps by lazy { DumpRepo(this) }

    /** SAF export with live progress and dataSync FGS wake protection. */
    val exports by lazy { ExportRepo(this) }

    /** Offline P2/V1.0 image/XML/batch staging and `spdhost plan` runner. */
    val plans by lazy { PlanRunner(this) }

    /** Offline `.pac` firmware inspector and extractor (`libspdhost.so unpac`). */
    val pac by lazy { PacRunner(this) }

    /** Survives Activity recreation while Android 13+ POST_NOTIFICATIONS dialog is visible. */
    @Volatile var pendingStart: PendingEngineStart? = null

    private val _core = MutableStateFlow<CoreProbe?>(null)
    val core: StateFlow<CoreProbe?> = _core.asStateFlow()
    @Volatile private var probing = false

    override fun onCreate() {
        super.onCreate()
        broker = UsbBroker(this).also { it.start() }
        probeCore()
        loaders.load()
        dumps.load()
        plans.pruneStaleStaging()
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
}
