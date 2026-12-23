package io.github.seuj09.spdhost.ui

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Maps raw Java/HTTP/core error messages into plain, user-friendly status text
 * so end users see actionable guidance ("check your internet connection") instead
 * of cryptic HTTP codes or Java exception names. Full technical details remain
 * available in the Session & USB Logs sheet.
 */
object UserMessages {
    /** Clean English singular/plural formatting (e.g. `1 file`, `3 files`). */
    fun plural(count: Int, singular: String, pluralForm: String = "${singular}s"): String =
        "$count ${if (count == 1) singular else pluralForm}"

    /** Friendly message for GitHub update checks and online FDL downloads. */
    fun networkError(t: Throwable, fallback: String = "Couldn't connect — check your internet connection and try again."): String {
        val msg = t.message.orEmpty()
        return when {
            t is UnknownHostException || t is ConnectException || t is NoRouteToHostException ->
                "Can't reach GitHub — check your internet connection and try again."
            t is SocketTimeoutException ->
                "Connection timed out — check your internet signal and try again."
            t is SSLException ->
                "Secure connection failed — check your phone's date & time or network."
            msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("Network is unreachable", ignoreCase = true) ||
                msg.contains("Software caused connection abort", ignoreCase = true) ||
                msg.contains("Connection reset", ignoreCase = true) ->
                "Can't reach GitHub — check your internet connection and try again."
            msg.contains("timed out", ignoreCase = true) ->
                "Connection timed out — check your internet signal and try again."
            msg.contains("untrusted", ignoreCase = true) ->
                "Blocked an untrusted download link for safety."
            msg.contains("sha256", ignoreCase = true) || msg.contains("pinned", ignoreCase = true) ->
                "Downloaded file failed the integrity check — nothing was changed. Try again."
            msg.contains("Too many redirects", ignoreCase = true) ->
                "Download link redirected too many times — try again later."
            t is IOException && msg.startsWith("HTTP_CODE:") ->
                httpStatusError(msg.removePrefix("HTTP_CODE:").trim().toIntOrNull() ?: 0)
            msg.contains("HTTP 403") || msg.contains("HTTP 429") ->
                httpStatusError(429)
            msg.contains("HTTP 404") ->
                httpStatusError(404)
            msg.contains("HTTP 5") ->
                httpStatusError(503)
            else -> fallback
        }
    }

    /** Friendly explanation for an HTTP response status from GitHub. */
    fun httpStatusError(code: Int): String = when (code) {
        403, 429 -> "GitHub is limiting requests right now — wait a few minutes and try again."
        404 -> "Update file wasn't found on GitHub — check Releases for a newer build."
        in 500..599 -> "GitHub is temporarily unavailable — try again in a moment."
        in 400..499 -> "Couldn't fetch update info from GitHub — try again later."
        else -> "Couldn't reach GitHub — check your internet connection and try again."
    }

    /** Friendly explanation for core `plan` refusals & engine failures. */
    fun planError(raw: String): String {
        val low = raw.lowercase()
        return when {
            "table-last" in low || "no saved partition table" in low ->
                "Read the partition table first so writes can be verified against your phone."
            "a/b pair" in low || "explicit slot" in low ->
                "This partition has A/B slots — pick the exact _a or _b slot."
            "timed out" in low ->
                "Plan check timed out — try again."
            "not packaged" in low ->
                "Flashing core is missing from this APK build."
            "cannot read" in low || "no such file" in low ->
                "Selected file couldn't be read — pick the file again."
            else -> raw.trim().ifEmpty { "Couldn't prepare this action — check the Logs for details." }
        }
    }

    /** Friendly pass/fail summary for completed engine sessions. */
    fun sessionSummary(rc: Int?, stopped: Boolean, logTail: List<String>, okFiles: Int = 0): String {
        if (stopped) return "Stopped by user."
        if (rc == 0) {
            return when {
                okFiles > 0 -> "Done — ${plural(okFiles, "partition")} saved & verified."
                else -> "Done — completed cleanly."
            }
        }
        val joined = logTail.takeLast(12).joinToString("\n").lowercase()
        return when {
            "no such device" in joined || "disconnected" in joined || "broken pipe" in joined || "enodev" in joined ->
                "Phone disconnected mid-session — check your USB OTG cable and retry."
            "timeout" in joined || "timed out" in joined ->
                "Phone didn't respond in time — power it off, hold the boot key, and plug OTG again."
            "table-last" in joined || "table differs" in joined ->
                "Partition table changed or wasn't read yet — read the partition table and try again."
            "not enough free space" in joined ->
                "Not enough free storage on this host phone — free up space and retry."
            "fdl" in joined && ("refusing" in joined || "wrong" in joined || "mismatch" in joined) ->
                "Loader mismatch — make sure the selected model matches your phone's chip."
            "confirm-plan" in joined && "expired" in joined ->
                "The safety plan expired — review and confirm a fresh plan."
            "libusb_wrap_sys_device" in joined || "libusb_error_io" in joined || "initial usb descriptor failed" in joined ->
                "USB handle expired before transfer started — replug in BROM mode (or use Arm & Wait) and retry."
            "claim interface" in joined && "busy" in joined ->
                "USB interface is busy — unplug the phone, replug into download mode, and retry."
            "root denied" in joined ->
                "Root access was denied — grant spdhost in Magisk / KernelSU / APatch Manager and retry."
            "permission" in joined ->
                "USB permission was denied — unplug, plug back in, and tap Allow."
            rc == null -> "Session didn't finish cleanly — check Logs for details."
            else -> "Session failed — open Logs for full technical details."
        }
    }
}
