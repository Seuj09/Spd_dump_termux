package io.github.seuj09.spdhost.engine

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.seuj09.spdhost.ApiGates
import io.github.seuj09.spdhost.MainActivity
import io.github.seuj09.spdhost.R
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.usb.UsbBroker
import java.io.File

/**
 * Foreground service that owns one core session (plan P1-3, §7) and optional
 * SAF export foreground protection (shortService):
 *  - FGS type connectedDevice on 29+ (ServiceCompat passes 0 below);
 *    startForegroundService on 26+, startService + startForeground below;
 *    notification channel on 26+ only.
 *  - Partial wake lock guarded by [wakeLockSync] for the whole session/export.
 *  - Serialized session ownership via synchronized [activeSeq] + [starting] so
 *    concurrent START/finish calls cannot tear down an active FGS (#36 S2).
 *  - Caps gate before anything touches USB; the UsbDeviceConnection is held
 *    by the broker from start until the child exits (with post-FDL REACQ).
 *  - Live notification progress + Stop action (SIGINT to the child).
 */
class EngineService : Service() {
    private val app get() = application as SpdhostApp

    private val wakeLockSync = Any()
    private var wake: PowerManager.WakeLock? = null
    private var exportWake: PowerManager.WakeLock? = null

    // #36 S2: serialize ACTION_START, STOP during startup, and finish() with a monotonic sequence
    // number so a finishing session never tears down a newly started session.
    private val sessionLock = Any()
    private var activeSeq = 0L
    private var starting = false
    private var pendingStop = false
    private var activeTransport: TransportMode = TransportMode.NO_ROOT
    private var exportActive = false
    @Volatile private var lastExportText = "Exporting dump…"

