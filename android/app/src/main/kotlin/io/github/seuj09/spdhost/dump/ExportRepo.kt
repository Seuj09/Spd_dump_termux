package io.github.seuj09.spdhost.dump

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.seuj09.spdhost.engine.EngineService
import io.github.seuj09.spdhost.engine.formatBytes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ExportState(
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val progress: ExportProgress? = null,
    val lines: List<String> = emptyList(),
)

/**
 * P1-6 + P2: export a dump folder through the Storage Access Framework (rules in
 * [ExportJob]). Runs with live [ExportProgress] updates and a foreground
 * notification + partial wake lock via [EngineService.ACTION_EXPORT] so
 * multi-GiB exports survive screen sleep. No MediaStore, no storage permission.
 */
class ExportRepo(private val ctx: Context) {
    private val _state = MutableStateFlow(ExportState())
    val state: StateFlow<ExportState> = _state.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "export").apply { isDaemon = true } }
    private val cancel = AtomicBoolean(false)

    private fun log(s: String) = _state.update { it.copy(lines = (it.lines + s).takeLast(MAX_LINES)) }

    fun cancel() { cancel.set(true); _state.update { if (it.running) it.copy(cancelling = true) else it } }

    fun export(tree: Uri, dir: File, images: List<ImageFile>) {
        if (_state.value.running) return
        cancel.set(false)
        _state.value = ExportState(running = true)
        EngineService.startExportForeground(ctx, "Exporting ${dir.name}…")
        worker.execute {
            var lastNotifMs = 0L
            try {
                ExportJob(SafSink(ctx.contentResolver, tree), ::log) { cancel.get() }.run(dir, images) { p ->
                    _state.update { it.copy(progress = p) }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifMs >= 500L) {
                        lastNotifMs = now
                        EngineService.updateExportNotification(ctx, p.summary(), p.fraction)
                    }
                }
            } catch (e: SecurityException) {
                log(LOST_GRANT + " (${e.message})")
            } catch (t: Throwable) {
                log("export failed: ${t.message}")
            } finally {
                EngineService.stopExportForeground(ctx)
                _state.update { it.copy(running = false, cancelling = false, progress = null) }
            }
        }
    }

    /**
     * Copies a single app-private file (e.g. exported `partition_*.xml`,
     * `misc-slot[ab].img`, or `misc-before-*.img`) to a SAF document [targetUri]
     * opened strictly with `"rwt"` and verified via SHA-256.
     */
    fun exportSingleFile(
        targetUri: Uri,
        srcFile: File,
        onResult: (ok: Boolean, message: String) -> Unit = { _, _ -> },
    ) {
        worker.execute {
            if (!srcFile.isFile || !srcFile.canRead()) {
                onResult(false, "Source file not found: ${srcFile.name}")
                return@execute
            }
            val result = try {
                val wantSize = srcFile.length()
                val wantSha = Exporter.sha256(srcFile)
                val os = ctx.contentResolver.openOutputStream(targetUri, "rwt")
                if (os == null) {
                    runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, targetUri) }
                    false to "Couldn't open destination file for writing"
                } else {
                    val copyRes = os.use { dst ->
                        srcFile.inputStream().use { src ->
                            Exporter.copyVerified(srcFile.name, src, dst, wantSha, wantSize)
                        }
                    }
                    when (copyRes) {
                        is Exporter.Result.Ok -> true to "Saved ${srcFile.name} (${formatBytes(copyRes.bytes)})"
                        else -> {
                            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, targetUri) }
                            false to "Verification failed saving ${srcFile.name}: $copyRes"
                        }
                    }
                }
            } catch (e: SecurityException) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, targetUri) }
                false to "Access to destination was denied: ${e.message ?: "security error"}"
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, targetUri) }
                false to "Couldn't save ${srcFile.name}: ${t.message ?: t.javaClass.simpleName}"
            }
            log(if (result.first) "ok   ${result.second}" else "FAIL ${result.second}")
            onResult(result.first, result.second)
        }
    }

    /**
     * Exports all files in [srcDir] (e.g. extracted `.pac` images) into a subfolder
     * named [label] under a SAF [treeUri], with live progress and FGS protection.
     */
    fun exportDirectory(
        treeUri: Uri,
        srcDir: File,
        label: String,
        onResult: (ok: Boolean, message: String) -> Unit = { _, _ -> },
    ) {
        if (_state.value.running) {
            onResult(false, "Another export is already running")
            return
        }
        if (!srcDir.isDirectory) {
            onResult(false, "Folder not found: ${srcDir.name}")
            return
        }
        cancel.set(false)
        _state.value = ExportState(running = true)
        val cleanLabel = label.trim().ifEmpty { srcDir.name }
        EngineService.startExportForeground(ctx, "Exporting $cleanLabel…")
        worker.execute {
            var lastNotifMs = 0L
            var outcome: Pair<Boolean, String> = false to "Export failed"
            try {
                val (okCount, badCount) = ExportJob(SafSink(ctx.contentResolver, treeUri), ::log) { cancel.get() }
                    .runDirectory(srcDir, cleanLabel) { p ->
                        _state.update { it.copy(progress = p) }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 500L) {
                            lastNotifMs = now
                            EngineService.updateExportNotification(ctx, p.summary(), p.fraction)
                        }
                    }
                outcome = when {
                    cancel.get() -> false to "Export cancelled ($okCount saved)"
                    okCount == 0 && badCount == 0 -> false to "No files to export in $cleanLabel"
                    badCount == 0 -> true to "Exported $okCount file(s) to $cleanLabel"
                    else -> false to "Exported $okCount file(s), $badCount failed"
                }
            } catch (e: SecurityException) {
                log(LOST_GRANT + " (${e.message})")
                outcome = false to LOST_GRANT
            } catch (t: Throwable) {
                log("export failed: ${t.message}")
                outcome = false to "Export failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                EngineService.stopExportForeground(ctx)
                _state.update { it.copy(running = false, cancelling = false, progress = null) }
                onResult(outcome.first, outcome.second)
            }
        }
    }

    companion object {
        const val MAX_LINES = 200
        /** #39 S2: the grant is one-shot, so the fix is to pick the folder again. */
        const val LOST_GRANT = "export stopped: access to the picked folder was lost; tap Export again and pick the folder"
    }
}

/** The SAF tree the user picked; every stream is opened "rwt". */
class SafSink(private val cr: ContentResolver, private val tree: Uri) : DocSink<Uri> {
    override fun root(): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    override fun createDir(parent: Uri, name: String): Uri? =
        DocumentsContract.createDocument(cr, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
    override fun createFile(parent: Uri, mime: String, name: String): Uri? = DocumentsContract.createDocument(cr, parent, mime, name)
    override fun displayName(doc: Uri): String? = runCatching {
        cr.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    override fun openRwt(doc: Uri): OutputStream? = cr.openOutputStream(doc, "rwt")
    override fun delete(doc: Uri): Boolean = DocumentsContract.deleteDocument(cr, doc)
}
