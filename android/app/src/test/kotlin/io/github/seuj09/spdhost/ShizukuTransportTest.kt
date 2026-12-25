// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost

import android.content.Context
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Binder
import android.os.Build
import android.os.Looper
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import io.github.seuj09.spdhost.e8.E8App
import io.github.seuj09.spdhost.engine.EngineLaunchPolicy
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.SessionOptionsRepo
import io.github.seuj09.spdhost.engine.TransportMode
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.ShizukuController
import io.github.seuj09.spdhost.usb.ShizukuGrantResult
import io.github.seuj09.spdhost.usb.ShizukuState
import io.github.seuj09.spdhost.usb.UsbBroker
import io.github.seuj09.spdhost.usb.UsbIds
import io.github.seuj09.spdhost.usb.UsbState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Robolectric unit tests for v2.2.2 Shizuku transport mode:
 *  - [TransportMode.SHIZUKU] persistence and [SessionOptions.activeOverridesSummary]
 *  - [EngineLaunchPolicy] parity with No-Root (UsbState.Opened + connectedDevice FGS)
 *  - [UsbBroker] zero-popup auto-grant success and clean system-dialog fallback
 *  - [ShizukuController] lazy initialization and safe probe/grant without Shizuku
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], application = E8App::class)
class ShizukuTransportTest {
    private val app get() = ApplicationProvider.getApplicationContext<SpdhostApp>()
    private val usbManager get() = app.getSystemService(Context.USB_SERVICE) as UsbManager

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private class FakeSerialReaderBinder : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            reply?.writeNoException()
            reply?.writeString("0123456789")
            return true
        }
    }

    private fun fakeBromDevice(name: String = "/dev/bus/usb/001/004"): UsbDevice {
        val parcel = Parcel.obtain()
        try {
            parcel.writeString(name)
            parcel.writeInt(UsbIds.VENDOR_SPRD)
            parcel.writeInt(UsbIds.PRODUCT_BROM)
            parcel.writeInt(0) // class
            parcel.writeInt(0) // subclass
            parcel.writeInt(0) // protocol
            parcel.writeString("Spreadtrum")
            parcel.writeString("SPRD U2S Diag")
            parcel.writeString("1.0")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                parcel.writeStrongBinder(FakeSerialReaderBinder())
                parcel.writeParcelableArray(emptyArray<UsbConfiguration>(), 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    parcel.writeInt(0) // hasAudioPlayback
                    parcel.writeInt(0) // hasAudioCapture
                    parcel.writeInt(0) // hasMidi
                    parcel.writeInt(0) // hasVideoPlayback
                    parcel.writeInt(0) // hasVideoCapture
                }
            } else {
                parcel.writeString("0123456789")
                parcel.writeParcelableArray(emptyArray<UsbConfiguration>(), 0)
            }
            parcel.setDataPosition(0)
            val dev = UsbDevice.CREATOR.createFromParcel(parcel)
            assertEquals(name, dev.deviceName)
            assertEquals(UsbIds.VENDOR_SPRD, dev.vendorId)
            assertEquals(UsbIds.PRODUCT_BROM, dev.productId)
            assertEquals(0, dev.interfaceCount)
            return dev
        } finally {
            parcel.recycle()
        }
    }

    @Test fun transportModeShizukuPersistsAndReportsOverrideSummary() {
        assertFalse(TransportMode.NO_ROOT.isRootDirect)
        assertFalse(TransportMode.SHIZUKU.isRootDirect)
        assertTrue(TransportMode.ROOT_DIRECT.isRootDirect)

        val shizukuOpts = SessionOptions(transportMode = TransportMode.SHIZUKU)
        assertFalse(shizukuOpts.isDefaultTransport)
        assertEquals("shizuku", shizukuOpts.activeOverridesSummary())

        val combined = shizukuOpts.copy(noLineState = true)
        assertEquals("shizuku · no-line-state", combined.activeOverridesSummary())

        val repo1 = SessionOptionsRepo(app)
        assertEquals(TransportMode.NO_ROOT, repo1.state.value.transportMode)
        repo1.update { it.copy(transportMode = TransportMode.SHIZUKU) }
        assertEquals(TransportMode.SHIZUKU, repo1.state.value.transportMode)

        // Fresh repo instance restores persisted TransportMode.SHIZUKU.
        val repo2 = SessionOptionsRepo(app)
        assertEquals(TransportMode.SHIZUKU, repo2.state.value.transportMode)
    }

    @Test fun engineLaunchPolicyRequiresOpenedUsbAndConnectedDeviceForShizuku() {
        val info = DeviceInfo("/dev/bus/usb/001/004", UsbIds.VENDOR_SPRD, UsbIds.PRODUCT_BROM)
        assertNotNull(EngineLaunchPolicy.startRefusal(UsbState.NoDevice, TransportMode.SHIZUKU))
        assertNotNull(EngineLaunchPolicy.startRefusal(UsbState.Found(info), TransportMode.SHIZUKU))
        assertNotNull(EngineLaunchPolicy.startRefusal(UsbState.PermissionRequested(info), TransportMode.SHIZUKU))
        assertNull(EngineLaunchPolicy.startRefusal(UsbState.Opened(info, 9), TransportMode.SHIZUKU))

        assertEquals(0, EngineLaunchPolicy.sessionForegroundType(28, TransportMode.SHIZUKU))
        assertEquals(
            EngineLaunchPolicy.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            EngineLaunchPolicy.sessionForegroundType(29, TransportMode.SHIZUKU),
        )
        assertEquals(
            EngineLaunchPolicy.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            EngineLaunchPolicy.sessionForegroundType(34, TransportMode.SHIZUKU),
        )
    }

    @Test fun usbBrokerAutoGrantOpensDeviceWithoutSystemPopup() {
        val dev = fakeBromDevice()
        val shadowUsb = shadowOf(usbManager)
        shadowUsb.addOrUpdateUsbDevice(dev, false)

        var grantAttempts = 0
        val broker = UsbBroker(app) { d ->
            grantAttempts++
            shadowUsb.addOrUpdateUsbDevice(d, true)
            true
        }

        broker.rescan()
        idle()

        assertEquals(1, grantAttempts)
        assertTrue("Expected UsbState.Opened, got ${broker.state.value}", broker.state.value is UsbState.Opened)
        assertTrue(broker.log.value.any { it.contains("shizuku auto-granted 1782:4d00") })
        assertFalse(broker.log.value.any { it.contains("requesting permission for") })
    }

    @Test fun usbBrokerFallsBackToSystemRequestWhenAutoGrantReturnsFalse() {
        val dev = fakeBromDevice()
        val shadowUsb = shadowOf(usbManager)
        shadowUsb.addOrUpdateUsbDevice(dev, false)

        var grantAttempts = 0
        val broker = UsbBroker(app) { _ ->
            grantAttempts++
            false
        }

        broker.rescan()
        idle()

        assertEquals(1, grantAttempts)
        assertTrue(
            "Expected UsbState.PermissionRequested, got ${broker.state.value}",
            broker.state.value is UsbState.PermissionRequested,
        )
        assertTrue(broker.log.value.any { it.contains("requesting permission for 1782:4d00") })
        assertFalse(broker.log.value.any { it.contains("shizuku auto-granted") })
    }

    @Test fun usbBrokerFallsBackWhenAutoGrantReturnsTrueWithoutGrantingUsbPermission() {
        val dev = fakeBromDevice()
        val shadowUsb = shadowOf(usbManager)
        shadowUsb.addOrUpdateUsbDevice(dev, false)

        val broker = UsbBroker(app) { _ -> true }

        broker.rescan()
        idle()

        assertTrue(broker.state.value is UsbState.PermissionRequested)
        assertTrue(broker.log.value.any { it.contains("requesting permission for 1782:4d00") })
        assertFalse(broker.log.value.any { it.contains("shizuku auto-granted") })
    }

    @Test fun shizukuControllerProbeAndGrantAreSafeWithoutShizuku() {
        val controller = ShizukuController(app)
        // Lazy by default: status stays UNKNOWN before any explicit probe.
        assertEquals(ShizukuState.UNKNOWN, controller.status.value.state)
        assertEquals(0L, controller.status.value.checkedAtMs)

        controller.refreshStatus()
        val probed = controller.status.value
        assertEquals(ShizukuState.NOT_INSTALLED, probed.state)
        assertNull(probed.uid)
        assertNull(probed.binderVersion)
        assertNull(probed.error)
        assertTrue(probed.checkedAtMs > 0L)

        // Safe no-op when binder is dead.
        controller.requestPermission()

        // Unpermitted device skips cleanly when Shizuku is not running.
        val dev = fakeBromDevice()
        val shadowUsb = shadowOf(usbManager)
        shadowUsb.addOrUpdateUsbDevice(dev, false)
        val skipped = controller.grantUsbPermission(dev, usbManager)
        assertTrue("Expected Skipped, got $skipped", skipped is ShizukuGrantResult.Skipped)
        assertNotNull(controller.status.value.lastGrantSummary)

        // Fast-path: already-permitted device returns Granted(0) without touching binder.
        shadowUsb.addOrUpdateUsbDevice(dev, true)
        val fastPath = controller.grantUsbPermission(dev, usbManager)
        assertEquals(ShizukuGrantResult.Granted(0L), fastPath)
    }
}
