package io.github.seuj09.spdhost.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** One entry parsed from `libspdhost.so unpac list FILE.pac`. */
data class PacEntry(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val offsetBytes: Long,
    val addr: String?,
    val type: String,
) {
    val extractable: Boolean get() = name.isNotBlank() && sizeBytes > 0L && offsetBytes > 0L
}

/** Header + partition list parsed from `libspdhost.so unpac list FILE.pac`. */
data class PacInfo(
    val version: String,
    val sizeBytes: Long,
    val product: String,
    val firmware: String,
    val alias: String,
    val headCrcOk: Boolean,
    val headCrcLine: String,
    val entries: List<PacEntry>,
)

/** Outcome of `libspdhost.so unpac check FILE.pac`. */
data class PacCheckResult(
    val ok: Boolean,
    val headCrcLine: String,
    val dataCrcLine: String,
    val rawOutput: String,
)

data class PacUiState(
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val stagedFile: File? = null,
    val displayName: String? = null,
    val info: PacInfo? = null,
    val checkResult: PacCheckResult? = null,
    val extractedDir: File? = null,
    val extractedFiles: List<String> = emptyList(),
)

/**
 * Offline `.pac` firmware inspector, verifier, and extractor using
 * `libspdhost.so unpac {list|check|extract}`. Never opens USB.
 */
