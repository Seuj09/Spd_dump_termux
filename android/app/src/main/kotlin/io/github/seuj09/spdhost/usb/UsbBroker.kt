package io.github.seuj09.spdhost.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.seuj09.spdhost.ApiGates
import io.github.seuj09.spdhost.SpdhostApp
import io.github.seuj09.spdhost.engine.KickMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Owns the app's view of USB (plan P1-2 + P2-R post-FDL REACQ). Lives as long
 * as the process (held by [io.github.seuj09.spdhost.SpdhostApp]), so rotation
 * or Activity recreation never drops an open connection.
 *
 *  - Finds the phone from the attach intent and by enumerating
 *    UsbManager.deviceList (at start, on attach/detach, on resume).
 *  - Asks for permission with an explicit-package PendingIntent;
 *    FLAG_MUTABLE only on API 31+ (UsbManager fills in the extras).
 *  - Receivers go through ContextCompat.registerReceiver(...,
 *    RECEIVER_NOT_EXPORTED); system USB broadcasts still reach them.
 *  - Opens the device with openDevice() to get the usbfs fd and keeps the
 *    UsbDeviceConnection open until the device leaves or the user closes it
 *    (and, while a core session runs, until the child exits: see
 *    [holdForEngine]). It never claims USB interfaces from Java: the core
 *    claims the interface itself through libusb.
 *  - Supports post-FDL [reacquireForEngine] for `--usb-fd-sock` `REACQ`.
 */
class UsbBroker(context: Context) {
    private val app = context.applicationContext
    private val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<UsbState>(UsbState.NoDevice)
    val state: StateFlow<UsbState> = _state.asStateFlow()

    /** Short history for the screen: what happened, newest last. */
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private var connection: UsbDeviceConnection? = null
    private var activeDeviceId: Int? = null
    private val ignoredDetachIds = HashSet<Int>()

    /** E8 tests only (Robolectric has no USB host): an "open" fd with no connection. */
    private var testFd: Int? = null
    private var started = false
    @Volatile private var allowDiagOverride: Boolean? = null

    /**
     * P1-3: while the core child runs, the connection is pinned. A close
     * (user, detach, multiple devices) is deferred until [releaseFromEngine],
     * so the fd the child holds a dup of is never closed under it by us.
     */
    @Volatile var engineHeld = false
        private set
    private var closePending = false

    /** Synchronization for post-FDL [reacquireForEngine]. */
    private val reacquireLock = ReentrantLock()
    private val reacquireCond = reacquireLock.newCondition()
    @Volatile private var reacquiring = false
    @Volatile private var reacquirePermDeviceId: Int? = null
    @Volatile private var reacquirePermGranted: Boolean? = null

    private fun signalReacquire() = reacquireLock.withLock { reacquireCond.signalAll() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (reacquiring) {
                        if (dev != null) {
                            reacquirePermDeviceId = dev.deviceId
                            reacquirePermGranted = granted
                            note("reacquire permission ${if (granted) "granted" else "denied"} for ${describe(dev)}")
                        }
                        signalReacquire()
                        return
                    }
                    val name = dev?.deviceName ?: state.value.device?.name ?: return
                    note("permission ${if (granted) "granted" else "denied"} for $name")
                    dispatch(UsbEvent.PermissionResult(name, granted))
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (dev != null && ignoredDetachIds.remove(dev.deviceId)) {
                        note("ignored late detach for stale deviceId ${dev.deviceId}")
                        signalReacquire()
                        return
                    }
                    if (reacquiring) {
                        note("reacquire saw detach ${dev?.let { describe(it) } ?: "unknown"}")
                        signalReacquire()
                        return
                    }
                    val name = dev?.deviceName ?: return dispatch(UsbEvent.Scanned(scan(), permitted(), isDiagAllowed()))
                    note("detached $name")
                    dispatch(UsbEvent.Detached(name))
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    note("attached ${dev?.let { describe(it) } ?: "a device"}")
                    if (reacquiring) {
                        signalReacquire()
                        return
                    }
                    rescan()
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        note("broker started (API ${Build.VERSION.SDK_INT})")
        rescan()
    }

