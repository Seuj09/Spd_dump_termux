package io.github.seuj09.spdhost.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors

/** One SAF-picked image or XML staged into app-private noBackupFilesDir/write-stage/. */
data class StagedFile(
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
    val sha256: String,
)

/** Ready-to-review plan paired with its validated `--confirm-plan` command list. */
data class PendingPlan(
    val title: String,
    val plan: ConfirmPlan,
    val execCommands: List<String>,
    val frpPart: String? = null,
)

data class PlanUiState(
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val stagedImage: StagedFile? = null,
    val stagedXml: StagedFile? = null,
    val activePlan: PendingPlan? = null,
)

/**
 * Offline P2 staging and `libspdhost.so plan` runner (never opens USB).
 * Held by [io.github.seuj09.spdhost.SpdhostApp] so staged files and pending
 * plan review dialogs survive Activity recreation.
 */
class PlanRunner(private val ctx: Context) {
    private val _state = MutableStateFlow(PlanUiState())
    val state: StateFlow<PlanUiState> = _state.asStateFlow()

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "plan-runner").apply { isDaemon = true }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun dismissPlan() = _state.update { it.copy(activePlan = null) }

    fun clearStagedImage() = _state.update { it.copy(stagedImage = null) }

    fun clearStagedXml() = _state.update { it.copy(stagedXml = null) }

    /** Copies a SAF-picked image into private write-stage/ while computing SHA-256. */
    fun stageImage(uri: Uri) = stageAsync(uri, isXml = false)

    /** Copies a SAF-picked repartition XML into private write-stage/ while computing SHA-256. */
    fun stageXml(uri: Uri) = stageAsync(uri, isXml = true)

    private fun stageAsync(uri: Uri, isXml: Boolean) {
        _state.update { it.copy(busy = true, status = "Staging file…", error = null) }
        worker.execute {
            runCatching {
                stageUri(ctx, uri, if (isXml) "xml" else "img") { bytes ->
                    _state.update { it.copy(status = "Staging… ${formatBytes(bytes)}") }
                }
            }.onSuccess { staged ->
                _state.update {
                    if (isXml) it.copy(busy = false, status = null, error = null, stagedXml = staged)
                    else it.copy(busy = false, status = null, error = null, stagedImage = staged)
                }
            }.onFailure { e ->
                _state.update { it.copy(busy = false, status = null, error = "Stage failed: ${e.message}") }
            }
        }
    }

    /**
     * Runs offline `libspdhost.so [opts] plan <commands>` and opens the review
     * dialog with the parsed [ConfirmPlan] and its `--confirm-plan` exec argv.
     */
    fun generatePlan(title: String, templateCommands: List<String>, frpPart: String? = null) {
        _state.update { it.copy(busy = true, status = "Generating plan…", error = null, activePlan = null) }
        worker.execute {
            val outcome = buildPlan(ctx, title, templateCommands, frpPart)
            _state.update {
                when (outcome) {
                    is PlanOutcome.Ready -> it.copy(busy = false, status = null, error = null, activePlan = outcome.pending)
                    is PlanOutcome.Failed -> it.copy(busy = false, status = null, error = outcome.reason, activePlan = null)
                }
            }
        }
    }

    sealed interface PlanOutcome {
        data class Ready(val pending: PendingPlan) : PlanOutcome
        data class Failed(val reason: String) : PlanOutcome
    }

    companion object {
        private const val PLAN_TIMEOUT_MS = 30_000L
        private const val STAGE_PRUNE_AGE_MS = 60L * 60L * 1000L

        fun stateDir(ctx: Context): File = File(ctx.noBackupFilesDir, "spdhost-state")
        fun stageDir(ctx: Context): File = File(ctx.noBackupFilesDir, "write-stage")

        /** Streams [uri] into app-private `noBackupFilesDir/write-stage/` with SHA-256. */
        fun stageUri(
            ctx: Context,
            uri: Uri,
            extHint: String = "img",
            onProgress: (Long) -> Unit = {},
        ): StagedFile {
            val dir = stageDir(ctx)
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IllegalStateException("cannot create staging dir ${dir.path}")
            }
            pruneOldStageFiles(dir)
            val display = queryDisplayName(ctx, uri) ?: "staged.$extHint"
            val safe = display.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "staged.$extHint" }
            val out = File(dir, "s${System.currentTimeMillis()}-$safe")
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastReport = 0L
            val input = ctx.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("cannot open picked file")
            try {
                input.use { src ->
                    out.outputStream().use { dst ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val r = src.read(buf)
                            if (r < 0) break
                            md.update(buf, 0, r)
                            dst.write(buf, 0, r)
                            total += r
                            if (total - lastReport >= (4L shl 20)) {
                                lastReport = total
                                onProgress(total)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                out.delete()
                throw t
            }
            onProgress(total)
            val sha = md.digest().joinToString("") { "%02x".format(Locale.US, it) }
            return StagedFile(out, display, total, sha)
        }

        /** Offline `libspdhost.so plan` execution (no USB opened, 30s timeout). */
        fun buildPlan(
            ctx: Context,
            title: String,
            templateCommands: List<String>,
            frpPart: String? = null,
        ): PlanOutcome {
            val core = CoreRunner.corePath(ctx)
            if (!core.isFile) return PlanOutcome.Failed("native core is not packaged in this APK")
            val argv = try {
                EngineArgv.plan(core.path, templateCommands)
            } catch (e: Exception) {
                return PlanOutcome.Failed(e.message ?: "invalid plan commands")
            }
            for (d in SessionArgs.dirsToCreate(templateCommands)) {
                val f = File(d)
                if (!f.isDirectory && !f.mkdirs()) return PlanOutcome.Failed("cannot create $d")
            }
            return try {
                val pb = ProcessBuilder(argv).redirectErrorStream(false)
                CoreEnv.sanitize(pb.environment())
                CoreEnv.applyPlanEnv(pb.environment(), stateDir(ctx), frpPart)
                val p = pb.start()
                p.outputStream.close()
                val out = StringBuffer()
                val err = StringBuffer()
                val rOut = Thread { runCatching { p.inputStream.bufferedReader().use { out.append(it.readText()) } } }
                    .apply { isDaemon = true; start() }
                val rErr = Thread { runCatching { p.errorStream.bufferedReader().use { err.append(it.readText().takeLast(8192)) } } }
                    .apply { isDaemon = true; start() }
                var rc: Int? = null
                val waiter = Thread { rc = runCatching { p.waitFor() }.getOrNull() }
                    .apply { isDaemon = true; start() }
                waiter.join(PLAN_TIMEOUT_MS)
                val done = !waiter.isAlive
                if (!done) p.destroy()
                rOut.join(1_000)
                rErr.join(1_000)
                if (!done) return PlanOutcome.Failed("plan timed out after ${PLAN_TIMEOUT_MS / 1000}s")
                if (rc != 0) {
                    val msg = err.toString().trim().ifEmpty { "plan failed (rc=$rc)" }
                    return PlanOutcome.Failed(msg)
                }
                val parsed = PlanParser.parse(out.toString())
                val exec = EngineArgv.withConfirmPlan(templateCommands, parsed.planSha256)
                PlanOutcome.Ready(PendingPlan(title, parsed, exec, frpPart))
            } catch (e: Exception) {
                PlanOutcome.Failed("${e.javaClass.simpleName}: ${e.message}")
            }
        }

        private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

        private fun pruneOldStageFiles(dir: File) {
            val cutoff = System.currentTimeMillis() - STAGE_PRUNE_AGE_MS
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) f.delete()
            }
        }
    }
}
