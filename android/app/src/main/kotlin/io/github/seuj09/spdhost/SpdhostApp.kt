package io.github.seuj09.spdhost

import android.app.Application
import io.github.seuj09.spdhost.dump.DumpRepo
import io.github.seuj09.spdhost.dump.ExportRepo
import io.github.seuj09.spdhost.engine.ArmController
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineController
import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.loader.LoaderRepo
import io.github.seuj09.spdhost.usb.UsbBroker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide holders: USB broker, core probe, loaders, dumps, exports, armed action, and P2 plans survive Activity recreation. */
open class SpdhostApp : Application() {
    lateinit var broker: UsbBroker
        private set

    /** Engine session state (P1-3); the session itself runs in EngineService. */
    val engine = EngineController()

    /** Arm-and-Wait BROM mode controller. */
    val arm = ArmController()

    /** Imported loader pack + persisted picked model (P1-4). */
    val loaders by lazy { LoaderRepo(this) }

    /** Saved dump folders, saved table, images list (P1-5 + browser). */
    val dumps by lazy { DumpRepo(this) }

    /** SAF export with live progress and FGS wake protection (P1-6). */
    val exports by lazy { ExportRepo(this) }

    /** Offline P2 image/XML staging and `spdhost plan` runner. */
    val plans by lazy { PlanRunner(this) }

    private val _core = MutableStateFlow<CoreProbe?>(null)
    val core: StateFlow<CoreProbe?> = _core.asStateFlow()
    @Volatile private var probing = false

    override fun onCreate() {
        super.onCreate()
        broker = UsbBroker(this).also { it.start() }
        probeCore()
        loaders.load()
        dumps.load()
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
