package io.github.seuj09.spdhost.engine

import java.util.Locale

/** Human-readable byte formatting (B / KiB / MiB / GiB). */
fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes < 0L) return "unknown"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1L shl 20 -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
        bytes < 1L shl 30 -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GiB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

/** Human-readable ETA formatting (`18s`, `2m 15s`, `1h 05m`). */
fun formatEta(sec: Long): String {
    val s = sec.coerceAtLeast(1L)
    return when {
        s < 60L -> "${s}s"
        s < 3600L -> {
            val m = s / 60L
            val r = s % 60L
            if (r == 0L) "${m}m" else String.format(Locale.US, "%dm %02ds", m, r)
        }
        else -> {
            val h = s / 3600L
            val m = (s % 3600L) / 60L
            String.format(Locale.US, "%dh %02dm", h, m)
        }
    }
}

/**
 * What the Dump screen shows, folded from `--events` (README "Event channel").
 * `op` events branch on the op field: `dump` carries files/failed/why, a misc
 * op (`misc-reboot`/`set-active`) carries target/ending/backup fields, which
 * are shown as-is and never treated as a dump result.
 */
data class Preflight(
    val files: Int?, val needBytes: Long?, val headroomBytes: Long?, val availBytes: Long?,
    val slot: String?, val tableVerified: Boolean, val ok: Boolean,
) {
    /** Free space is an estimate only when the table was not verified (Debugger #30 leftover 2). */
    fun text(): String {
        val base = "need ${formatBytes(needBytes)} + ${formatBytes(headroomBytes)} headroom, free ${formatBytes(availBytes)}"
        val est = if (tableVerified) "" else " (ESTIMATE: partition table sizes not verified by the device)"
        return (if (ok) "Preflight OK: " else "Preflight REFUSED: ") + base + est + (slot?.let { ", slot $it" } ?: "")
    }
}

data class DumpFile(val name: String, val file: String?, val bytes: Long?, val state: String, val sha256: String?)

data class ProgressState(
    val op: String,
    val name: String,
    val done: Long,
    val total: Long,
    val fraction: Float?,
    val speedMbps: Double?,
    val sampleTimeMs: Long,
    val sampleBytes: Long,
    val etaSec: Long? = null,
) {
    fun summary(): String {
        val pct = fraction?.let { " ${(it * 100f).toInt()}%" } ?: ""
        val spd = speedMbps?.let { String.format(Locale.US, " · %.1f MB/s", it) } ?: ""
        val eta = etaSec?.let { " · ~${formatEta(it)}" } ?: ""
        return "$op $name ${formatBytes(done)} / ${formatBytes(total)}$pct$spd$eta"
    }
}

data class SessionView(
    val hello: String? = null,
    val stage: String? = null,
    val progress: String? = null,
    val progressState: ProgressState? = null,
    val preflight: Preflight? = null,
    val files: List<DumpFile> = emptyList(),
    val dumpResult: String? = null,
    val otherOp: String? = null,
    val rc: Int? = null,
) {
    /** Detected active A/B slot (`"a"` or `"b"`) when preflight reports one. */
    val activeSlot: String?
        get() = preflight?.slot?.lowercase(Locale.US)?.takeIf { it == "a" || it == "b" }
    fun reduce(e: EngineEvent): SessionView = reduce(e, System.currentTimeMillis())

    fun reduce(e: EngineEvent, nowMs: Long): SessionView = when (e.ev) {
        "hello" -> copy(hello = e.summary())
        "stage" -> copy(stage = e["stage"])
        "progress" -> {
            val ps = nextProgress(e, nowMs)
            copy(progress = ps.summary(), progressState = ps)
        }
        "preflight" -> if (e["op"] == "dump") copy(preflight = Preflight(
            e["files"]?.toIntOrNull(), e["need"]?.toLongOrNull(), e["headroom"]?.toLongOrNull(), e["avail"]?.toLongOrNull(),
            e["slot"], e["table_verified"] == "true" || e["table_verified"] == "1", e["ok"] == "true" || e["ok"] == "1",
        )) else this
        "dump-file" -> copy(files = files + DumpFile(e["name"] ?: "?", e["file"], e["bytes"]?.toLongOrNull(), e["state"] ?: "?", e["sha256"]))
        "op" -> when (e["op"]) {
            "dump" -> copy(dumpResult = "dump ${e["state"]}: ${e["files"] ?: "?"} files" +
                (e["failed"]?.let { ", $it failed" } ?: "") + (e["why"]?.let { " ($it)" } ?: ""))
            else -> copy(otherOp = "${e["op"]} ${e["state"]}" + (e["target"]?.let { " target=$it" } ?: "") + (e["why"]?.let { " ($it)" } ?: ""))
        }
        "end" -> copy(rc = e["rc"]?.toIntOrNull())
        else -> this
    }

    /** Short one-line status for the EngineService foreground notification. */
    fun notificationText(): String {
        val pf = preflight?.files
        val fileTag = if (pf != null && pf > 0) " (${files.size}/$pf)" else ""
        return when {
            progressState != null -> "${progressState.summary()}$fileTag"
            stage != null -> "Stage: $stage$fileTag"
            hello != null -> hello
            else -> "Talking to the phone over USB"
        }
    }

    private fun nextProgress(e: EngineEvent, nowMs: Long): ProgressState {
        val op = e["op"] ?: ""
        val name = e["name"] ?: ""
        val done = (e["done"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val total = (e["total"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val fraction = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        val prev = progressState
        if (prev != null && prev.op == op && prev.name == name && done >= prev.sampleBytes) {
            val dt = nowMs - prev.sampleTimeMs
            if (dt >= 250L) {
                val inst = (done - prev.sampleBytes).toDouble() / (dt.toDouble() * 1000.0)
                val smooth = prev.speedMbps?.let { it * 0.6 + inst * 0.4 } ?: inst
                val eta = computeEtaSec(done, total, smooth)
                return ProgressState(op, name, done, total, fraction, smooth, nowMs, done, eta)
            }
            val eta = computeEtaSec(done, total, prev.speedMbps)
            return ProgressState(op, name, done, total, fraction, prev.speedMbps, prev.sampleTimeMs, prev.sampleBytes, eta)
        }
        return ProgressState(op, name, done, total, fraction, null, nowMs, done, null)
    }

    private fun computeEtaSec(done: Long, total: Long, speedMbps: Double?): Long? {
        if (speedMbps == null || speedMbps <= 0.01 || total <= 0L || done >= total) return null
        val remaining = (total - done).coerceAtLeast(0L)
        val sec = kotlin.math.ceil(remaining.toDouble() / (speedMbps * 1_000_000.0)).toLong()
        return sec.coerceIn(1L, 86_400L)
    }
}
