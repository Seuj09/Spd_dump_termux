package io.github.seuj09.spdhost.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.seuj09.spdhost.ui.UserMessages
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

/** Batch of SAF-picked images staged into `write-stage/batch/` for `write-files`. */
data class StagedBatch(
    val dir: File,
    val files: List<StagedFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
}

/** Ready-to-review plan paired with its validated `--confirm-plan` command list. */
data class PendingPlan(
    val title: String,
    val plan: ConfirmPlan,
    val execCommands: List<String>,
    val frpPart: String? = null,
)

/** Validation preview of a staged repartition XML (mirrors flash.sh repartition_xml_preview). */
data class XmlPreview(
    val ok: Boolean,
    val entryCount: Int = 0,
    val partitionNames: List<String> = emptyList(),
    val error: String? = null,
)

data class PlanUiState(
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val info: String? = null,
    val stagedImage: StagedFile? = null,
    val stagedXml: StagedFile? = null,
    val xmlPreview: XmlPreview? = null,
    val stagedBatch: StagedBatch? = null,
    val activePlan: PendingPlan? = null,
)

/**
 * Offline P2/V1.0 staging and `libspdhost.so plan` runner (never opens USB).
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

    fun clearInfo() = _state.update { it.copy(info = null) }

    fun dismissPlan() = _state.update { it.copy(activePlan = null) }

    fun clearStagedImage() {
        val prev = _state.value.stagedImage
        _state.update { it.copy(stagedImage = null) }
        prev?.file?.let { f -> worker.execute { runCatching { f.delete() } } }
    }

    fun clearStagedXml() {
        val prev = _state.value.stagedXml
        _state.update { it.copy(stagedXml = null, xmlPreview = null) }
        prev?.file?.let { f -> worker.execute { runCatching { f.delete() } } }
    }

    fun clearStagedBatch() {
        val prev = _state.value.stagedBatch
        _state.update { it.copy(stagedBatch = null) }
        prev?.dir?.let { d -> worker.execute { runCatching { d.deleteRecursively() } } }
    }

    /** Prunes orphaned files in `write-stage/` (called on app startup). */
    fun pruneStaleStaging() {
        worker.execute {
            runCatching {
                val dir = stageDir(ctx)
                if (dir.isDirectory) {
                    val cur = _state.value
                    val keep = buildSet {
                        cur.stagedImage?.file?.canonicalPath?.let(::add)
                        cur.stagedXml?.file?.canonicalPath?.let(::add)
                        cur.stagedBatch?.dir?.canonicalPath?.let(::add)
                    }
                    dir.listFiles()?.forEach { f ->
                        val p = runCatching { f.canonicalPath }.getOrNull()
                        if (p == null || p !in keep) {
                            if (f.isDirectory) f.deleteRecursively() else f.delete()
                        }
                    }
                }
            }
        }
    }

    /** Called when an engine session finishes: frees staged write files on clean completion and prunes stale staging. */
    fun onSessionFinished(commands: List<String>, rc: Int?) {
        if (rc == 0 && "--confirm-plan" in commands) {
            if ("write-part" in commands) clearStagedImage()
            if ("repartition" in commands) clearStagedXml()
            if ("write-files" in commands) clearStagedBatch()
        }
        pruneStaleStaging()
    }

    /** Copies a SAF-picked image into private write-stage/ while computing SHA-256. */
    fun stageImage(uri: Uri) = stageAsync(uri, isXml = false)

    /** Copies a local dumped image straight into write-stage/ so Dumps tab can jump into Flash. */
    fun stageLocalImage(src: File, displayName: String = src.name) {
        _state.update { it.copy(busy = true, status = "Staging $displayName…", error = null, info = null) }
        worker.execute {
            val prevFile = _state.value.stagedImage?.file
            runCatching {
                val dir = stageDir(ctx)
                if (!dir.isDirectory && !dir.mkdirs()) throw IllegalStateException("Cannot create staging folder")
                pruneOldStageFiles(dir)
                val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "staged.img" }
                val out = File(dir, "s${System.currentTimeMillis()}-$safe")
                val md = MessageDigest.getInstance("SHA-256")
                var total = 0L
                src.inputStream().use { input ->
                    out.outputStream().use { dst ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            md.update(buf, 0, r)
                            dst.write(buf, 0, r)
                            total += r
                        }
                    }
                }
                val sha = md.digest().joinToString("") { "%02x".format(Locale.US, it) }
                StagedFile(out, displayName, total, sha)
            }.onSuccess { staged ->
                if (prevFile != null && prevFile.absolutePath != staged.file.absolutePath) {
                    runCatching { prevFile.delete() }
                }
                _state.update {
                    it.copy(
                        busy = false,
                        status = null,
                        error = null,
                        info = "Staged ${staged.displayName} for flashing",
                        stagedImage = staged,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(busy = false, status = null, error = "Couldn't stage file: ${e.message}") }
            }
        }
    }

    /** Offline `libspdhost.so pack-slot <a|b> <outFile>` (menu.sh [10]->[14]). */
    fun runPackSlot(slot: SessionArgs.Slot, outFile: File, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        _state.update { it.copy(busy = true, status = "Building slot ${slot.word.uppercase(Locale.US)} misc image…", error = null, info = null) }
        worker.execute {
            val core = CoreRunner.corePath(ctx)
            if (!core.isFile) {
                val msg = "Native flashing core is missing from this build."
                _state.update { it.copy(busy = false, status = null, error = msg) }
                onDone(false, msg)
                return@execute
            }
            val result = runCatching {
                outFile.parentFile?.mkdirs()
                val pb = ProcessBuilder(core.path, "pack-slot", slot.word, outFile.absolutePath).redirectErrorStream(true)
                CoreEnv.sanitize(pb.environment())
                val p = pb.start()
                p.outputStream.close()
                val text = p.inputStream.bufferedReader().use { it.readText().trim() }
                var rc: Int? = null
                val w = Thread { rc = runCatching { p.waitFor() }.getOrNull() }.apply { isDaemon = true; start() }
                w.join(15_000L)
                if (w.isAlive) p.destroy()
                if (rc == 0 && outFile.isFile && outFile.length() > 0L) {
                    true to "Created ${outFile.name} (${formatBytes(outFile.length())}) in ${outFile.parentFile?.name ?: "dumps"}"
                } else {
                    false to (text.ifEmpty { "Couldn't build slot image (exit ${rc ?: "timeout"})" })
                }
            }.getOrElse { false to "Couldn't build slot image: ${it.message}" }

            _state.update {
                if (result.first) it.copy(busy = false, status = null, error = null, info = result.second)
                else it.copy(busy = false, status = null, error = result.second)
            }
            onDone(result.first, result.second)
        }
    }

    /** Copies a SAF-picked repartition XML into private write-stage/ while computing SHA-256. */
    fun stageXml(uri: Uri) = stageAsync(uri, isXml = true)

    /** Copies multiple SAF-picked `.img`/`.bin` files into `write-stage/batch/` for `write-files`. */
    fun stageBatchImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { it.copy(busy = true, status = "Staging ${uris.size} file(s)…", error = null) }
        worker.execute {
            runCatching {
                val batchDir = batchStageDir(ctx)
                batchDir.deleteRecursively()
                if (!batchDir.mkdirs()) throw IllegalStateException("cannot create ${batchDir.path}")
                val staged = ArrayList<StagedFile>(uris.size)
                val seen = HashSet<String>()
                uris.forEachIndexed { idx, uri ->
                    val display = queryDisplayName(ctx, uri) ?: "image_${idx + 1}.img"
                    val safe = display.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
                        .ifEmpty { "image_${idx + 1}.img" }
                    if (!seen.add(safe.lowercase(Locale.US))) {
                        throw IllegalArgumentException("Duplicate filename selected: $safe")
                    }
                    val out = File(batchDir, safe)
                    val (bytes, sha) = streamUriToFile(ctx, uri, out) { done ->
                        _state.update {
                            it.copy(status = "Staging ${idx + 1}/${uris.size}: $safe (${formatBytes(done)})")
                        }
                    }
                    staged += StagedFile(out, safe, bytes, sha)
                }
                StagedBatch(batchDir, staged)
            }.onSuccess { batch ->
                _state.update { it.copy(busy = false, status = null, error = null, stagedBatch = batch) }
            }.onFailure { e ->
                runCatching { batchStageDir(ctx).deleteRecursively() }
                _state.update {
                    it.copy(busy = false, status = null, error = "Batch stage failed: ${e.message}", stagedBatch = null)
                }
            }
        }
    }

    private fun stageAsync(uri: Uri, isXml: Boolean) {
        _state.update { it.copy(busy = true, status = "Staging file…", error = null) }
        worker.execute {
            val prevFile = if (isXml) _state.value.stagedXml?.file else _state.value.stagedImage?.file
            runCatching {
                stageUri(ctx, uri, if (isXml) "xml" else "img") { bytes ->
                    _state.update { it.copy(status = "Staging… ${formatBytes(bytes)}") }
                }
            }.onSuccess { staged ->
                if (prevFile != null && prevFile.absolutePath != staged.file.absolutePath) {
                    runCatching { prevFile.delete() }
                }
                _state.update {
                    if (isXml) {
                        val preview = previewRepartitionXml(staged.file)
                        it.copy(busy = false, status = null, error = null, stagedXml = staged, xmlPreview = preview)
                    } else {
                        it.copy(busy = false, status = null, error = null, stagedImage = staged)
                    }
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
                    is PlanOutcome.Failed -> it.copy(
                        busy = false,
                        status = null,
                        error = UserMessages.planError(outcome.reason),
                        activePlan = null,
                    )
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
        fun batchStageDir(ctx: Context): File = File(stageDir(ctx), "batch")

        private val XML_TAG_RE = Regex("""<Partition\b[^>]*>""")
        private val XML_ID_RE = Regex("""\bid="([^"]+)"""")
        private val XML_SIZE_RE = Regex("""\bsize="([^"]+)"""")

        /** Offline repartition XML check (mirrors flash.sh repartition_xml_preview). */
        fun previewRepartitionXml(file: File): XmlPreview {
            if (!file.isFile) return XmlPreview(false, error = "XML file not found")
            val sz = file.length()
            if (sz <= 0L || sz > 1_048_576L) {
                return XmlPreview(false, error = "XML is empty or larger than 1 MiB (${formatBytes(sz)})")
            }
            val bytes = runCatching { file.readBytes() }.getOrElse {
                return XmlPreview(false, error = "Couldn't read XML file")
            }
            if (bytes.any { it == 0.toByte() }) {
                return XmlPreview(false, error = "XML contains invalid null bytes (not a text XML)")
            }
            val text = bytes.toString(Charsets.UTF_8)
            if (!text.contains("<Partitions>") || !text.contains("</Partitions>")) {
                return XmlPreview(false, error = "Missing <Partitions>…</Partitions> block")
            }
            val names = ArrayList<String>()
            val seen = HashSet<String>()
            val dups = LinkedHashSet<String>()
            for (m in XML_TAG_RE.findAll(text)) {
                val tag = m.value
                val id = XML_ID_RE.find(tag)?.groupValues?.get(1) ?: continue
                if (XML_SIZE_RE.find(tag) == null) continue
                names += id
                if (!seen.add(id)) dups += id
            }
            if (names.isEmpty()) {
                return XmlPreview(false, error = "No <Partition id=\"…\" size=\"…\"> entries found")
            }
            if (dups.isNotEmpty()) {
                return XmlPreview(false, error = "Duplicate partition name(s) in XML: ${dups.joinToString(", ")}")
            }
            return XmlPreview(ok = true, entryCount = names.size, partitionNames = names)
        }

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
            val (total, sha) = streamUriToFile(ctx, uri, out, onProgress)
            return StagedFile(out, display, total, sha)
        }

        private fun streamUriToFile(
            ctx: Context,
            uri: Uri,
            out: File,
            onProgress: (Long) -> Unit,
        ): Pair<Long, String> {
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
            return total to sha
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
