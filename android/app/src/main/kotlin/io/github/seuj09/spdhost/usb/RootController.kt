// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost.usb

import android.content.Context
import io.github.seuj09.spdhost.engine.Caps
import io.github.seuj09.spdhost.engine.CoreEnv
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.RootEngineSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

enum class RootProbeState { UNKNOWN, PROBING, AVAILABLE, UNAVAILABLE }

data class RootUsbDevice(
    val bus: Int,
    val dev: Int,
    val vid: String,
    val pid: String,
    val speed: String,
    val product: String,
) {
    val vidPid: String get() = "${vid.lowercase(Locale.US)}:${pid.lowercase(Locale.US)}"
    val isSprd: Boolean get() = vid.equals("1782", ignoreCase = true)
    val isBrom: Boolean get() = isSprd && pid.equals("4d00", ignoreCase = true)
    val isDiag: Boolean get() = isSprd && pid.equals("4d03", ignoreCase = true)
}

data class RootStatus(
    val state: RootProbeState = RootProbeState.UNKNOWN,
    val suProvider: String? = null,
    val selinuxCoreOk: Boolean = false,
    val useMountMaster: Boolean = false,
    val appUid: Int = -1,
    val packageName: String = "",
    val error: String? = null,
    val scanningUsb: Boolean = false,
    val devices: List<RootUsbDevice> = emptyList(),
    val lastScanMs: Long = 0L,
)

/**
 * Opt-in Root Direct USB environment probe and `/dev/bus/usb` scanner.
 * Never called automatically at app startup so No-Root users never see
 * unsolicited `su` permission prompts.
 */
