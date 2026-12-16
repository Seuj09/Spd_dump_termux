package io.github.seuj09.spdhost.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Which exec_addr no-verify stub to load before FDL1.
 * Default [PRIMARY] preserves E2 golden traces byte-identically.
 */
enum class HexMode(val label: String, val subtitle: String) {
    PRIMARY("Primary stub", "Default chip exec_addr stub"),
    ALT("Alternate stub", "Use stub_alt if primary hangs"),
    NONE("No stub", "Skip exec_addr (unlocked / signed FDLs)"),
}

/**
 * Persisted compatibility & session options (Android App v1.0.0).
 * All default values match E2 golden argv traces with zero extra flags.
 */
data class SessionOptions(
    val hexMode: HexMode = HexMode.PRIMARY,
    val execAddr2: Boolean = false,
    val noLineState: Boolean = false,
    val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    /** 0 = auto (core picks 0xf800 on high-speed / UFS), or multiple of 2048 in 2048..63488. */
    val stepBytes: Int = 0,
    /** CLI default is keep_charge=1; only false emits explicit `keep_charge 0`. */
    val keepCharge: Boolean = true,
    val ending: SessionArgs.Ending = SessionArgs.Ending.RESET,
) {
    val isDefaultTransport: Boolean
        get() = hexMode == HexMode.PRIMARY &&
            !execAddr2 &&
            !noLineState &&
            timeoutMs == DEFAULT_TIMEOUT_MS &&
            stepBytes == 0 &&
            keepCharge

    fun activeOverridesSummary(): String? {
        val parts = ArrayList<String>()
        if (hexMode != HexMode.PRIMARY) parts += "stub=${hexMode.name.lowercase(Locale.US)}"
        if (execAddr2 && hexMode != HexMode.NONE) parts += "exec_addr2"
        if (noLineState) parts += "no-line-state"
        if (timeoutMs != DEFAULT_TIMEOUT_MS) parts += "timeout=${timeoutMs}ms"
        if (stepBytes > 0) parts += "step=${stepBytes / 1024}K"
        if (!keepCharge) parts += "keep_charge=0"
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 3000
        const val MIN_TIMEOUT_MS = 100
        const val MAX_TIMEOUT_MS = 600_000
        const val MIN_STEP_BYTES = 2048
        const val MAX_STEP_BYTES = 0xf800 // 63488, max multiple of 0x800 accepted by CLI

        val TIMEOUT_PRESETS = listOf(1500, 3000, 5000, 10_000, 30_000)
        val STEP_PRESETS = listOf(0, 2048, 4096, 8192, 16384, 32768, 0xf800)

        fun clampTimeout(ms: Int): Int = ms.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

        fun isValidStep(bytes: Int): Boolean =
            bytes == 0 || (bytes in MIN_STEP_BYTES..MAX_STEP_BYTES && bytes % MIN_STEP_BYTES == 0)

        fun sanitizeStep(bytes: Int): Int = when {
            bytes <= 0 -> 0
            else -> (bytes.coerceIn(MIN_STEP_BYTES, MAX_STEP_BYTES) / MIN_STEP_BYTES) * MIN_STEP_BYTES
        }
    }
}

/** SharedPreferences-backed holder for [SessionOptions] in [io.github.seuj09.spdhost.SpdhostApp]. */
class SessionOptionsRepo(private val ctx: Context) {
    private val prefs by lazy { ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val _state = MutableStateFlow(load())
    val state: StateFlow<SessionOptions> = _state.asStateFlow()

    fun update(transform: (SessionOptions) -> SessionOptions) {
        val next = normalize(transform(_state.value))
        _state.update { next }
        save(next)
    }

    fun resetDefaults() {
        val def = SessionOptions()
        _state.value = def
        save(def)
    }

    private fun normalize(o: SessionOptions): SessionOptions = o.copy(
        timeoutMs = SessionOptions.clampTimeout(o.timeoutMs),
        stepBytes = SessionOptions.sanitizeStep(o.stepBytes),
    )

    private fun load(): SessionOptions {
        val hex = runCatching { HexMode.valueOf(prefs.getString(KEY_HEX_MODE, HexMode.PRIMARY.name)!!) }
            .getOrDefault(HexMode.PRIMARY)
        val end = runCatching { SessionArgs.Ending.valueOf(prefs.getString(KEY_ENDING, SessionArgs.Ending.RESET.name)!!) }
            .getOrDefault(SessionArgs.Ending.RESET)
        return normalize(
            SessionOptions(
                hexMode = hex,
                execAddr2 = prefs.getBoolean(KEY_EXEC_ADDR2, false),
                noLineState = prefs.getBoolean(KEY_NO_LINE_STATE, false),
                timeoutMs = prefs.getInt(KEY_TIMEOUT_MS, SessionOptions.DEFAULT_TIMEOUT_MS),
                stepBytes = prefs.getInt(KEY_STEP_BYTES, 0),
                keepCharge = prefs.getBoolean(KEY_KEEP_CHARGE, true),
                ending = end,
            )
        )
    }

    private fun save(o: SessionOptions) {
        prefs.edit()
            .putString(KEY_HEX_MODE, o.hexMode.name)
            .putBoolean(KEY_EXEC_ADDR2, o.execAddr2)
            .putBoolean(KEY_NO_LINE_STATE, o.noLineState)
            .putInt(KEY_TIMEOUT_MS, o.timeoutMs)
            .putInt(KEY_STEP_BYTES, o.stepBytes)
            .putBoolean(KEY_KEEP_CHARGE, o.keepCharge)
            .putString(KEY_ENDING, o.ending.name)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "spdhost_prefs"
        private const val KEY_HEX_MODE = "opt_hex_mode"
        private const val KEY_EXEC_ADDR2 = "opt_exec_addr2"
        private const val KEY_NO_LINE_STATE = "opt_no_line_state"
        private const val KEY_TIMEOUT_MS = "opt_timeout_ms"
        private const val KEY_STEP_BYTES = "opt_step_bytes"
        private const val KEY_KEEP_CHARGE = "opt_keep_charge"
        private const val KEY_ENDING = "opt_ending"
    }
}