    @Volatile private var lastNotifUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) {
            createChannel()
            createAlertChannel()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (EngineLaunchPolicy.goesForeground(action)) {
            val transport = parseTransport(intent)
            val rootWaitSec = SessionOptions.clampRootWait(
                intent?.getIntExtra(EXTRA_ROOT_WAIT_SEC, SessionOptions.DEFAULT_ROOT_WAIT_SEC)
                    ?: SessionOptions.DEFAULT_ROOT_WAIT_SEC,
            )
            // D1: never startForeground(connectedDevice) without an open
            // device (34+ throws SecurityException without USB permission).
            val why = EngineLaunchPolicy.startRefusal(app.broker.state.value, transport)
            if (why != null) { app.engine.refused(why); refuseForeground(); return START_NOT_STICKY }
            try {
                goForeground(transport)
            } catch (e: SecurityException) {
                app.engine.refused("foreground service refused: ${e.message}")
                refuseForeground(); return START_NOT_STICKY
            }
            val frpPart = intent!!.getStringExtra(EXTRA_FRP_PART)
            startSession(intent.getStringArrayListExtra(EXTRA_COMMANDS).orEmpty(), frpPart, transport, rootWaitSec)
            return START_NOT_STICKY
        }
        // STOP / null / unknown: no connectedDevice startForeground.
        when (action) {
            ACTION_STOP -> requestStop()
            ACTION_EXPORT -> startExportFgs(intent?.getStringExtra(EXTRA_EXPORT_TEXT) ?: "Exporting dump…")
            ACTION_EXPORT_DONE -> finishExportFgs()
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun requestStop() {
        val ctl = app.engine
        val target: EngineChild?
        val markStopping: Boolean
        synchronized(sessionLock) {
            target = ctl.session
            if (target != null) {
                pendingStop = false
                markStopping = true
            } else if (starting) {
                pendingStop = true
                markStopping = true
            } else {
                markStopping = false
            }
        }
        if (markStopping) ctl.stopping()
        if (target != null) {
            target.stop()
        } else if (!markStopping) {
            stopIfIdle()
        }
    }

    private fun startSession(
        commands: List<String>,
        frpPart: String?,
        transport: TransportMode,
        rootWaitSec: Int,
    ) {
        val ctl = app.engine
        val seq = synchronized(sessionLock) {
            if (starting || ctl.session != null) {
                ctl.log("a session is already running")
                return
            }
            starting = true
            pendingStop = false
            activeTransport = transport
            ++activeSeq
        }
        Thread {
            // Caps gate (blocking, offline: no USB).
            val why = launcher.gateRefusal(this)
            if (why != null) {
                ctl.refused(why)
                clearStartingAndFinish(seq)
                return@Thread
            }
            // Validate read-only or planned-write grammar and create required
            // directories (--part-xml / backup dirs) before holding USB.
            val bad = runCatching { EngineArgv.validate(commands) }.exceptionOrNull()
            if (bad != null) {
                ctl.refused(bad.message ?: "refused")
                clearStartingAndFinish(seq)
                return@Thread
            }
            for (d in SessionArgs.dirsToCreate(commands)) {
                val f = File(d)
                if (!f.isDirectory && !f.mkdirs()) {
                    ctl.refused("cannot create $d")
                    clearStartingAndFinish(seq)
                    return@Thread
                }
            }
            if (synchronized(sessionLock) { pendingStop }) {
                ctl.exited(null)
                clearStartingAndFinish(seq)
                return@Thread
            }
            // C5: prune orphaned run files synchronously before binding FdSocketServer / creating eventsFile.
            val runDir = File(noBackupFilesDir, "run")
            runCatching { EngineSession.pruneOrphanedRunFiles(runDir) }
            runCatching { RootEngineSession.pruneOrphanedPidFiles(runDir) }

            val isRoot = transport == TransportMode.ROOT_DIRECT
            val fd = if (isRoot) {
                -1
            } else {
                app.broker.holdForEngine() ?: run {
                    ctl.refused("the USB device is not open")
                    clearStartingAndFinish(seq)
                    return@Thread
                }
            }
            acquireWake()
            ctl.started(commands)
            if ("danger-erase" in commands && "splloader" in commands) {
                runCatching { app.unlock.markStep3Started() }
            }
            lastNotifUpdateMs = 0L
            val onEventCb: (EngineEvent) -> Unit = { ev ->
                ctl.event(ev)
                maybeUpdateProgressNotification(ev, ctl.state.value.view)
            }
            val onExitCb: (Int?) -> Unit = { rc ->
                // Release first, each guarded, so a throw in UI callbacks never skips them.
                try {
                    if (!isRoot) runCatching { app.broker.releaseFromEngine() }
                    runCatching { releaseWake() }
                    runCatching { NotificationManagerCompat.from(this).cancel(REACQ_NOTIFICATION_ID) }
                    runCatching { app.plans.onSessionFinished(commands, rc) }
                    runCatching { app.unlock.onSessionCompleted(commands, rc, ctl.state.value.view) }
                    runCatching { app.dumps.refresh() }
                } finally {
                    synchronized(sessionLock) {
                        ctl.session = null
                        starting = false
                        pendingStop = false
                    }
                    ctl.exited(rc)
                    finish(seq)
                }
            }
            val s = try {
                if (isRoot) {
                    launcher.createRootSession(
                        ctx = this,
                        commands = commands,
                        waitSec = rootWaitSec,
                        onLog = ctl::log,
                        onEvent = onEventCb,
                        onExit = onExitCb,
                        frpPart = frpPart,
                        useMountMaster = app.root.status.value.useMountMaster,
                    )
                } else {
                    launcher.createSession(
                        ctx = this,
                        usbFd = fd,
                        commands = commands,
                        onLog = ctl::log,
                        onEvent = onEventCb,
                        onExit = onExitCb,
                        onReacquire = { vid ->
                            app.broker.reacquireForEngine(vid, UsbBroker.REACQ_DEFAULT_TIMEOUT_MS) {
                                postUsbPermissionPrompt()
                            }
                        },
                        frpPart = frpPart,
                    )
                }
            } catch (e: Exception) {
                if (!isRoot) app.broker.releaseFromEngine()
                releaseWake()
                ctl.refused("${e.javaClass.simpleName}: ${e.message}")
                clearStartingAndFinish(seq)
                return@Thread
            }
            val cancelledBeforeStart = synchronized(sessionLock) {
                if (pendingStop) {
                    pendingStop = false
                    starting = false
                    true
                } else {
                    ctl.session = s
                    starting = false
                    false
                }
            }
            if (cancelledBeforeStart) {
                if (!isRoot) runCatching { app.broker.releaseFromEngine() }
                runCatching { releaseWake() }
                ctl.exited(null)
                finish(seq)
                return@Thread
            }
            try {
                s.start()
            } catch (e: Exception) {
                synchronized(sessionLock) {
                    ctl.session = null
                    starting = false
                    pendingStop = false
                }
                if (!isRoot) app.broker.releaseFromEngine()
                releaseWake()
                ctl.refused("${e.javaClass.simpleName}: ${e.message}")
                finish(seq)
            }
        }.apply { name = "engine-start"; isDaemon = true; start() }
    }

    private fun clearStartingAndFinish(seq: Long) {
        synchronized(sessionLock) {
            starting = false
            pendingStop = false
        }
        finish(seq)
    }

    private fun goForeground(transport: TransportMode = TransportMode.NO_ROOT) {
        if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) createChannel()
        val label = if (transport == TransportMode.ROOT_DIRECT) {
            "Waiting for phone over Root USB…"
        } else {
            "Talking to the phone over USB"
        }
        val n = buildSessionNotification(label, null)
        val type = EngineLaunchPolicy.sessionForegroundType(Build.VERSION.SDK_INT, transport)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    private fun buildSessionNotification(text: String, fraction: Float?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(ACTION_STOP, null, this, EngineService::class.java)
        val stopPending = PendingIntent.getService(
            this, REQ_STOP, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_spdhost)
            .setContentTitle("spdhost session")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stopPending)
        if (fraction != null) {
            b.setProgress(1000, (fraction * 1000f).toInt().coerceIn(0, 1000), false)
        }
        return b.build()
    }

    private fun maybeUpdateProgressNotification(ev: EngineEvent, view: SessionView) {
        if (ev.ev != "progress" && ev.ev != "stage" && ev.ev != "dump-file") return
        val now = System.currentTimeMillis()
        if (ev.ev == "progress" && now - lastNotifUpdateMs < 350L) return
        lastNotifUpdateMs = now
        val n = buildSessionNotification(view.notificationText(), view.progressState?.fraction)
        notifySafely(NOTIFICATION_ID, n)
    }

    private fun postUsbPermissionPrompt() {
        if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) createAlertChannel()
        val open = PendingIntent.getActivity(
            this, REQ_REACQ, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_stat_spdhost)
            .setContentTitle("USB permission needed")
            .setContentText("Tap Allow on USB permission dialog to continue")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        notifySafely(REACQ_NOTIFICATION_ID, n)
    }

    private fun buildExportNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, REQ_EXPORT, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_spdhost)
            .setContentTitle("Spdhost export")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun startExportFgs(text: String) {
        lastExportText = text
        val alreadyRunningSession = synchronized(sessionLock) {
            exportActive = true
            starting || app.engine.session != null
        }
        acquireExportWake()
        if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) createChannel()
        val n = buildExportNotification(text)
        val type = ApiGates.exportFgsType(Build.VERSION.SDK_INT)
        if (alreadyRunningSession) {
            notifySafely(EXPORT_NOTIFICATION_ID, n)
        } else {
            runCatching { ServiceCompat.startForeground(this, EXPORT_NOTIFICATION_ID, n, type) }
        }
    }

    private fun finishExportFgs() {
        synchronized(sessionLock) { exportActive = false }
        releaseExportWake()
        runCatching { NotificationManagerCompat.from(this).cancel(EXPORT_NOTIFICATION_ID) }
        stopIfIdle()
    }

    /** Android 14+ shortService 3-minute timeout callback: cleanly end export FGS without ANR/crash. */
    override fun onTimeout(startId: Int) {
        finishExportFgs()
    }

    /** Android 15+ (API 35) dataSync FGS timeout callback: cleanly end Root session or export FGS without calling API 35 super. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (fgsType == ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC &&
            synchronized(sessionLock) { activeTransport == TransportMode.ROOT_DIRECT && (starting || app.engine.session != null) }
        ) {
            requestStop()
        }
        finishExportFgs()
    }

    /**
     * #36 S1: refusing a START that came through startForegroundService (26+)
     * still owes the system a startForeground, else "did not call
     * startForeground" kills the app (e.g. the device closed after the UI
     * check). Go foreground briefly with a minimal notification of a type
     * that needs no USB permission (EngineLaunchPolicy), then stop.
     */
    private fun refuseForeground() {
        // C5: if SAF export is already foreground on #3, do not clobber it with a refused #1 notification.
        if (synchronized(sessionLock) { exportActive }) {
            return
        }
        val type = EngineLaunchPolicy.refusalForegroundType(Build.VERSION.SDK_INT)
        if (type != null) {
            try {
                if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) createChannel()
                val n = NotificationCompat.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_spdhost)
                    .setContentTitle("spdhost session refused")
                    .build()
                ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
            } catch (e: Exception) {
                app.engine.log("minimal foreground failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        finish()
    }

    private fun createChannel() {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Engine & Export")
                .setDescription("Live progress for USB sessions, partition dumps, and SAF exports")
                .build()
        )
    }

    private fun createAlertChannel() {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ALERT, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName("USB permission prompts")
                .setDescription("Alerts when Android requires USB permission during post-FDL re-enumeration")
                .build()
        )
    }

    private fun notifySafely(id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { NotificationManagerCompat.from(this).notify(id, n) }
        }
    }

    private fun acquireWake() {
        synchronized(wakeLockSync) {
            if (wake?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spdhost:session").apply {
                setReferenceCounted(false)
                acquire(WAKE_MAX_MS) // safety cap; released on exit
            }
        }
    }

    private fun releaseWake() {
        synchronized(wakeLockSync) {
            wake?.let { if (it.isHeld) it.release() }
            wake = null
        }
    }

    private fun acquireExportWake() {
        synchronized(wakeLockSync) {
            if (exportWake?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            exportWake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spdhost:export").apply {
                setReferenceCounted(false)
                acquire(WAKE_MAX_MS)
            }
        }
    }

    private fun releaseExportWake() {
        synchronized(wakeLockSync) {
            exportWake?.let { if (it.isHeld) it.release() }
            exportWake = null
        }
    }

    private fun restoreExportForegroundIfNeeded() {
        if (ApiGates.needsChannel(Build.VERSION.SDK_INT)) createChannel()
        val n = buildExportNotification(lastExportText)
        val type = ApiGates.exportFgsType(Build.VERSION.SDK_INT)
        runCatching { ServiceCompat.startForeground(this, EXPORT_NOTIFICATION_ID, n, type) }
        runCatching { NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID) }
    }

    private fun finish() {
        val (canStop, restoreExport) = synchronized(sessionLock) {
            val sessionIdle = !starting && app.engine.session == null
            (sessionIdle && !exportActive) to (sessionIdle && exportActive)
        }
        if (canStop) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else if (restoreExport) {
            restoreExportForegroundIfNeeded()
        }
    }

    private fun finish(seq: Long) {
        val (canStop, restoreExport) = synchronized(sessionLock) {
            val sessionIdle = seq == activeSeq && !starting && app.engine.session == null
            (sessionIdle && !exportActive) to (sessionIdle && exportActive)
        }
        if (canStop) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else if (restoreExport) {
            restoreExportForegroundIfNeeded()
        }
    }

    private fun stopIfIdle() = finish()

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        // Process stays; if the service is torn down mid-session, stop the child.
        app.engine.session?.stop()
        releaseWake()
        releaseExportWake()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "io.github.seuj09.spdhost.engine.START"
        const val ACTION_STOP = "io.github.seuj09.spdhost.engine.STOP"
        const val ACTION_EXPORT = "io.github.seuj09.spdhost.engine.EXPORT"
        const val ACTION_EXPORT_DONE = "io.github.seuj09.spdhost.engine.EXPORT_DONE"
        const val EXTRA_COMMANDS = "commands"
        const val EXTRA_FRP_PART = "frp_part"
        const val EXTRA_TRANSPORT = "transport"
        const val EXTRA_ROOT_WAIT_SEC = "root_wait_sec"
        const val EXTRA_EXPORT_TEXT = "export_text"
        private const val CHANNEL = "engine"
        private const val CHANNEL_ALERT = "usb_alert"
        private const val NOTIFICATION_ID = 1
        private const val REACQ_NOTIFICATION_ID = 2
        private const val EXPORT_NOTIFICATION_ID = 3
        private const val REQ_STOP = 10
        private const val REQ_REACQ = 11
        private const val REQ_EXPORT = 12
        private const val WAKE_MAX_MS = 3L * 60 * 60 * 1000

        /** Active service instance so [stop] can signal `pendingStop` during startup. */
        @Volatile private var activeInstance: EngineService? = null

        /** Gate + child factory; E8 tests swap in a fake child (EngineLauncher). */
        @androidx.annotation.VisibleForTesting
        @Volatile var launcher: EngineLauncher = EngineLauncher.Default

        fun parseTransport(intent: Intent?): TransportMode =
            intent?.getStringExtra(EXTRA_TRANSPORT)?.let { raw ->
                runCatching { TransportMode.valueOf(raw) }.getOrNull()
            } ?: TransportMode.NO_ROOT

        fun startIntent(
            ctx: Context,
            commands: List<String>,
            frpPart: String? = null,
            transport: TransportMode = TransportMode.NO_ROOT,
            rootWaitSec: Int = SessionOptions.DEFAULT_ROOT_WAIT_SEC,
        ): Intent = Intent(ctx, EngineService::class.java)
            .setAction(ACTION_START)
            .putStringArrayListExtra(EXTRA_COMMANDS, ArrayList(commands))
            .putExtra(EXTRA_TRANSPORT, transport.name)
            .putExtra(EXTRA_ROOT_WAIT_SEC, SessionOptions.clampRootWait(rootWaitSec))
            .apply { if (frpPart != null) putExtra(EXTRA_FRP_PART, frpPart) }

        fun start(
            ctx: Context,
            commands: List<String>,
            frpPart: String? = null,
            transport: TransportMode = TransportMode.NO_ROOT,
            rootWaitSec: Int = SessionOptions.DEFAULT_ROOT_WAIT_SEC,
        ) {
            launch(ctx, startIntent(ctx, commands, frpPart, transport, rootWaitSec))
        }

        /**
         * Stop the running or starting session in-process (SIGINT / pendingStop). No service intent:
         * startForegroundService(STOP) would oblige a startForeground (D1).
         */
        fun stop(ctx: Context) {
            val svc = activeInstance
            if (svc != null) {
                svc.requestStop()
            } else {
                val ctl = (ctx.applicationContext as SpdhostApp).engine
                ctl.session?.let { ctl.stopping(); it.stop() }
            }
        }

        /** Keeps multi-GiB SAF exports alive through screen sleep via dataSync FGS + wake lock. */
        fun startExportForeground(ctx: Context, label: String) {
            val i = Intent(ctx, EngineService::class.java).setAction(ACTION_EXPORT)
                .putExtra(EXTRA_EXPORT_TEXT, label)
            runCatching { launch(ctx, i) }
        }

        fun updateExportNotification(ctx: Context, label: String, fraction: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val open = PendingIntent.getActivity(
                ctx, REQ_EXPORT, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_spdhost)
                .setContentTitle("Spdhost export")
                .setContentText(label)
                .setProgress(1000, (fraction * 1000f).toInt().coerceIn(0, 1000), false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .build()
            runCatching { NotificationManagerCompat.from(ctx).notify(EXPORT_NOTIFICATION_ID, n) }
        }

        fun stopExportForeground(ctx: Context) {
            val i = Intent(ctx, EngineService::class.java).setAction(ACTION_EXPORT_DONE)
            runCatching { ctx.startService(i) }
        }

        private fun launch(ctx: Context, i: Intent) {
            if (ApiGates.useStartForegroundService(Build.VERSION.SDK_INT)) ContextCompat.startForegroundService(ctx, i)
            else ctx.startService(i) // below 26: startService + startForeground in onStartCommand
        }
    }
}