    /** From MainActivity.onCreate/onNewIntent: the system's attach intent. */
    fun handleIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        note("launched by attach intent: ${dev?.let { describe(it) } ?: "no device extra"}")
        if (reacquiring) {
            signalReacquire()
            return
        }
        rescan()
    }

    fun setAllowDiag(enabled: Boolean) {
        if (allowDiagOverride == enabled) return
        allowDiagOverride = enabled
        note("diag mode (1782:4d03) ${if (enabled) "enabled" else "disabled"}")
        rescan()
    }

    private fun isDiagAllowed(): Boolean {
        allowDiagOverride?.let { return it }
        val spdApp = app as? SpdhostApp ?: return false
        return runCatching { spdApp.options.state.value.kickMode != KickMode.OFF }.getOrDefault(false)
    }

    fun rescan() {
        if (engineHeld || reacquiring) return
        dispatch(UsbEvent.Scanned(scan(), permitted(), isDiagAllowed()))
    }

    /** Explicit user tap on Rescan: resets a dismissed PermissionRequested state before scanning. */
    fun userRescan() {
        if (engineHeld || reacquiring) return
        dispatch(UsbEvent.UserRescan)
    }

    fun requestPermission() = dispatch(UsbEvent.UserRequestPermission)
    fun open() = dispatch(UsbEvent.UserOpen)
    fun close() = dispatch(UsbEvent.UserClose)
    fun clearLog() { _log.value = emptyList() }

    private fun dispatch(event: UsbEvent) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { dispatch(event) }
            return
        }
        val t = UsbStateMachine.reduce(_state.value, event)
        _state.value = t.state
        t.effects.forEach(::run)
    }

    private fun run(effect: UsbEffect) {
        when (effect) {
            is UsbEffect.RequestPermission -> {
                val dev = find(effect.device.name) ?: return rescan()
                note("requesting permission for ${effect.device.vidPid}")
                usb.requestPermission(dev, permissionIntent())
            }
            is UsbEffect.Open -> openNow(effect.device)
            UsbEffect.Close -> closeNow()
            UsbEffect.Rescan -> main.post { rescan() }
        }
    }

    private fun permissionIntent(): PendingIntent {
        // Explicit: only this package can receive it.
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(app.packageName)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (ApiGates.pendingIntentNeedsMutable(Build.VERSION.SDK_INT)) flags = flags or PendingIntent.FLAG_MUTABLE
        return PendingIntent.getBroadcast(app, 0, intent, flags)
    }

    /**
     * Pins the open connection for a core session and returns its fd, or
     * null when nothing is open. Any thread; runs on the main thread.
     */
    fun holdForEngine(): Int? = onMain {
        val fd = connection?.fileDescriptor ?: testFd
        if (fd == null || engineHeld) null else {
            engineHeld = true
            note("connection pinned for the core session")
            fd
        }
    }

    /**
     * Post-FDL USB REACQ for `--usb-fd-sock` (called from `core-sock` thread,
     * never on main). Closes the stale connection, guards against late detach
     * broadcasts for the old deviceId, waits up to [timeoutMs] for a single
     * device with vendorId == [vid] (refusing >1, preferring 0x4d00), auto-asks
     * permission (+ invokes [onNeedPermission]) if needed, opens without
     * claiming any interface, pins the new connection, and returns its fd or -1.
     */
    fun reacquireForEngine(
        vid: Int,
        timeoutMs: Long = REACQ_DEFAULT_TIMEOUT_MS,
        onNeedPermission: () -> Unit = {},
    ): Int {
        val oldDeviceId: Int? = onMain {
            val prevId = activeDeviceId
            if (prevId != null) ignoredDetachIds += prevId
            closePending = false
            testFd = null
            activeDeviceId = null
            connection?.let { c ->
                connection = null
                runCatching { c.close() }
            }
            reacquiring = true
            reacquirePermDeviceId = null
            reacquirePermGranted = null
            note("reacquire: closed old connection (id=${prevId ?: "?"}), waiting for vid=%04x".format(Locale.US, vid))
            prevId
        }
        val startMs = System.currentTimeMillis()
        val deadline = startMs + timeoutMs.coerceAtLeast(500L)
        val skipOldUntilMs = startMs + REACQ_OLD_ID_SETTLE_MS
        var requestedDeviceId: Int? = null
        var succeeded = false
        try {
            while (true) {
                val now = System.currentTimeMillis()
                val remaining = deadline - now
                if (remaining <= 0L) {
                    note("reacquire: timed out after ${timeoutMs} ms")
                    return -1
                }
                val skipOld = oldDeviceId != null && now < skipOldUntilMs
                val matching = usb.deviceList.values
                    .filter { it.vendorId == vid && (!skipOld || it.deviceId != oldDeviceId) }
                    .sortedBy { it.deviceName }
                if (matching.size > 1) {
                    note("reacquire refused: ${matching.size} devices with vid=%04x".format(Locale.US, vid))
                    return -1
                }
                if (matching.size == 1) {
                    val dev = matching[0]
                    val hasPerm = runCatching { usb.hasPermission(dev) }.getOrDefault(false)
                    if (!hasPerm) {
                        if (reacquirePermDeviceId == dev.deviceId && reacquirePermGranted == false) {
                            note("reacquire refused: user denied USB permission for ${describe(dev)}")
                            return -1
                        }
                        if (requestedDeviceId != dev.deviceId) {
                            requestedDeviceId = dev.deviceId
                            note("reacquire: requesting USB permission for ${describe(dev)}")
                            runCatching { onNeedPermission() }
                            onMain { usb.requestPermission(dev, permissionIntent()) }
                        }
                    } else {
                        val openedFd = onMain {
                            val conn = runCatching { usb.openDevice(dev) }.getOrNull() ?: return@onMain -1
                            ignoredDetachIds.remove(dev.deviceId)
                            connection = conn
                            activeDeviceId = dev.deviceId
                            val fd = conn.fileDescriptor
                            val info = toInfo(dev).let { it.copy(serial = conn.serial ?: it.serial) }
                            _state.value = UsbState.Opened(info, fd)
                            note("reacquire: opened ${info.vidPid} (id=${dev.deviceId}): fd $fd")
                            fd
                        }
                        if (openedFd >= 0) {
                            succeeded = true
                            return openedFd
                        }
                        note("reacquire: openDevice returned null for ${describe(dev)}")
                        return -1
                    }
                }
                reacquireLock.withLock {
                    val waitMs = (deadline - System.currentTimeMillis()).coerceIn(1L, 200L)
                    try {
                        reacquireCond.await(waitMs, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        return -1
                    }
                }
            }
        } finally {
            reacquiring = false
            if (!succeeded) {
                main.post {
                    if (connection == null && testFd == null && _state.value is UsbState.Opened) {
                        _state.value = UsbState.NoDevice
                    }
                    rescan()
                }
            }
        }
    }

    /** E8 tests: stand in for openNow with no UsbDeviceConnection behind [fd]. */
    @androidx.annotation.VisibleForTesting
    fun openForTest(info: DeviceInfo, fd: Int) = onMain {
        testFd = fd
        _state.value = UsbState.Opened(info, fd)
    }

    /** The child exited: unpin, carry out any deferred close, and rescan USB state cleanly. */
    fun releaseFromEngine() {
        onMain {
            engineHeld = false
            note("core session ended; connection unpinned")
            if (closePending) { closePending = false; closeNow() }
            if (testFd == null) {
                if (connection == null && _state.value is UsbState.Opened) {
                    _state.value = UsbState.NoDevice
                }
                rescan()
            }
        }
    }

    private fun <T> onMain(body: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return body()
        val latch = java.util.concurrent.CountDownLatch(1)
        var out: Result<T>? = null
        main.post { out = runCatching(body); latch.countDown() }
        latch.await()
        return out!!.getOrThrow()
    }

    private fun openNow(info: DeviceInfo) {
        if (engineHeld) {
            dispatch(UsbEvent.OpenFailed(info.name, "a core session is running"))
            return
        }
        val dev = find(info.name)
        if (dev == null) {
            dispatch(UsbEvent.OpenFailed(info.name, "device is gone"))
            return
        }
        closeNow()
        val conn = try {
            usb.openDevice(dev)
        } catch (e: SecurityException) {
            dispatch(UsbEvent.OpenFailed(info.name, "no permission: ${e.message}"))
            return
        }
        if (conn == null) {
            dispatch(UsbEvent.OpenFailed(info.name, "openDevice returned null"))
            return
        }
        connection = conn
        activeDeviceId = dev.deviceId
        val fd = conn.fileDescriptor
        // Serial is readable now (permission held); prefer the connection's.
        val withSerial = toInfo(dev).let { it.copy(serial = conn.serial ?: it.serial) }
        note("opened ${info.vidPid}: fd $fd")
        dispatch(UsbEvent.OpenSucceeded(info.name, fd, withSerial))
    }

    private fun closeNow() {
        if (engineHeld) {
            closePending = true
            note("close deferred until the core session ends")
            return
        }
        testFd = null
        activeDeviceId = null
        val c = connection ?: return
        connection = null
        c.close()
        note("connection closed")
    }

    private fun find(name: String): UsbDevice? = usb.deviceList[name]

    private fun scan(): List<DeviceInfo> = usb.deviceList.values.map(::toInfo)

    private fun permitted(): Set<String> =
        usb.deviceList.values.filter { it.vendorId == UsbIds.VENDOR_SPRD && usb.hasPermission(it) }
            .map { it.deviceName }.toSet()

    private fun note(msg: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _log.update { (it + "$stamp $msg").takeLast(40) }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "io.github.seuj09.spdhost.USB_PERMISSION"
        const val REACQ_DEFAULT_TIMEOUT_MS = 14_000L
        const val REACQ_OLD_ID_SETTLE_MS = 1_500L

        fun describe(d: UsbDevice) = "%04x:%04x %s".format(Locale.US, d.vendorId, d.productId, d.deviceName)

        fun toInfo(d: UsbDevice): DeviceInfo {
            // API 29+: getSerialNumber() throws without the permission.
            val serial = try { d.serialNumber } catch (_: SecurityException) { null }
            val ifaces = (0 until d.interfaceCount).map { i ->
                val f = d.getInterface(i)
                InterfaceInfo(
                    id = f.id,
                    interfaceClass = f.interfaceClass,
                    subclass = f.interfaceSubclass,
                    protocol = f.interfaceProtocol,
                    endpoints = (0 until f.endpointCount).map { e ->
                        val ep = f.getEndpoint(e)
                        EndpointInfo(ep.address, ep.type, ep.maxPacketSize)
                    },
                )
            }
            return DeviceInfo(
                name = d.deviceName,
                vendorId = d.vendorId,
                productId = d.productId,
                manufacturer = d.manufacturerName,
                product = d.productName,
                serial = serial,
                interfaces = ifaces,
            )
        }
    }
}
