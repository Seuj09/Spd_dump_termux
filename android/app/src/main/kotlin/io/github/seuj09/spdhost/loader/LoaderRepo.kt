package io.github.seuj09.spdhost.loader

import android.content.Context
import android.net.Uri
import io.github.seuj09.spdhost.engine.CoreEnv
import io.github.seuj09.spdhost.engine.CoreRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.Executors

data class LoaderState(
    val busy: Boolean = false,
    val index: LoaderIndex? = null,
    val message: String? = null,
    val error: Boolean = false,
    /** The model the user picked and `loaders check` accepted; null = none. */
    val selected: LoaderPair? = null,
    val lastCheck: LoadersCheck.Verdict? = null,
)

/**
 * App-side loader pack (P1-4): lives in filesDir/loaders (app-private), is
 * imported from a SAF zip, and a model is only "selected" after a clean
 * `loaders check`. Runs on a single-thread executor with atomic `_state.update`
 * and persists the last verified `pair.id` in SharedPreferences to auto-verify
 * on startup. Nothing here talks to USB or writes to a phone.
 */
class LoaderRepo(private val ctx: Context) {
    val root: File get() = File(ctx.filesDir, "loaders")
    private val prefs by lazy { ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "loaders").apply { isDaemon = true } }
    private val _state = MutableStateFlow(LoaderState())
    val state: StateFlow<LoaderState> = _state.asStateFlow()

    fun load() = worker.execute {
        val ix = runCatching { LoaderPack.installed(root) }.getOrNull()
        _state.update {
            LoaderState(
                index = ix,
                message = if (ix == null) "No loader pack imported" else "Pinned pack installed",
            )
        }
        val savedId = prefs.getString(KEY_SELECTED_PAIR, null)
        val savedPair = if (ix != null && savedId != null) ix.pairs.firstOrNull { it.id == savedId } else null
        if (ix != null && savedPair != null) {
            verifyPairNow(ix, savedPair)
        }
    }

    fun import(uri: Uri) = worker.execute {
        _state.update { it.copy(busy = true, message = "Importing…", error = false) }
        val imported = try {
            val ix = ctx.contentResolver.openInputStream(uri)?.use { LoaderPack.import(it, root) }
                ?: throw LoaderPack.Refused("cannot open the picked file")
            _state.update {
                LoaderState(index = ix, message = "Imported: ${ix.pairs.size} models, pinned sha verified")
            }
            ix
        } catch (e: Exception) {
            // A refused pack never replaces the installed one.
            val existing = runCatching { LoaderPack.installed(root) }.getOrNull()
            _state.update {
                it.copy(
                    busy = false,
                    index = existing,
                    message = "Refused: ${e.message}",
                    error = true,
                )
            }
            null
        }
        if (imported != null) {
            val savedId = prefs.getString(KEY_SELECTED_PAIR, null)
            val savedPair = savedId?.let { id -> imported.pairs.firstOrNull { it.id == id } }
            if (savedPair != null) verifyPairNow(imported, savedPair)
        }
    }

    fun pick(pair: LoaderPair) = worker.execute {
        val ix = _state.value.index ?: return@execute
        verifyPairNow(ix, pair)
    }

    private fun verifyPairNow(ix: LoaderIndex, pair: LoaderPair) {
        _state.update {
            it.copy(
                busy = true,
                selected = null,
                lastCheck = null,
                message = "Checking ${pair.id}…",
                error = false,
            )
        }
        val v = try {
            val argv = LoadersCheck.argvFor(CoreRunner.corePath(ctx).path, root.absolutePath, ix, pair)
            val (rc, out, err) = run(argv)
            val v0 = LoadersCheck.judge(rc, out, pair)
            // Soft 4: keep the core's last stderr line in the refusal reasons.
            if (!v0.ok && err.isNotBlank()) v0.copy(reasons = v0.reasons + "core: ${err.trim().lines().last()}") else v0
        } catch (e: Exception) {
            LoadersCheck.Verdict(false, listOf("${e.javaClass.simpleName}: ${e.message}"), emptyMap())
        }
        if (v.ok) {
            prefs.edit().putString(KEY_SELECTED_PAIR, pair.id).apply()
        }
        _state.update {
            it.copy(
                busy = false,
                lastCheck = v,
                selected = if (v.ok) pair else null,
                message = if (v.ok) "Selected ${pair.id}" else "Refused ${pair.id}",
                error = !v.ok,
            )
        }
    }

    private fun run(argv: List<String>): Triple<Int?, String, String> {
        val pb = ProcessBuilder(argv).directory(root).redirectErrorStream(false)
        CoreEnv.sanitize(pb.environment())
        val p = pb.start()
        p.outputStream.close()
        val out = StringBuffer()
        val r = Thread { runCatching { p.inputStream.bufferedReader().use { out.append(it.readText()) } } }.apply { isDaemon = true; start() }
        val err = StringBuffer()
        val e = Thread { runCatching { p.errorStream.bufferedReader().use { err.append(it.readText().takeLast(4096)) } } }.apply { isDaemon = true; start() }
        var rc: Int? = null
        val w = Thread { rc = runCatching { p.waitFor() }.getOrNull() }.apply { isDaemon = true; start() }
        w.join(10_000)
        if (w.isAlive) p.destroy()
        r.join(1_000); e.join(1_000)
        return Triple(rc, out.toString(), err.toString())
    }

    companion object {
        private const val PREFS_NAME = "spdhost_prefs"
        private const val KEY_SELECTED_PAIR = "selected_loader_pair"
    }
}
