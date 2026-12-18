package io.github.seuj09.spdhost.dump

import android.content.Context
import io.github.seuj09.spdhost.engine.CoreEnv
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.engine.SessionArgs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** One guarded `meta/misc-before-*.img` backup inside a dump folder. */
data class MiscBackup(
    val file: File,
    val name: String,
    val bytes: Long,
    val sha256: String,
    val verified: Boolean,
)

/** Summary of one saved dump folder under `getExternalFilesDir(null)/dumps/`. */
data class DumpFolderSummary(
    val dir: File,
    val name: String,
    val imageCount: Int,
    val totalBytes: Long,
    val hasSums: Boolean,
    val hasTable: Boolean,
    val partialCount: Int,
)

data class DumpState(
    val dir: File? = null,
    val table: PartsTable? = null,
    /** Where [table] was loaded from: "folder", "state" (table-last), or a fallback folder name. */
    val tableSource: String? = null,
    /** True when `noBackupFilesDir/spdhost-state/table-last` exists (required by `spdhost plan`). */
    val hasStateTable: Boolean = false,
    val images: ImagesList? = null,
    val message: String? = null,
    val verifying: Boolean = false,
    val verifySummary: String? = null,
    val verifyOk: Boolean? = null,
    /** NAME.img.partial / NAME.img.unverified left by a cancelled or failed dump. */
    val partials: List<String> = emptyList(),
    /** All saved dump folders under `dumps/`, newest first. */
    val folders: List<DumpFolderSummary> = emptyList(),
    /** Detected active A/B slot (`"a"` or `"b"`) from `meta/dump-manifest.txt`. */
    val activeSlot: String? = null,
    /** Verified/detected `meta/misc-before-*.img` backups in the active dump folder. */
    val miscBackups: List<MiscBackup> = emptyList(),
)

/**
 * The dump folders (P1-5 + P2 browser): `getExternalFilesDir(null)/dumps/<time>`,
 * app-owned, no storage permission and no MediaStore. Scans saved folders on
 * startup, avoids same-second folder collisions, reads the saved table
 * (`meta/partition_list.txt`), and runs offline `images list DIR --json`.
 */
class DumpRepo(private val ctx: Context) {
    private val _state = MutableStateFlow(DumpState())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dumps").apply { isDaemon = true } }
    val state: StateFlow<DumpState> = _state.asStateFlow()

    val base: File? get() = ctx.getExternalFilesDir(null)?.let { File(it, "dumps") }

    /** Scans `dumps/` on startup and auto-selects the newest saved folder if none is active. */
    fun load() {
        worker.execute {
            val list = scanFoldersNow()
            val cur = _state.value.dir?.takeIf { it.isDirectory }
            val pick = cur ?: list.firstOrNull()?.dir
            val (fallbackTable, src, hasState) = resolveTable(pick, list)
            val slot = resolveActiveSlot(pick, list)
            val miscs = scanMiscBackups(pick)
            _state.update {
                it.copy(
                    dir = pick,
                    folders = list,
                    table = fallbackTable,
                    tableSource = src,
                    hasStateTable = hasState,
                    activeSlot = slot,
                    miscBackups = miscs,
                )
            }
            if (pick != null) refreshNow()
        }
    }

    /** The current folder, created on first use. */
    fun dir(): File? {
        _state.value.dir?.takeIf { it.isDirectory }?.let { return it }
        return newFolder()
    }

