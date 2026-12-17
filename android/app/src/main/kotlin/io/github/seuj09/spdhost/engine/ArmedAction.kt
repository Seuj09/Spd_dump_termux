package io.github.seuj09.spdhost.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * An action armed before plugging in the BROM phone (Arm-and-Wait mode).
 * The instant [io.github.seuj09.spdhost.usb.UsbBroker] transitions to
 * [io.github.seuj09.spdhost.usb.UsbState.Opened], the app atomically consumes
 * the armed action and launches [EngineService].
 */
data class ArmedAction(
    val label: String,
    val commands: List<String>,
    val frpPart: String? = null,
    val armedAtMs: Long = System.currentTimeMillis(),
    val expiresAtEpochSec: Long? = null,
) {
    /** True when this armed action carries an expiry timestamp that has elapsed. */
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        val exp = expiresAtEpochSec ?: return false
        return nowEpochSec >= exp
    }
}

/** Process-wide holder for Arm-and-Wait BROM mode (pure Kotlin, JVM-testable). */
class ArmController {
    private val _armed = MutableStateFlow<ArmedAction?>(null)
    val armed: StateFlow<ArmedAction?> = _armed.asStateFlow()

    fun arm(
        label: String,
        commands: List<String>,
        frpPart: String? = null,
        expiresAtEpochSec: Long? = null,
    ) {
        EngineArgv.validate(commands)
        _armed.value = ArmedAction(label, commands, frpPart, expiresAtEpochSec = expiresAtEpochSec)
    }

    fun cancel() {
        _armed.value = null
    }

    /** Atomically consumes and clears the armed action, returning null if none was armed or if expired. */
    fun consumeIfArmed(nowEpochSec: Long = System.currentTimeMillis() / 1000L): ArmedAction? {
        while (true) {
            val cur = _armed.value ?: return null
            if (_armed.compareAndSet(cur, null)) {
                return if (cur.isExpired(nowEpochSec)) null else cur
            }
        }
    }
}
