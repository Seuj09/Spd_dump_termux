package io.github.seuj09.spdhost.engine

import android.content.Context
import android.os.Process as AndroidProcess
import io.github.seuj09.spdhost.BuildConfig
import java.io.File

/** A running core child as EngineService sees it (EngineSession in the app). */
interface EngineChild {
    fun start()
    /** SIGINT, then destroy (EngineSession.stop). */
    fun stop()
}

/**
 * How EngineService gates and spawns the core child. The app uses [Default]
 * (caps probe of the packaged core + [EngineSession]); the E8 Robolectric
 * tests inject a fake child so the service lifecycle (foreground, USB pin and
 * release on child exit, stop) runs with no native core (#40 soft note 2).
 */
interface EngineLauncher {
    /** Blocking, off the main thread. Null = allowed; else why refused. */
    fun gateRefusal(ctx: Context): String?

    fun create(
        ctx: Context,
        usbFd: Int,
        commands: List<String>,
        onLog: (String) -> Unit,
        onEvent: (EngineEvent) -> Unit,
        onExit: (Int?) -> Unit,
    ): EngineChild

    /** Extended factory supporting post-FDL REACQ and validated P2 FRP partition choice. */
    fun createSession(
        ctx: Context,
        usbFd: Int,
        commands: List<String>,
        onLog: (String) -> Unit,
        onEvent: (EngineEvent) -> Unit,
        onExit: (Int?) -> Unit,
        onReacquire: ((Int) -> Int)? = null,
        frpPart: String? = null,
    ): EngineChild = create(ctx, usbFd, commands, onLog, onEvent, onExit)

    /** Root Direct USB factory (`su -c` + `/dev/bus/usb` + `--wait <waitSec>`). */
    fun createRootSession(
        ctx: Context,
        commands: List<String>,
        waitSec: Int,
        onLog: (String) -> Unit,
        onEvent: (EngineEvent) -> Unit,
        onExit: (Int?) -> Unit,
        frpPart: String? = null,
        useMountMaster: Boolean = false,
    ): EngineChild = create(ctx, -1, commands, onLog, onEvent, onExit)

    object Default : EngineLauncher {
        override fun gateRefusal(ctx: Context): String? =
            EngineGate.refusal(CoreRunner.probeCaps(ctx).caps, BuildConfig.GIT_SHA)

        override fun create(
            ctx: Context, usbFd: Int, commands: List<String>,
            onLog: (String) -> Unit, onEvent: (EngineEvent) -> Unit, onExit: (Int?) -> Unit,
        ): EngineChild = createSession(ctx, usbFd, commands, onLog, onEvent, onExit, null, null)

        override fun createSession(
            ctx: Context,
            usbFd: Int,
            commands: List<String>,
            onLog: (String) -> Unit,
            onEvent: (EngineEvent) -> Unit,
            onExit: (Int?) -> Unit,
            onReacquire: ((Int) -> Int)?,
            frpPart: String?,
        ): EngineChild = EngineSession(
            core = CoreRunner.corePath(ctx),
            runDir = File(ctx.noBackupFilesDir, "run"),
            myUid = AndroidProcess.myUid(),
            usbFd = usbFd,
            commands = commands,
            onLog = onLog,
            onEvent = onEvent,
            onExit = onExit,
            stateDir = PlanRunner.stateDir(ctx),
            frpPart = frpPart,
            onReacquire = onReacquire,
        )

        override fun createRootSession(
            ctx: Context,
            commands: List<String>,
            waitSec: Int,
            onLog: (String) -> Unit,
            onEvent: (EngineEvent) -> Unit,
            onExit: (Int?) -> Unit,
            frpPart: String?,
            useMountMaster: Boolean,
        ): EngineChild = RootEngineSession(
            core = CoreRunner.corePath(ctx),
            runDir = File(ctx.noBackupFilesDir, "run"),
            myUid = AndroidProcess.myUid(),
            commands = commands,
            waitSec = waitSec,
            onLog = onLog,
            onEvent = onEvent,
            onExit = onExit,
            stateDir = PlanRunner.stateDir(ctx),
            frpPart = frpPart,
            useMountMaster = useMountMaster,
        )
    }
}
