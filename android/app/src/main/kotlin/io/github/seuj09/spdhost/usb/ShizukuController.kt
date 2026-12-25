// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost.usb

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class ShizukuState {
    UNKNOWN,
    NOT_INSTALLED,
    STOPPED,
    PERMISSION_REQUIRED,
    READY,
    UNAVAILABLE,
}

data class ShizukuStatus(
    val state: ShizukuState = ShizukuState.UNKNOWN,
    val uid: Int? = null,
    val binderVersion: Int? = null,
    val lastGrantSummary: String? = null,
    val error: String? = null,
    val checkedAtMs: Long = 0L,
)

sealed interface ShizukuGrantResult {
    data class Granted(val elapsedMs: Long) : ShizukuGrantResult
    data class Skipped(val reason: String) : ShizukuGrantResult
    data class Failed(val reason: String) : ShizukuGrantResult
}

/**
 * Lazy, thread-safe Shizuku bridge controller for zero-popup UsbManager auto-grants.
 *
 * Never registers Shizuku listeners or touches the Shizuku binder until
 * [refreshStatus], [requestPermission], or [grantUsbPermission] is explicitly
 * called, keeping startup overhead and prompts at zero in default No-Root mode.
 */
class ShizukuController(context: Context) {
    private val app = context.applicationContext

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val listenersRegistered = AtomicBoolean(false)

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == SHIZUKU_REQ_CODE) {
            refreshStatus()
        }
    }

    private fun ensureListenersRegistered() {
        if (!listenersRegistered.compareAndSet(false, true)) return
        runCatching {
            Shizuku.addBinderReceivedListener(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
    }

    /**
     * Probes Shizuku package installation, binder liveness, protocol version,
     * server UID, and self-permission safely (never throws on Robolectric or
     * devices without Shizuku).
     */
    fun refreshStatus() {
        ensureListenersRegistered()
        val now = System.currentTimeMillis()
        val probed = runCatching {
            val installed = isShizukuInstalled()
            val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            if (!alive) {
                return@runCatching Triple(
                    if (installed) ShizukuState.STOPPED else ShizukuState.NOT_INSTALLED,
                    null as Pair<Int?, Int?>?,
                    null as String?,
                )
            }
            val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
            val uid = runCatching { Shizuku.getUid() }.getOrNull()
            val version = runCatching { Shizuku.getVersion() }.getOrNull()
            if (preV11) {
                return@runCatching Triple(
                    ShizukuState.UNAVAILABLE,
                    uid to version,
                    "Shizuku v11 or newer is required",
                )
            }
            val perm = runCatching { Shizuku.checkSelfPermission() }
                .getOrDefault(PackageManager.PERMISSION_DENIED)
            val state = if (perm == PackageManager.PERMISSION_GRANTED) {
                ShizukuState.READY
            } else {
                ShizukuState.PERMISSION_REQUIRED
            }
            Triple(state, uid to version, null as String?)
        }.getOrElse { t ->
            Triple(
                ShizukuState.UNAVAILABLE,
                null,
                t.message ?: t.javaClass.simpleName,
            )
        }

        val (state, ids, err) = probed
        _status.update { prev ->
            prev.copy(
                state = state,
                uid = ids?.first,
                binderVersion = ids?.second,
                error = err,
                checkedAtMs = now,
            )
        }
    }

    /** Requests Shizuku permission when the binder is alive and permission is not yet held. */
    fun requestPermission() {
        ensureListenersRegistered()
        refreshStatus()
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(false)) return
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (granted) return
        runCatching {
            Shizuku.requestPermission(SHIZUKU_REQ_CODE)
        }.onFailure { t ->
            _status.update { prev ->
                prev.copy(
                    error = t.message ?: t.javaClass.simpleName,
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
        }
    }

    /**
     * Attempts to auto-grant Android UsbManager permission for [dev] to this
     * app's UID via `IUsbManager.grantDevicePermission` proxied through
     * [ShizukuBinderWrapper]. Never throws; callers should fall back cleanly
     * to the standard Android USB dialog on [ShizukuGrantResult.Skipped] or
     * [ShizukuGrantResult.Failed].
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    fun grantUsbPermission(dev: UsbDevice, usbManager: UsbManager): ShizukuGrantResult {
        if (runCatching { usbManager.hasPermission(dev) }.getOrDefault(false)) {
            return ShizukuGrantResult.Granted(0L)
        }
        ensureListenersRegistered()
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            val reason = "Shizuku service not running"
            _status.update { prev ->
                prev.copy(
                    lastGrantSummary = "Skipped: $reason",
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return ShizukuGrantResult.Skipped(reason)
        }
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(false)) {
            val reason = "Shizuku v11 or newer required"
            _status.update { prev ->
                prev.copy(
                    state = ShizukuState.UNAVAILABLE,
                    lastGrantSummary = "Skipped: $reason",
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return ShizukuGrantResult.Skipped(reason)
        }
        val permGranted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!permGranted) {
            val reason = "Shizuku permission not granted"
            _status.update { prev ->
                prev.copy(
                    state = ShizukuState.PERMISSION_REQUIRED,
                    lastGrantSummary = "Skipped: $reason",
                    checkedAtMs = System.currentTimeMillis(),
                )
            }
            return ShizukuGrantResult.Skipped(reason)
        }

        ensureHiddenApiExemptions()
        val startMs = SystemClock.elapsedRealtime()
        return try {
            val serviceManagerCls = Class.forName("android.os.ServiceManager")
            val getService = serviceManagerCls.getDeclaredMethod("getService", String::class.java)
            val rawBinder = getService.invoke(null, Context.USB_SERVICE) as? IBinder
                ?: return recordFailure("ServiceManager.getService(\"usb\") returned null")
            val wrapped = ShizukuBinderWrapper(rawBinder)
            val stubCls = Class.forName("android.hardware.usb.IUsbManager\$Stub")
            val asInterface = stubCls.getDeclaredMethod("asInterface", IBinder::class.java)
            val iUsbManager = asInterface.invoke(null, wrapped)
                ?: return recordFailure("IUsbManager.Stub.asInterface returned null")
            val grantMethod = resolveGrantDevicePermissionMethod(iUsbManager.javaClass)
                ?: return recordFailure("IUsbManager.grantDevicePermission(UsbDevice, int) not found")
            grantMethod.invoke(iUsbManager, dev, Process.myUid())

            var granted = runCatching { usbManager.hasPermission(dev) }.getOrDefault(false)
            var attempts = 0
            while (!granted && attempts < GRANT_POLL_ATTEMPTS) {
                runCatching { Thread.sleep(GRANT_POLL_DELAY_MS) }
                granted = runCatching { usbManager.hasPermission(dev) }.getOrDefault(false)
                attempts++
            }
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
            if (granted) {
                val vidPid = "%04x:%04x".format(Locale.US, dev.vendorId, dev.productId)
                val summary = "Auto-granted $vidPid in ${elapsed}ms"
                _status.update { prev ->
                    prev.copy(
                        state = ShizukuState.READY,
                        lastGrantSummary = summary,
                        error = null,
                        checkedAtMs = System.currentTimeMillis(),
                    )
                }
                ShizukuGrantResult.Granted(elapsed)
            } else {
                recordFailure("grantDevicePermission completed without UsbManager permission")
            }
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            recordFailure(cause.message ?: cause.javaClass.simpleName)
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    private fun resolveGrantDevicePermissionMethod(proxyClass: Class<*>): java.lang.reflect.Method? {
        runCatching {
            return proxyClass.getMethod(
                "grantDevicePermission",
                UsbDevice::class.java,
                Int::class.javaPrimitiveType,
            )
        }
        runCatching {
            val ifaceCls = Class.forName("android.hardware.usb.IUsbManager")
            return ifaceCls.getDeclaredMethod(
                "grantDevicePermission",
                UsbDevice::class.java,
                Int::class.javaPrimitiveType,
            )
        }
        return runCatching {
            proxyClass.getDeclaredMethod(
                "grantDevicePermission",
                UsbDevice::class.java,
                Int::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        }.getOrNull()
    }

    private fun recordFailure(reason: String): ShizukuGrantResult.Failed {
        _status.update { prev ->
            prev.copy(
                lastGrantSummary = "Failed: $reason",
                error = reason,
                checkedAtMs = System.currentTimeMillis(),
            )
        }
        return ShizukuGrantResult.Failed(reason)
    }

    @Suppress("DEPRECATION")
    private fun isShizukuInstalled(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.getPackageInfo(
                SHIZUKU_PACKAGE,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }
        true
    }.getOrDefault(false)

    private fun ensureHiddenApiExemptions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (hiddenApiExempted.compareAndSet(false, true)) {
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions(
                    "Landroid/os/ServiceManager;",
                    "Landroid/hardware/usb/IUsbManager;",
                )
            }
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_REQ_CODE = 0x5348
        private const val GRANT_POLL_ATTEMPTS = 3
        private const val GRANT_POLL_DELAY_MS = 15L

        private val hiddenApiExempted = AtomicBoolean(false)
    }
}