class RootController(private val ctx: Context) {
    private val _status = MutableStateFlow(RootStatus())
    val status: StateFlow<RootStatus> = _status.asStateFlow()

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "root-ctrl").apply { isDaemon = true }
    }

    /**
     * Probes `su -v`/`su -V`, `id -u` == 0, and SELinux execution of
     * `libspdhost.so caps` under root. Never runs on the main thread.
     */
    fun probe(coreBinary: File? = null) {
        val core = coreBinary ?: CoreRunner.corePath(ctx)
        val myUid = android.os.Process.myUid()
        val pkg = ctx.packageName
        _status.update {
            it.copy(
                state = RootProbeState.PROBING,
                appUid = myUid,
                packageName = pkg,
                error = null,
            )
        }
        worker.execute {
            val provider = detectSuProvider()
            var mountMaster = true
            var idRes = runCmd(suArgv(useMountMaster = true, "id -u"), timeoutMs = SU_PROMPT_TIMEOUT_MS)
            if ((idRes.exitCode != 0 || idRes.stdout.trim() != "0") &&
                !idRes.timedOut &&
                idRes.error == null &&
                !isPermissionDeniedError(idRes.stderr, idRes.exitCode)
            ) {
                mountMaster = false
                idRes = runCmd(suArgv(useMountMaster = false, "id -u"), timeoutMs = SU_PROMPT_TIMEOUT_MS)
            }
            if (idRes.exitCode != 0 || idRes.stdout.trim() != "0") {
                val reason = formatRootDeniedHint(
                    provider = provider,
                    stderr = idRes.stderr,
                    exitCode = idRes.exitCode,
                    timedOut = idRes.timedOut,
                    error = idRes.error,
                    packageName = pkg,
                )
                _status.update {
                    it.copy(
                        state = RootProbeState.UNAVAILABLE,
                        suProvider = provider,
                        selinuxCoreOk = false,
                        useMountMaster = false,
                        appUid = myUid,
                        packageName = pkg,
                        error = reason,
                    )
                }
                return@execute
            }

            if (!core.isFile) {
                _status.update {
                    it.copy(
                        state = RootProbeState.UNAVAILABLE,
                        suProvider = provider ?: "su",
                        selinuxCoreOk = false,
                        useMountMaster = mountMaster,
                        appUid = myUid,
                        packageName = pkg,
                        error = "Native core binary missing: ${core.path}",
                    )
                }
                return@execute
            }

            val capsCmd = "${RootEngineSession.posixQuote(core.absolutePath)} caps"
            var capsRes = runCmd(suArgv(mountMaster, capsCmd), timeoutMs = CMD_TIMEOUT_MS)
            var capsOk = capsRes.exitCode == 0 &&
                (Caps.parse(capsRes.stdout) != null || capsRes.stdout.contains("cap="))
            if (!capsOk && mountMaster && !capsRes.timedOut && capsRes.error == null &&
                !isPermissionDeniedError(capsRes.stderr, capsRes.exitCode)
            ) {
                val fallback = runCmd(suArgv(false, capsCmd), timeoutMs = CMD_TIMEOUT_MS)
                val fbOk = fallback.exitCode == 0 &&
                    (Caps.parse(fallback.stdout) != null || fallback.stdout.contains("cap="))
                if (fbOk) {
                    mountMaster = false
                    capsRes = fallback
                    capsOk = true
                }
            }
            if (!capsOk) {
                val detail = capsRes.stderr.trim().ifEmpty {
                    capsRes.error ?: "exit ${capsRes.exitCode ?: "timeout"}"
                }
                _status.update {
                    it.copy(
                        state = RootProbeState.UNAVAILABLE,
                        suProvider = provider ?: "su",
                        selinuxCoreOk = false,
                        useMountMaster = mountMaster,
                        appUid = myUid,
                        packageName = pkg,
                        error = "Root OK, but SELinux blocked libspdhost.so caps ($detail)",
                    )
                }
                return@execute
            }

            _status.update {
                it.copy(
                    state = RootProbeState.AVAILABLE,
                    suProvider = provider ?: "su",
                    selinuxCoreOk = true,
                    useMountMaster = mountMaster,
                    appUid = myUid,
                    packageName = pkg,
                    error = null,
                )
            }
        }
    }

    /**
     * Scans live USB devices under root via `libspdhost.so usb-scan`
     * (falling back to `/sys/bus/usb/devices` if the packaged core predates
     * `usb-scan`). Never opens any Android UsbManager permission dialog.
     */
    fun scanUsb(coreBinary: File? = null) {
        val core = coreBinary ?: CoreRunner.corePath(ctx)
        val useMountMaster = _status.value.useMountMaster
        _status.update { it.copy(scanningUsb = true) }
        worker.execute {
            val now = System.currentTimeMillis()
            if (core.isFile) {
                val cmd = "${RootEngineSession.posixQuote(core.absolutePath)} usb-scan"
                val res = runCmd(suArgv(useMountMaster, cmd), timeoutMs = CMD_TIMEOUT_MS)
                if (res.exitCode == 0) {
                    val parsed = parseUsbScanOutput(res.stdout)
                    _status.update {
                        it.copy(
                            scanningUsb = false,
                            devices = parsed,
                            lastScanMs = now,
                            error = null,
                        )
                    }
                    return@execute
                }
            }
            val sysfsRes = runCmd(suArgv(useMountMaster, SYSFS_USB_SCAN_SCRIPT), timeoutMs = CMD_TIMEOUT_MS)
            if (sysfsRes.exitCode == 0) {
                val parsed = parseUsbScanOutput(sysfsRes.stdout)
                _status.update {
                    it.copy(
                        scanningUsb = false,
                        devices = parsed,
                        lastScanMs = now,
                        error = null,
                    )
                }
            } else {
                val msg = sysfsRes.stderr.trim().ifEmpty {
                    sysfsRes.error ?: "USB scan failed (exit ${sysfsRes.exitCode ?: "timeout"})"
                }
                _status.update {
                    it.copy(
                        scanningUsb = false,
                        lastScanMs = now,
                        error = msg,
                    )
                }
            }
        }
    }

    private fun detectSuProvider(): String? {
        val v = runCmd(listOf("su", "-v"), timeoutMs = 4_000L)
        val outV = v.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (v.exitCode == 0 && outV.isNotEmpty()) return normalizeSuProvider(outV)
        val capV = runCmd(listOf("su", "-V"), timeoutMs = 4_000L)
        val outCapV = capV.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (capV.exitCode == 0 && outCapV.isNotEmpty()) return normalizeSuProvider(outCapV)
        return null
    }

    private data class CmdResult(
        val exitCode: Int?,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean = false,
        val error: String? = null,
    )

    private fun runCmd(argv: List<String>, timeoutMs: Long): CmdResult = try {
        val pb = ProcessBuilder(argv).redirectErrorStream(false)
        CoreEnv.sanitize(pb.environment())
        val p = pb.start()
        p.outputStream.close()
        val out = StringBuffer()
        val err = StringBuffer()
        val rOut = Thread { runCatching { p.inputStream.bufferedReader().use { out.append(it.readText().take(65536)) } } }
            .apply { name = "root-out"; isDaemon = true; start() }
        val rErr = Thread { runCatching { p.errorStream.bufferedReader().use { err.append(it.readText().take(8192)) } } }
            .apply { name = "root-err"; isDaemon = true; start() }
        var rc: Int? = null
        val waiter = Thread { rc = runCatching { p.waitFor() }.getOrNull() }
            .apply { name = "root-wait"; isDaemon = true; start() }
        waiter.join(timeoutMs)
        val timedOut = waiter.isAlive
        if (timedOut) p.destroy()
        rOut.join(1_000L)
        rErr.join(1_000L)
        CmdResult(if (timedOut) null else rc, out.toString(), err.toString(), timedOut = timedOut)
    } catch (e: Exception) {
        CmdResult(null, "", "", error = e.message ?: e.javaClass.simpleName)
    }

    companion object {
        private const val SU_PROMPT_TIMEOUT_MS = 20_000L
        private const val CMD_TIMEOUT_MS = 10_000L

        /** Builds `su` argv, optionally passing `--mount-master` for Magisk/KSU global mount namespace. */
        fun suArgv(useMountMaster: Boolean, command: String): List<String> =
            if (useMountMaster) listOf("su", "--mount-master", "-c", command)
            else listOf("su", "-c", command)

        /** True when `su` rejected execution due to root policy / permission denial (not an unsupported flag). */
        fun isPermissionDeniedError(stderr: String, exitCode: Int?): Boolean {
            if (exitCode == 13) return true
            val low = stderr.lowercase(Locale.US)
            return low.contains("permission denied") ||
                low.contains("denied") ||
                low.contains("not allowed") ||
                low.contains("rejected")
        }

        /** Produces actionable user guidance for root denial across Magisk v30+/31+, KernelSU, and APatch. */
        fun formatRootDeniedHint(
            provider: String?,
            stderr: String,
            exitCode: Int?,
            timedOut: Boolean,
            error: String?,
            packageName: String,
        ): String {
            val pkg = packageName.ifBlank { "io.github.seuj09.spdhost" }
            if (timedOut) {
                return "Root request timed out — check Magisk / KernelSU / APatch prompt or pre-authorize $pkg in your root manager."
            }
            if (error != null) {
                return "su not available: $error"
            }
            val p = provider.orEmpty()
            return when {
                p.contains("MAGISK", ignoreCase = true) ->
                    "Root denied by $p. On Magisk v31.1+/Android 15 (or DenyList), open Magisk -> Superuser -> manually enable $pkg (and remove it from DenyList), then tap Re-probe Root."
                p.contains("KernelSU", ignoreCase = true) ||
                    p.contains("KSU", ignoreCase = true) ||
                    p.contains("APatch", ignoreCase = true) ->
                    "Root denied by $p. Open its Manager -> Superuser -> allow $pkg, then tap Re-probe Root."
                else -> {
                    val detail = stderr.trim().ifEmpty { "exit ${exitCode ?: "?"}" }
                    "Root denied ($detail). Allow $pkg in your root manager, then tap Re-probe Root."
                }
            }
        }

        private val KEY_TOKEN = Regex("""(?:^|\s)(bus|dev|vid|pid|speed|mfg|prod|tag|role)=""")

        private const val SYSFS_USB_SCAN_SCRIPT =
            "for d in /sys/bus/usb/devices/*; do " +
                "[ -f \"\$d/idVendor\" ] && [ -f \"\$d/idProduct\" ] || continue; " +
                "b=\$(cat \"\$d/busnum\" 2>/dev/null || echo 0); " +
                "n=\$(cat \"\$d/devnum\" 2>/dev/null || echo 0); " +
                "v=\$(cat \"\$d/idVendor\" 2>/dev/null); " +
                "p=\$(cat \"\$d/idProduct\" 2>/dev/null); " +
                "s=\$(cat \"\$d/speed\" 2>/dev/null || echo unknown); " +
                "pr=\$(cat \"\$d/product\" 2>/dev/null | tr '\n\r' '  '); " +
                "printf 'bus=%s dev=%s vid=%s pid=%s speed=%s prod=%s\n' \"\$b\" \"\$n\" \"\$v\" \"\$p\" \"\$s\" \"\$pr\"; " +
                "done"

        fun normalizeSuProvider(raw: String): String {
            val s = raw.trim()
            return when {
                s.contains("MAGISK", ignoreCase = true) -> s
                s.contains("KernelSU", ignoreCase = true) || s.contains("KSU", ignoreCase = true) -> s
                s.contains("APatch", ignoreCase = true) -> s
                else -> s.ifEmpty { "su" }
            }
        }

        /**
         * Pure parser for `libspdhost.so usb-scan` output lines of the form:
         * `bus=1 dev=4 vid=1782 pid=4d00 speed=high mfg=Spreadtrum prod=SPRD U2S Diag`
         * Handles optional `mfg=`, quoted or unquoted multi-word `prod=`, and leading zeros.
         */
        fun parseUsbScanOutput(text: String): List<RootUsbDevice> {
            val out = ArrayList<RootUsbDevice>()
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val matches = KEY_TOKEN.findAll(line).toList()
                if (matches.isEmpty()) continue
                val fields = HashMap<String, String>(matches.size * 2)
                for (idx in matches.indices) {
                    val m = matches[idx]
                    val key = m.groupValues[1]
                    val valStart = m.range.last + 1
                    val valEnd = if (idx + 1 < matches.size) matches[idx + 1].range.first else line.length
                    val rawVal = line.substring(valStart, valEnd).trim()
                    val unquoted = if (rawVal.length >= 2 && rawVal.startsWith("\"") && rawVal.endsWith("\"")) {
                        rawVal.substring(1, rawVal.length - 1)
                    } else {
                        rawVal
                    }
                    fields[key] = unquoted
                }
                val bus = fields["bus"]?.toIntOrNull() ?: continue
                val dev = fields["dev"]?.toIntOrNull() ?: continue
                val vidRaw = fields["vid"]?.removePrefix("0x")?.removePrefix("0X")?.trim() ?: continue
                val pidRaw = fields["pid"]?.removePrefix("0x")?.removePrefix("0X")?.trim() ?: continue
                if (vidRaw.isEmpty() || pidRaw.isEmpty()) continue
                if (!vidRaw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) continue
                if (!pidRaw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) continue
                val vid = vidRaw.lowercase(Locale.US).padStart(4, '0')
                val pid = pidRaw.lowercase(Locale.US).padStart(4, '0')
                val speed = fields["speed"].orEmpty().ifBlank { "unknown" }
                val product = fields["prod"].orEmpty().trim()
                out += RootUsbDevice(
                    bus = bus,
                    dev = dev,
                    vid = vid,
                    pid = pid,
                    speed = speed,
                    product = product,
                )
            }
            return out.sortedWith(compareBy<RootUsbDevice> { it.bus }.thenBy { it.dev })
        }
    }
}
