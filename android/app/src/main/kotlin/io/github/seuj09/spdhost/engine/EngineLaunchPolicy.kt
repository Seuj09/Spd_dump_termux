package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.usb.UsbState

/**
 * When EngineService may call startForeground (#36 D1 + v2.0.0 Root Direct USB + v2.2.2 Shizuku):
 *  - NO_ROOT / SHIZUKU: require UsbState.Opened and use connectedDevice on 29+
 *    (34+ throws SecurityException without USB permission).
 *  - ROOT_DIRECT: libspdhost.so opens /dev/bus/usb directly via su (--wait),
 *    so UsbState.Opened is not required and dataSync FGS is used on 29+.
 *  - Only START goes foreground; STOP and a null/unknown intent never do.
 */
object EngineLaunchPolicy {
    /** Null = may start a session; otherwise the reason it is refused. */
    fun startRefusal(
        usb: UsbState,
        transport: TransportMode = TransportMode.NO_ROOT,
    ): String? = when (transport) {
        TransportMode.ROOT_DIRECT -> null
        TransportMode.NO_ROOT, TransportMode.SHIZUKU -> when (usb) {
            is UsbState.Opened -> null
            else -> "the USB device is not open (${usb.javaClass.simpleName})"
        }
    }

    /** Foreground service type for an active session on API [sdk]. */
    fun sessionForegroundType(
        sdk: Int,
        transport: TransportMode = TransportMode.NO_ROOT,
    ): Int = when {
        sdk < 29 -> 0
        transport == TransportMode.ROOT_DIRECT -> FOREGROUND_SERVICE_TYPE_DATA_SYNC
        else -> FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    }

    /** Whether onStartCommand for [action] goes foreground. */
    fun goesForeground(action: String?): Boolean = action == EngineService.ACTION_START

    /**
     * #36 S1: a service started with startForegroundService (26+) must call
     * startForeground even when it refuses, or the system kills the app
     * ("did not call startForeground"). Null = no foreground needed (below
     * 26: plain startService). Otherwise the FGS type for that minimal
     * notification: on 34+ shortService (no permission precondition, unlike
     * connectedDevice, which throws without USB permission); below, NONE (0)
     * (types are only enforced from 34; ServiceCompat ignores them below 29).
     */
    fun refusalForegroundType(sdk: Int): Int? = when {
        sdk < 26 -> null
        sdk >= 34 -> FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        else -> 0
    }

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC (API 29). */
    const val FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE (API 29). */
    const val FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE = 16

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE (API 34). */
    const val FOREGROUND_SERVICE_TYPE_SHORT_SERVICE = 2048
}