class PacRunner(private val ctx: Context) {
    private val _state = MutableStateFlow(PacUiState())
    val state: StateFlow<PacUiState> = _state.asStateFlow()

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pac-runner").apply { isDaemon = true }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun importPac(uri: Uri) {
        if (_state.value.busy) return
        val prevFile = _state.value.stagedFile
        _state.update {
            it.copy(
                busy = true,
                status = "Importing .pac…",
                error = null,
            )
        }
        worker.execute {
            runCatching {
                val stageDir = stageDir(ctx)
                if (!stageDir.isDirectory && !stageDir.mkdirs()) {
                    throw IllegalStateException("cannot create pac staging dir")
                }

                val display = queryDisplayName(uri) ?: "firmware.pac"
                val safe = sanitizeName(display)
                // Stage to a new timestamped file so the previous valid .pac stays intact if this import fails.
                val out = File(stageDir, "p${System.currentTimeMillis()}-$safe")
                val input = ctx.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("cannot open picked .pac file")
                var total = 0L
                var lastReport = 0L
                try {
                    input.use { src ->
                        out.outputStream().use { dst ->
                            val buf = ByteArray(256 * 1024)
                            while (true) {
                                val r = src.read(buf)
                                if (r < 0) break
                                dst.write(buf, 0, r)
                                total += r
                                if (total - lastReport >= (8L shl 20)) {
                                    lastReport = total
                                    _state.update { s -> s.copy(status = "Copying .pac… ${formatBytes(total)}") }
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    out.delete()
                    throw t
                }
                _state.update { s -> s.copy(status = "Reading .pac header…") }
                val core = CoreRunner.corePath(ctx)
                if (!core.isFile) {
                    out.delete()
                    throw IllegalStateException("native core is not packaged in this APK")
                }
                val (rc, stdout, stderr) = runProcess(listArgv(core.path, out.absolutePath), LIST_TIMEOUT_MS)
                if (rc != 0) {
                    out.delete()
                    val msg = stderr.trim().ifEmpty { "unpac list failed (rc=${rc ?: "timeout"})" }
                    throw IllegalStateException(msg)
                }
                val info = parseListOutput(stdout)
                // New .pac validated cleanly; now prune older staged .pac files so internal storage stays bounded.
                stageDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.absolutePath != out.absolutePath) f.delete()
                }
                Triple(out, display, info)
            }.onSuccess { (file, display, info) ->
                _state.update {
                    it.copy(
                        busy = false,
                        status = null,
                        error = null,
                        stagedFile = file,
                        displayName = display,
                        info = info,
                        checkResult = null,
                        extractedDir = null,
                        extractedFiles = emptyList(),
                    )
                }
            }.onFailure { e ->
                val keepPrev = prevFile != null && prevFile.isFile
                _state.update {
                    it.copy(
                        busy = false,
                        status = null,
                        error = e.message ?: "Failed to read .pac",
                        stagedFile = if (keepPrev) it.stagedFile else null,
                        displayName = if (keepPrev) it.displayName else null,
                        info = if (keepPrev) it.info else null,
                        checkResult = if (keepPrev) it.checkResult else null,
                    )
                }
            }
        }
    }

    fun checkPac() {
        val pac = _state.value.stagedFile ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, status = "Verifying .pac CRCs…", error = null) }
        worker.execute {
            runCatching {
                val core = CoreRunner.corePath(ctx)
                if (!core.isFile) throw IllegalStateException("native core is not packaged in this APK")
                val (rc, stdout, stderr) = runProcess(checkArgv(core.path, pac.absolutePath), CHECK_TIMEOUT_MS)
                parseCheckOutput(rc, stdout, stderr)
            }.onSuccess { res ->
                _state.update {
                    it.copy(busy = false, status = null, error = null, checkResult = res)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(busy = false, status = null, error = e.message ?: "CRC check failed")
                }
            }
        }
    }

    fun extractEntries(names: List<String> = emptyList()) {
        val pac = _state.value.stagedFile ?: return
        val display = _state.value.displayName ?: pac.name
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, status = "Extracting firmware files…", error = null) }
        worker.execute {
            runCatching {
                val core = CoreRunner.corePath(ctx)
                if (!core.isFile) throw IllegalStateException("native core is not packaged in this APK")
                val extRoot = ctx.getExternalFilesDir(null)
                    ?: throw IllegalStateException("app external storage is not available")
                val folderName = sanitizeBaseName(display)
                val outDir = File(File(extRoot, "unpac"), folderName)
                if (!outDir.isDirectory && !outDir.mkdirs()) {
                    throw IllegalStateException("cannot create ${outDir.path}")
                }
                val (rc, stdout, stderr) = runProcess(
                    extractArgv(core.path, outDir.absolutePath, pac.absolutePath, names),
                    EXTRACT_TIMEOUT_MS,
                )
                if (rc != 0) {
                    val msg = stderr.trim().ifEmpty { stdout.trim() }.ifEmpty { "unpac extract failed (rc=${rc ?: "timeout"})" }
                    throw IllegalStateException(msg)
                }
                val files = stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                outDir to files
            }.onSuccess { (dir, files) ->
                _state.update {
                    it.copy(
                        busy = false,
                        status = null,
                        error = null,
                        extractedDir = dir,
                        extractedFiles = files,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(busy = false, status = null, error = e.message ?: "Extract failed")
                }
            }
        }
    }

    fun clearStagedPac() {
        val prev = _state.value.stagedFile
        _state.value = PacUiState()
        worker.execute {
            runCatching { prev?.delete() }
            runCatching { stageDir(ctx).listFiles()?.forEach { if (it.isFile) it.delete() } }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun runProcess(argv: List<String>, timeoutMs: Long): Triple<Int?, String, String> {
        val pb = ProcessBuilder(argv).redirectErrorStream(false)
        CoreEnv.sanitize(pb.environment())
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
        waiter.join(timeoutMs)
        val done = !waiter.isAlive
        if (!done) p.destroy()
        rOut.join(1_000)
        rErr.join(1_000)
        return Triple(if (done) rc else null, out.toString(), err.toString())
    }

    companion object {
        private const val LIST_TIMEOUT_MS = 30_000L
        private const val CHECK_TIMEOUT_MS = 180_000L
        private const val EXTRACT_TIMEOUT_MS = 300_000L

        private val TYPE_RX = Regex("""^type\s*=\s*([^,]+)""")
        private val SIZE_RX = Regex("""size\s*=\s*0x([0-9a-fA-F]+)""")
        private val OFFSET_RX = Regex("""offset\s*=\s*0x([0-9a-fA-F]+)""")
        private val ADDR_RX = Regex("""\baddr\s*=\s*(0x[0-9a-fA-F]+)""")
        private val ID_RX = Regex("\\bid\\s*=\\s*\"([^\"]*)\"")
        private val NAME_RX = Regex("\\bname\\s*=\\s*\"([^\"]*)\"")

        fun stageDir(ctx: Context): File = File(ctx.noBackupFilesDir, "pac-stage")

        fun sanitizeName(raw: String): String {
            val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(96)
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
                "firmware.pac"
            } else {
                cleaned
            }
        }

        fun sanitizeBaseName(raw: String): String {
            val base = raw.substringBeforeLast('.').ifBlank { raw }
            val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').take(64)
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
                "pac"
            } else {
                cleaned
            }
        }

        fun listArgv(core: String, pacPath: String): List<String> {
            require(EngineArgv.isCleanAbsPath(core)) { "bad core path" }
            require(EngineArgv.isCleanAbsPath(pacPath)) { "bad pac path" }
            return listOf(core, "unpac", "list", pacPath)
        }

        fun checkArgv(core: String, pacPath: String): List<String> {
            require(EngineArgv.isCleanAbsPath(core)) { "bad core path" }
            require(EngineArgv.isCleanAbsPath(pacPath)) { "bad pac path" }
            return listOf(core, "unpac", "check", pacPath)
        }

        fun extractArgv(core: String, outDir: String, pacPath: String, names: List<String> = emptyList()): List<String> {
            require(EngineArgv.isCleanAbsPath(core)) { "bad core path" }
            require(EngineArgv.isCleanAbsPath(outDir)) { "bad outDir path" }
            require(EngineArgv.isCleanAbsPath(pacPath)) { "bad pac path" }
            for (n in names) {
                require(n.isNotBlank() && !n.startsWith("-") && '/' !in n && '\\' !in n) {
                    "unsafe pac entry filter: $n"
                }
            }
            return listOf(core, "unpac", "-d", outDir, "extract", pacPath) + names
        }

        /** Parses `spdhost unpac list FILE.pac` stdout (matches `no-root/src/pac.c`). */
        fun parseListOutput(stdout: String): PacInfo {
            var version = ""
            var sizeBytes = 0L
            var product = ""
            var firmware = ""
            var alias = ""
            var headCrcLine = ""
            var headCrcOk = true
            val entries = ArrayList<PacEntry>()

            for (raw in stdout.replace("\r\n", "\n").lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("pac_version:") -> version = line.substringAfter(':').trim()
                    line.startsWith("pac_size:") -> sizeBytes = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    line.startsWith("fw_name:") -> product = line.substringAfter(':').trim()
                    line.startsWith("fw_version:") -> firmware = line.substringAfter(':').trim()
                    line.startsWith("fw_alias:") -> alias = line.substringAfter(':').trim()
                    line.startsWith("head_crc:") -> {
                        headCrcLine = line
                        headCrcOk = !line.contains("(expected ")
                    }
                    line.startsWith("type =") -> {
                        val type = TYPE_RX.find(line)?.groupValues?.get(1)?.trim() ?: ""
                        val size = SIZE_RX.find(line)?.groupValues?.get(1)?.toLongOrNull(16) ?: 0L
                        val off = OFFSET_RX.find(line)?.groupValues?.get(1)?.toLongOrNull(16) ?: 0L
                        val addr = ADDR_RX.find(line)?.groupValues?.get(1)?.lowercase(Locale.US)
                        val id = ID_RX.find(line)?.groupValues?.get(1) ?: ""
                        val name = NAME_RX.find(line)?.groupValues?.get(1) ?: ""
                        entries += PacEntry(id, name, size, off, addr, type)
                    }
                }
            }
            return PacInfo(version, sizeBytes, product, firmware, alias, headCrcOk, headCrcLine, entries)
        }

        /** Parses `spdhost unpac check FILE.pac` exit code and output. */
        fun parseCheckOutput(rc: Int?, stdout: String, stderr: String): PacCheckResult {
            val norm = stdout.replace("\r\n", "\n").trim()
            val lines = norm.lines()
            val head = lines.firstOrNull { it.startsWith("head_crc:") }.orEmpty()
            val data = lines.firstOrNull { it.startsWith("data_crc:") }.orEmpty()
            val hasMismatch = norm.contains("(expected ")
            val ok = rc == 0 && !hasMismatch && head.isNotEmpty() && data.isNotEmpty()
            val combined = buildString {
                if (norm.isNotEmpty()) appendLine(norm)
                if (stderr.isNotBlank()) appendLine(stderr.trim())
            }.trim()
            return PacCheckResult(ok, head, data, combined)
        }
    }
}