    fun newFolder(): File? {
        val b = base ?: run {
            _state.update { it.copy(message = "App storage is not available on this device") }
            return null
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val d = allocateFolder(b, stamp) ?: run {
            _state.update { it.copy(message = "Couldn't create a new dump folder") }
            return null
        }
        _state.update {
            it.copy(
                dir = d,
                // Keep any known table from state/previous dump so Flash & Backup stay ready.
                images = null,
                partials = emptyList(),
                verifySummary = null,
                verifyOk = null,
                message = "New folder ${d.name}",
            )
        }
        worker.execute {
            val list = scanFoldersNow()
            val (tbl, src, hasState) = resolveTable(d, list)
            val slot = resolveActiveSlot(d, list)
            _state.update {
                it.copy(
                    folders = list,
                    table = tbl,
                    tableSource = src,
                    hasStateTable = hasState,
                    activeSlot = slot,
                    miscBackups = emptyList(),
                )
            }
        }
        return d
    }

    fun selectFolder(folder: File) {
        worker.execute {
            if (!folder.isDirectory) {
                _state.update { it.copy(message = "Folder ${folder.name} no longer exists", folders = scanFoldersNow()) }
                return@execute
            }
            _state.update {
                it.copy(
                    dir = folder,
                    table = null,
                    images = null,
                    partials = emptyList(),
                    verifySummary = null,
                    verifyOk = null,
                    message = "Selected ${folder.name}",
                )
            }
            refreshNow()
        }
    }

    fun deleteFolder(folder: File) {
        worker.execute {
            val b = base ?: return@execute
            val ok = runCatching {
                val baseCanon = b.canonicalPath + File.separator
                folder.canonicalPath.startsWith(baseCanon) && folder.deleteRecursively()
            }.getOrDefault(false)
            val list = scanFoldersNow()
            val nextDir = if (_state.value.dir == folder) list.firstOrNull()?.dir else _state.value.dir
            _state.update {
                it.copy(
                    dir = nextDir,
                    table = if (nextDir == it.dir) it.table else null,
                    images = if (nextDir == it.dir) it.images else null,
                    partials = if (nextDir == it.dir) it.partials else emptyList(),
                    folders = list,
                    message = if (ok) "Deleted ${folder.name}" else "Could not delete ${folder.name}",
                )
            }
            if (nextDir != null) refreshNow()
        }
    }

    fun refresh() {
        worker.execute {
            val list = scanFoldersNow()
            val d = _state.value.dir
            if (d == null) {
                val (tbl, src, hasState) = resolveTable(null, list)
                val slot = resolveActiveSlot(null, list)
                _state.update {
                    it.copy(
                        folders = list,
                        table = tbl,
                        tableSource = src,
                        hasStateTable = hasState,
                        activeSlot = slot,
                        miscBackups = emptyList(),
                    )
                }
                return@execute
            }
            _state.update { it.copy(folders = list) }
            refreshNow()
        }
    }

    private fun stateTableFile(): File = File(PlanRunner.stateDir(ctx), "table-last")

    private fun resolveTable(dir: File?, folders: List<DumpFolderSummary>): Triple<PartsTable?, String?, Boolean> {
        val stateFile = stateTableFile()
        val hasState = stateFile.isFile && stateFile.length() > 0L
        if (dir != null) {
            val pt = File(SessionArgs.partsFile(dir.absolutePath))
            if (pt.isFile) {
                val parsed = runCatching { PartsTable.parse(pt.readText()) }.getOrNull()
                if (parsed != null && parsed.rows.isNotEmpty()) {
                    return Triple(parsed, "folder", hasState)
                }
            }
        }
        if (hasState) {
            val parsed = runCatching { PartsTable.parse(stateFile.readText()) }.getOrNull()
            if (parsed != null && parsed.rows.isNotEmpty()) {
                return Triple(parsed, "state", true)
            }
        }
        for (f in folders) {
            if (!f.hasTable) continue
            val pt = File(SessionArgs.partsFile(f.dir.absolutePath))
            val parsed = runCatching { PartsTable.parse(pt.readText()) }.getOrNull()
            if (parsed != null && parsed.rows.isNotEmpty()) {
                return Triple(parsed, f.name, hasState)
            }
        }
        return Triple(null, null, hasState)
    }

    private fun refreshNow() {
        val d = _state.value.dir ?: return
        val folders = scanFoldersNow()
        val (table, tableSource, hasState) = resolveTable(d, folders)
        val (rc, out) = run(listOf(CoreRunner.corePath(ctx).path, "images", "list", d.absolutePath, "--json"))
        val imgs = if (rc == 0) runCatching { ImagesList.parse(out) }.getOrNull() else null
        val partials = leftovers(d)
        val slot = resolveActiveSlot(d, folders)
        val miscs = scanMiscBackups(d)
        _state.update { s ->
            if (s.dir != d) s.copy(folders = folders, hasStateTable = hasState)
            else s.copy(
                table = table,
                tableSource = tableSource,
                hasStateTable = hasState,
                images = imgs,
                partials = partials,
                folders = folders,
                activeSlot = slot,
                miscBackups = miscs,
                message = if (rc == 0 && imgs == null) "Couldn't read image list for this folder" else s.message,
            )
        }
    }

    /** Deletes the *.partial files of the current folder (app-private storage only). */
    fun deletePartials() {
        worker.execute {
            val d = _state.value.dir ?: return@execute
            val gone = leftovers(d).filter { it.endsWith(".partial") }.count { File(d, it).delete() }
            _state.update { it.copy(message = "deleted $gone partial file(s)") }
            refreshNow()
        }
    }

    /** Offline SHA-256 verification via `libspdhost.so images list --verify --json DIR`. */
    fun verifyCurrent() {
        val d = _state.value.dir ?: return
        if (_state.value.verifying) return
        _state.update { it.copy(verifying = true, verifySummary = "Verifying SHA-256…", verifyOk = null) }
        worker.execute {
            val (rc, out) = run(
                listOf(CoreRunner.corePath(ctx).path, "images", "list", d.absolutePath, "--verify", "--json"),
                timeoutMs = VERIFY_TIMEOUT_MS,
            )
            val imgs = if (rc == 0) runCatching { ImagesList.parse(out) }.getOrNull() else null
            _state.update { s ->
                if (s.dir != d) {
                    s.copy(verifying = false)
                } else if (imgs == null) {
                    s.copy(
                        verifying = false,
                        verifyOk = false,
                        verifySummary = "Verification failed (rc=${rc ?: "timeout"})",
                    )
                } else {
                    val okCount = imgs.images.count { it.verified == true }
                    val failCount = imgs.images.count { it.verified == false }
                    val allGood = imgs.images.isNotEmpty() && failCount == 0 && okCount == imgs.images.size
                    val summary = when {
                        imgs.images.isEmpty() -> "No images in folder to verify"
                        allGood -> "SHA-256 verified: $okCount/${imgs.images.size} OK"
                        else -> "SHA-256 mismatch/missing: $okCount OK, $failCount failed"
                    }
                    s.copy(
                        verifying = false,
                        images = imgs,
                        verifyOk = allGood,
                        verifySummary = summary,
                    )
                }
            }
        }
    }

    private fun scanFoldersNow(): List<DumpFolderSummary> {
        val b = base ?: return emptyList()
        return scanFolders(b)
    }

    companion object {
        /**
         * Creates a unique folder `stamp` (or `stamp-1`, `stamp-2`, …) under [base],
         * preventing same-second collisions. Pure JVM testable.
         */
        fun allocateFolder(base: File, stamp: String): File? {
            if (!base.isDirectory && !base.mkdirs()) return null
            for (n in 0..99) {
                val name = if (n == 0) stamp else "$stamp-$n"
                val candidate = File(base, name)
                if (!candidate.exists() && candidate.mkdir()) return candidate
            }
            return null
        }

        /** Summarizes all saved dump directories under [base], newest first. */
        fun scanFolders(base: File): List<DumpFolderSummary> {
            val dirs = base.listFiles()?.filter { it.isDirectory } ?: return emptyList()
            return dirs.sortedByDescending { it.name }.map { d ->
                val files = d.listFiles().orEmpty()
                val imgs = files.filter { it.isFile && (it.name.endsWith(".img") || it.name.endsWith(".bin")) }
                val totalBytes = imgs.sumOf { it.length() }
                val hasSums = File(d, "meta/SHA256SUMS").isFile || File(d, "SHA256SUMS").isFile
                val hasTable = File(d, "meta/partition_list.txt").isFile
                val partialCount = leftovers(d).size
                DumpFolderSummary(d, d.name, imgs.size, totalBytes, hasSums, hasTable, partialCount)
            }
        }

        /** Unfinished dump files: NAME.img.partial (failed/cancelled) and NAME.img.unverified. */
        fun leftovers(d: File): List<String> =
            d.listFiles()?.filter { it.isFile && (it.name.endsWith(".partial") || it.name.endsWith(".unverified")) }
                ?.map { it.name }?.sorted().orEmpty()

        private val SLOT_LINE = Regex("""^slot\s+([abAB])\s*$""")

        /** Reads active A/B slot (`"a"` or `"b"`) from `meta/dump-manifest.txt` in [dir]. */
        fun detectActiveSlot(dir: File?): String? {
            if (dir == null || !dir.isDirectory) return null
            val manifest = File(dir, "meta/dump-manifest.txt").takeIf { it.isFile }
                ?: File(dir, "dump-manifest.txt").takeIf { it.isFile }
                ?: return null
            var found: String? = null
            runCatching {
                manifest.forEachLine { raw ->
                    SLOT_LINE.matchEntire(raw.trim())?.let { m ->
                        found = m.groupValues[1].lowercase(Locale.US)
                    }
                }
            }
            return found
        }

        private fun resolveActiveSlot(dir: File?, folders: List<DumpFolderSummary>): String? {
            detectActiveSlot(dir)?.let { return it }
            for (f in folders) {
                detectActiveSlot(f.dir)?.let { return it }
            }
            return null
        }

        /**
         * Scans `DIR/meta/misc-before-*.img` and verifies each backup's SHA-256
         * against `DIR/meta/SHA256SUMS` (or `DIR/SHA256SUMS`).
         */
        fun scanMiscBackups(dir: File?): List<MiscBackup> {
            if (dir == null || !dir.isDirectory) return emptyList()
            val meta = File(dir, "meta")
            if (!meta.isDirectory) return emptyList()
            val sumsFile = File(meta, "SHA256SUMS").takeIf { it.isFile }
                ?: File(dir, "SHA256SUMS").takeIf { it.isFile }
            val sums = sumsFile?.let { f -> runCatching { Sums.parse(f.readText()) }.getOrDefault(emptyMap()) }
                ?: emptyMap()
            return meta.listFiles()
                ?.filter { it.isFile && it.length() > 0L && EngineArgv.isGuardedMiscBackupPath(it.absolutePath) }
                ?.sortedByDescending { it.name }
                ?.map { f ->
                    val sha = runCatching { Exporter.sha256(f) }.getOrDefault("")
                    val expected = sums["meta/${f.name}"] ?: sums[f.name]
                    val ok = expected != null && sha.isNotEmpty() && sha.equals(expected, ignoreCase = true)
                    MiscBackup(
                        file = f,
                        name = f.name,
                        bytes = f.length(),
                        sha256 = sha,
                        verified = ok,
                    )
                }
                .orEmpty()
        }
    }

    // Process.waitFor(timeout) is API 26; minSdk is 24, so wait on a thread.
    private fun run(argv: List<String>, timeoutMs: Long = LIST_TIMEOUT_MS): Pair<Int?, String> = runCatching {
        val pb = ProcessBuilder(argv).redirectErrorStream(false)
        CoreEnv.sanitize(pb.environment())
        val p = pb.start()
        p.outputStream.close()
        val out = StringBuffer()
        val r = Thread { runCatching { p.inputStream.bufferedReader().use { out.append(it.readText()) } } }.apply { isDaemon = true; start() }
        Thread { runCatching { p.errorStream.readBytes() } }.apply { isDaemon = true; start() }
        var rc: Int? = null
        val w = Thread { rc = runCatching { p.waitFor() }.getOrNull() }.apply { isDaemon = true; start() }
        w.join(timeoutMs)
        if (w.isAlive) p.destroy()
        r.join(1_000)
        rc to out.toString()
    }.getOrElse { null to "" }

    private val LIST_TIMEOUT_MS = 10_000L
    private val VERIFY_TIMEOUT_MS = 180_000L
}
