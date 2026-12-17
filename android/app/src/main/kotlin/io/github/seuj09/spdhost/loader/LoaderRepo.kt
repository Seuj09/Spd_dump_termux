package io.github.seuj09.spdhost.loader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.engine.CoreEnv
import io.github.seuj09.spdhost.engine.CoreRunner
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.ui.UserMessages
import io.github.seuj09.spdhost.update.GitHubHosts
import io.github.seuj09.spdhost.update.ReleaseInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

enum class PackSource(val key: String, val label: String) {
    PINNED_OFFLINE("pinned_offline", "Offline pinned"),
    ONLINE_RELEASE("online_release", "Online release");

    companion object {
        fun fromKey(raw: String?): PackSource? = entries.firstOrNull { it.key == raw }
    }
}

data class LoaderState(
    val busy: Boolean = false,
    val index: LoaderIndex? = null,
    val message: String? = null,
    val error: Boolean = false,
    /** The model the user picked and `loaders check` accepted; null = none. */
    val selected: LoaderPair? = null,
    val lastCheck: LoadersCheck.Verdict? = null,
    /** Saved BYO custom loader config under filesDir/loaders/custom/, if any. */
    val custom: CustomLoaderConfig? = null,
    /** True when the user chose BYO custom loaders over the installed pack. */
    val useCustom: Boolean = false,
    /** Provenance of the installed pack (offline pinned SAF vs online GitHub Release). */
    val packSource: PackSource? = null,
    /** Verified SHA-256 of the installed `fdl-pack-*.zip`, if installed. */
    val installedPackSha256: String? = null,
    /** Release tag of an online-updated pack (e.g. `v2.0.0`), if applicable. */
    val installedReleaseTag: String? = null,
    /** Live download/verify fraction `0f..1f` during online FDL pack download; null when idle. */
    val downloadProgress: Float? = null,
) {
    val hasActiveLoader: Boolean
        get() = (useCustom && custom != null) || (selected != null && index != null)

    val activeLabel: String?
        get() = when {
            useCustom && custom != null -> "Custom: ${custom.label}"
            selected != null -> selected.id
            else -> null
        }
}

/**
 * App-side loader pack (P1-4) + BYO custom loaders (v1.0.0) + Online FDL updater (v1.1.0):
 *  - Offline pinned pack lives in filesDir/loaders/fdl (imported from SAF zip against LoaderPin).
 *  - Online pack downloads `fdl-pack-*.zip` from official GitHub Releases over HTTPS, verifies
 *    against release `SHA256SUMS` + per-file `fdl/index` SHA-256, and runs `loaders check`.
 *  - BYO custom loaders live in filesDir/loaders/custom/, persisted in SharedPreferences.
 * Runs on a single-thread executor with atomic `_state.update`. Nothing talks to USB.
 */
class LoaderRepo(private val ctx: Context) {
    val root: File get() = File(ctx.filesDir, "loaders")
    val customDir: File get() = File(root, "custom")
    private val prefs by lazy { ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "loaders").apply { isDaemon = true } }
    private val _state = MutableStateFlow(LoaderState())
    val state: StateFlow<LoaderState> = _state.asStateFlow()

    fun load() = worker.execute {
        val savedSource = PackSource.fromKey(prefs.getString(KEY_PACK_SOURCE, null))
        val savedIndexSha = prefs.getString(KEY_PACK_INDEX_SHA, null)
        val savedPackSha = prefs.getString(KEY_PACK_ZIP_SHA, null)
        val savedTag = prefs.getString(KEY_PACK_RELEASE_TAG, null)

        val expectedIndexSha = if (savedSource == PackSource.ONLINE_RELEASE && !savedIndexSha.isNullOrBlank()) {
            savedIndexSha
        } else {
            LoaderPin.INDEX_SHA256
        }
        val primaryIx = runCatching { LoaderPack.installed(root, expectedIndexSha) }.getOrNull()
        var fellBackToPinned = false
        val ix = primaryIx ?: if (expectedIndexSha != LoaderPin.INDEX_SHA256) {
            runCatching { LoaderPack.installed(root, LoaderPin.INDEX_SHA256) }.getOrNull()?.also {
                fellBackToPinned = true
                persistPackMeta(PackSource.PINNED_OFFLINE, LoaderPin.PACK_SHA256, LoaderPin.INDEX_SHA256, releaseTag = null)
            }
        } else {
            null
        }
        val resolvedSource = when {
            ix == null -> null
            fellBackToPinned -> PackSource.PINNED_OFFLINE
            savedSource == PackSource.ONLINE_RELEASE && !savedIndexSha.isNullOrBlank() -> PackSource.ONLINE_RELEASE
            else -> PackSource.PINNED_OFFLINE
        }
        val resolvedPackSha = when {
            ix == null -> null
            resolvedSource == PackSource.ONLINE_RELEASE -> savedPackSha
            else -> LoaderPin.PACK_SHA256
        }
        val resolvedTag = if (resolvedSource == PackSource.ONLINE_RELEASE) savedTag else null

        val custom = loadCustomFromPrefs()
        val useCustom = custom != null && prefs.getBoolean(KEY_USE_CUSTOM, false)
        _state.update {
            LoaderState(
                index = ix,
                custom = custom,
                useCustom = useCustom,
                packSource = resolvedSource,
                installedPackSha256 = resolvedPackSha,
                installedReleaseTag = resolvedTag,
                message = when {
                    useCustom -> "Using custom loaders (${custom.label}) — unverified"
                    ix != null && resolvedSource == PackSource.ONLINE_RELEASE ->
                        "Online pack ${resolvedTag ?: ""} installed (${ix.pairs.size} models)".trim()
                    ix != null -> "Pinned pack installed (${ix.pairs.size} models)"
                    custom != null -> "Custom loaders saved (${custom.label})"
                    else -> "No loader pack imported"
                },
            )
        }
        val savedId = prefs.getString(KEY_SELECTED_PAIR, null)
        val savedPair = if (ix != null && savedId != null) ix.pairs.firstOrNull { it.id == savedId } else null
        if (ix != null && savedPair != null) {
            verifyPairNow(ix, savedPair, switchToPack = !useCustom)
        }
    }

    /** Offline SAF zip import (strictly verified against compile-time [LoaderPin]). */
    fun import(uri: Uri) = worker.execute {
        _state.update { it.copy(busy = true, downloadProgress = null, message = "Importing offline pack…", error = false) }
        val imported = try {
            val res = ctx.contentResolver.openInputStream(uri)?.use {
                LoaderPack.importVerified(it, root, LoaderPin.PACK_SHA256, LoaderPin.INDEX_SHA256)
            } ?: throw LoaderPack.Refused("cannot open the picked file")
            persistPackMeta(PackSource.PINNED_OFFLINE, res.packSha256, res.indexSha256, releaseTag = null)
            _state.update {
                it.copy(
                    busy = false,
                    index = res.index,
                    selected = null,
                    lastCheck = null,
                    packSource = PackSource.PINNED_OFFLINE,
                    installedPackSha256 = res.packSha256,
                    installedReleaseTag = null,
                    downloadProgress = null,
                    message = "Imported offline: ${res.index.pairs.size} models, pinned SHA-256 verified",
                    error = false,
                )
            }
            res.index
        } catch (e: Exception) {
            val existing = reloadInstalledIndex()
            _state.update { cur ->
                val keepSelected = existing != null && cur.selected != null && existing.pairs.any { p -> p.id == cur.selected.id }
                cur.copy(
                    busy = false,
                    index = existing,
                    selected = if (keepSelected) cur.selected else null,
                    lastCheck = if (keepSelected) cur.lastCheck else null,
                    downloadProgress = null,
                    message = "Refused: ${e.message}",
                    error = true,
                )
            }
            null
        }
        if (imported != null) {
            val savedId = prefs.getString(KEY_SELECTED_PAIR, null)
            val savedPair = savedId?.let { id -> imported.pairs.firstOrNull { it.id == id } }
            if (savedPair != null) {
                verifyPairNow(imported, savedPair, switchToPack = !_state.value.useCustom)
            } else if (savedId != null) {
                prefs.edit().remove(KEY_SELECTED_PAIR).apply()
            }
        }
    }

    /**
     * Online FDL pack updater: downloads `fdl-pack-*.zip` over HTTPS from an official
     * GitHub Release, verifies its SHA-256 against the release's `SHA256SUMS` (plus
     * `LoaderPin.INDEX_SHA256` when the pack matches the built-in pin), validates every
     * extracted file against `fdl/index`, and swaps atomically into `filesDir/loaders/fdl`.
     */
    fun importOnline(release: ReleaseInfo, expectedPackSha256: String) = worker.execute {
        val url = release.fdlPackUrl
        if (url.isNullOrBlank() || !GitHubHosts.isAllowedHttpsUrl(url)) {
            _state.update { it.copy(error = true, message = "Refused: release has no trusted fdl-pack URL") }
            return@execute
        }
        _state.update {
            it.copy(
                busy = true,
                downloadProgress = 0f,
                message = "Downloading ${release.fdlPackName ?: "fdl-pack"} (${release.tagName})…",
                error = false,
            )
        }
        val imported = try {
            val conn = openAllowedHttpsStream(url)
            try {
                val totalHint = conn.contentLengthLong
                val expectedIdx = if (expectedPackSha256.equals(LoaderPin.PACK_SHA256, ignoreCase = true)) {
                    LoaderPin.INDEX_SHA256
                } else {
                    null
                }
                val res = conn.inputStream.use { stream ->
                    LoaderPack.importVerified(
                        zip = stream,
                        root = root,
                        expectedPackSha256 = expectedPackSha256,
                        expectedIndexSha256 = expectedIdx,
                        totalBytesHint = totalHint,
                        onProgress = { read, total ->
                            val frac = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                            _state.update { cur ->
                                cur.copy(
                                    downloadProgress = frac,
                                    message = if (total > 0L) {
                                        "Downloading ${release.tagName}: ${formatBytes(read)} / ${formatBytes(total)}"
                                    } else {
                                        "Downloading ${release.tagName}: ${formatBytes(read)}"
                                    },
                                )
                            }
                        },
                    )
                }
                persistPackMeta(PackSource.ONLINE_RELEASE, res.packSha256, res.indexSha256, releaseTag = release.tagName)
                _state.update {
                    it.copy(
                        busy = false,
                        index = res.index,
                        selected = null,
                        lastCheck = null,
                        packSource = PackSource.ONLINE_RELEASE,
                        installedPackSha256 = res.packSha256,
                        installedReleaseTag = release.tagName,
                        downloadProgress = null,
                        message = "Updated online (${release.tagName}): ${res.index.pairs.size} models verified",
                        error = false,
                    )
                }
                res.index
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val existing = reloadInstalledIndex()
            _state.update { cur ->
                val keepSelected = existing != null && cur.selected != null && existing.pairs.any { p -> p.id == cur.selected.id }
                cur.copy(
                    busy = false,
                    index = existing,
                    selected = if (keepSelected) cur.selected else null,
                    lastCheck = if (keepSelected) cur.lastCheck else null,
                    downloadProgress = null,
                    message = UserMessages.networkError(
                        e,
                        fallback = "Couldn't download loader pack — check your internet connection and try again.",
                    ),
                    error = true,
                )
            }
            null
        }
        if (imported != null) {
            val savedId = prefs.getString(KEY_SELECTED_PAIR, null)
            val savedPair = savedId?.let { id -> imported.pairs.firstOrNull { it.id == id } }
            if (savedPair != null) {
                verifyPairNow(imported, savedPair, switchToPack = !_state.value.useCustom)
            } else if (savedId != null) {
                prefs.edit().remove(KEY_SELECTED_PAIR).apply()
            }
        }
    }

    private fun openAllowedHttpsStream(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        for (hop in 0 until 5) {
            if (!GitHubHosts.isAllowedHttpsUrl(current)) {
                throw IOException("Refused untrusted redirect host")
            }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "spdhost-android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in 301..303 || code == 307 || code == 308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("HTTP $code without Location")
                current = URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("HTTP_CODE:$code")
            }
            return conn
        }
        throw IOException("Too many redirects")
    }

    private fun persistPackMeta(source: PackSource, packSha: String, indexSha: String, releaseTag: String?) {
        prefs.edit()
            .putString(KEY_PACK_SOURCE, source.key)
            .putString(KEY_PACK_ZIP_SHA, packSha)
            .putString(KEY_PACK_INDEX_SHA, indexSha)
            .putString(KEY_PACK_RELEASE_TAG, releaseTag)
            .commit()
    }

    private fun reloadInstalledIndex(): LoaderIndex? {
        val savedIdx = prefs.getString(KEY_PACK_INDEX_SHA, null)
        return (savedIdx?.let { runCatching { LoaderPack.installed(root, it) }.getOrNull() })
            ?: runCatching { LoaderPack.installed(root, LoaderPin.INDEX_SHA256) }.getOrNull()
    }

    fun pick(pair: LoaderPair) = worker.execute {
        val ix = _state.value.index ?: return@execute
        verifyPairNow(ix, pair, switchToPack = true)
    }

    fun selectCustom(enabled: Boolean) = worker.execute {
        val cur = _state.value
        if (enabled && cur.custom == null) return@execute
        prefs.edit().putBoolean(KEY_USE_CUSTOM, enabled).apply()
        _state.update {
            it.copy(
                useCustom = enabled,
                error = false,
                message = if (enabled) {
                    "Using custom loaders (${it.custom?.label}) — unverified"
                } else {
                    it.selected?.let { p -> "Selected ${p.id}" } ?: "Switched to pinned loader pack"
                },
            )
        }
    }

    fun saveCustomLoader(
        label: String,
        fdl1Uri: Uri?,
        fdl1Addr: String,
        fdl2Uri: Uri?,
        fdl2Addr: String,
        stubUri: Uri?,
        stubAddr: String?,
        clearStub: Boolean = false,
        onResult: (ok: Boolean, error: String?) -> Unit = { _, _ -> },
    ) = worker.execute {
        _state.update { it.copy(busy = true, message = "Saving custom loaders…", error = false) }
        try {
            val existing = _state.value.custom
            val cleanLabel = label.trim().ifEmpty { "Custom Chip" }
            val a1 = CustomLoader.normalizeHexAddr(fdl1Addr)
                ?: throw LoaderPack.Refused("Invalid FDL1 hex address: $fdl1Addr")
            val a2 = CustomLoader.normalizeHexAddr(fdl2Addr)
                ?: throw LoaderPack.Refused("Invalid FDL2 hex address: $fdl2Addr")

            val dir = customDir
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw LoaderPack.Refused("cannot create ${dir.path}")
            }

            val fdl1File = File(dir, "fdl1.bin")
            val (fdl1Name, fdl1Sha) = if (fdl1Uri != null) {
                val name = queryDisplayName(fdl1Uri) ?: "fdl1.bin"
                val (_, sha) = ctx.contentResolver.openInputStream(fdl1Uri)?.use {
                    CustomLoader.stageStream(it, fdl1File)
                } ?: throw LoaderPack.Refused("cannot open FDL1 file")
                name to sha
            } else if (existing != null && fdl1File.isFile) {
                existing.fdl1Name to existing.fdl1Sha256
            } else {
                throw LoaderPack.Refused("Pick an FDL1 binary file first")
            }

            val fdl2File = File(dir, "fdl2.bin")
            val (fdl2Name, fdl2Sha) = if (fdl2Uri != null) {
                val name = queryDisplayName(fdl2Uri) ?: "fdl2.bin"
                val (_, sha) = ctx.contentResolver.openInputStream(fdl2Uri)?.use {
                    CustomLoader.stageStream(it, fdl2File)
                } ?: throw LoaderPack.Refused("cannot open FDL2 file")
                name to sha
            } else if (existing != null && fdl2File.isFile) {
                existing.fdl2Name to existing.fdl2Sha256
            } else {
                throw LoaderPack.Refused("Pick an FDL2 binary file first")
            }

            val stubFile = File(dir, "stub.bin")
            val rawStubAddr = stubAddr?.trim().orEmpty()
            var finalStubPath: String? = null
            var finalStubAddr: String? = null
            var finalStubName: String? = null
            var finalStubSha: String? = null

            if (clearStub || (stubUri == null && rawStubAddr.isEmpty())) {
                stubFile.delete()
            } else if (stubUri != null) {
                val normStub = CustomLoader.normalizeHexAddr(rawStubAddr)
                    ?: throw LoaderPack.Refused("Invalid stub hex address: $rawStubAddr")
                val name = queryDisplayName(stubUri) ?: "stub.bin"
                val (_, sha) = ctx.contentResolver.openInputStream(stubUri)?.use {
                    CustomLoader.stageStream(it, stubFile)
                } ?: throw LoaderPack.Refused("cannot open stub file")
                finalStubPath = stubFile.absolutePath
                finalStubAddr = normStub
                finalStubName = name
                finalStubSha = sha
            } else if (existing?.hasStub == true && stubFile.isFile) {
                val normStub = CustomLoader.normalizeHexAddr(rawStubAddr)
                    ?: throw LoaderPack.Refused("Invalid stub hex address: $rawStubAddr")
                finalStubPath = stubFile.absolutePath
                finalStubAddr = normStub
                finalStubName = existing.stubName ?: "stub.bin"
                finalStubSha = existing.stubSha256
            } else if (rawStubAddr.isNotEmpty()) {
                throw LoaderPack.Refused("Pick a stub binary file or clear the stub address")
            }

            val cfg = CustomLoaderConfig(
                label = cleanLabel,
                fdl1Path = fdl1File.absolutePath,
                fdl1Addr = a1,
                fdl2Path = fdl2File.absolutePath,
                fdl2Addr = a2,
                stubPath = finalStubPath,
                stubAddr = finalStubAddr,
                fdl1Name = fdl1Name,
                fdl2Name = fdl2Name,
                stubName = finalStubName,
                fdl1Sha256 = fdl1Sha,
                fdl2Sha256 = fdl2Sha,
                stubSha256 = finalStubSha,
            )
            val errs = CustomLoader.validate(cfg)
            if (errs.isNotEmpty()) throw LoaderPack.Refused(errs.joinToString("; "))

            persistCustom(cfg)
            prefs.edit().putBoolean(KEY_USE_CUSTOM, true).apply()
            _state.update {
                it.copy(
                    busy = false,
                    custom = cfg,
                    useCustom = true,
                    message = "Custom loaders saved (${cfg.label}) — unverified",
                    error = false,
                )
            }
            onResult(true, null)
        } catch (e: Exception) {
            val msg = "Custom loader error: ${e.message}"
            _state.update {
                it.copy(
                    busy = false,
                    message = msg,
                    error = true,
                )
            }
            onResult(false, msg)
        }
    }

    fun clearCustomLoader() = worker.execute {
        runCatching { customDir.deleteRecursively() }
        prefs.edit()
            .remove(KEY_CUSTOM_LABEL)
            .remove(KEY_CUSTOM_FDL1_ADDR)
            .remove(KEY_CUSTOM_FDL2_ADDR)
            .remove(KEY_CUSTOM_STUB_ADDR)
            .remove(KEY_CUSTOM_FDL1_NAME)
            .remove(KEY_CUSTOM_FDL2_NAME)
            .remove(KEY_CUSTOM_STUB_NAME)
            .remove(KEY_CUSTOM_FDL1_SHA)
            .remove(KEY_CUSTOM_FDL2_SHA)
            .remove(KEY_CUSTOM_STUB_SHA)
            .putBoolean(KEY_USE_CUSTOM, false)
            .apply()
        _state.update {
            it.copy(
                custom = null,
                useCustom = false,
                error = false,
                message = it.selected?.let { p -> "Selected ${p.id}" } ?: "Custom loaders removed",
            )
        }
    }

    private fun loadCustomFromPrefs(): CustomLoaderConfig? {
        val label = prefs.getString(KEY_CUSTOM_LABEL, null) ?: return null
        val a1 = prefs.getString(KEY_CUSTOM_FDL1_ADDR, null) ?: return null
        val a2 = prefs.getString(KEY_CUSTOM_FDL2_ADDR, null) ?: return null
        val f1 = File(customDir, "fdl1.bin")
        val f2 = File(customDir, "fdl2.bin")
        if (!f1.isFile || !f2.isFile) return null
        val stubAddr = prefs.getString(KEY_CUSTOM_STUB_ADDR, null)
        val stubFile = File(customDir, "stub.bin")
        val hasStub = stubAddr != null && stubFile.isFile
        val cfg = CustomLoaderConfig(
            label = label,
            fdl1Path = f1.absolutePath,
            fdl1Addr = a1,
            fdl2Path = f2.absolutePath,
            fdl2Addr = a2,
            stubPath = if (hasStub) stubFile.absolutePath else null,
            stubAddr = if (hasStub) stubAddr else null,
            fdl1Name = prefs.getString(KEY_CUSTOM_FDL1_NAME, "fdl1.bin") ?: "fdl1.bin",
            fdl2Name = prefs.getString(KEY_CUSTOM_FDL2_NAME, "fdl2.bin") ?: "fdl2.bin",
            stubName = if (hasStub) prefs.getString(KEY_CUSTOM_STUB_NAME, "stub.bin") else null,
            fdl1Sha256 = prefs.getString(KEY_CUSTOM_FDL1_SHA, "") ?: "",
            fdl2Sha256 = prefs.getString(KEY_CUSTOM_FDL2_SHA, "") ?: "",
            stubSha256 = if (hasStub) prefs.getString(KEY_CUSTOM_STUB_SHA, null) else null,
        )
        return cfg.takeIf { CustomLoader.validate(it).isEmpty() }
    }

    private fun persistCustom(cfg: CustomLoaderConfig) {
        prefs.edit()
            .putString(KEY_CUSTOM_LABEL, cfg.label)
            .putString(KEY_CUSTOM_FDL1_ADDR, cfg.fdl1Addr)
            .putString(KEY_CUSTOM_FDL2_ADDR, cfg.fdl2Addr)
            .putString(KEY_CUSTOM_STUB_ADDR, cfg.stubAddr)
            .putString(KEY_CUSTOM_FDL1_NAME, cfg.fdl1Name)
            .putString(KEY_CUSTOM_FDL2_NAME, cfg.fdl2Name)
            .putString(KEY_CUSTOM_STUB_NAME, cfg.stubName)
            .putString(KEY_CUSTOM_FDL1_SHA, cfg.fdl1Sha256)
            .putString(KEY_CUSTOM_FDL2_SHA, cfg.fdl2Sha256)
            .putString(KEY_CUSTOM_STUB_SHA, cfg.stubSha256)
            .apply()
    }

    private fun verifyPairNow(ix: LoaderIndex, pair: LoaderPair, switchToPack: Boolean) {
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
            if (!v0.ok && err.isNotBlank()) v0.copy(reasons = v0.reasons + "core: ${err.trim().lines().last()}") else v0
        } catch (e: Exception) {
            LoadersCheck.Verdict(false, listOf("${e.javaClass.simpleName}: ${e.message}"), emptyMap())
        }
        if (v.ok) {
            val ed = prefs.edit().putString(KEY_SELECTED_PAIR, pair.id)
            if (switchToPack) ed.putBoolean(KEY_USE_CUSTOM, false)
            ed.apply()
        }
        _state.update {
            it.copy(
                busy = false,
                lastCheck = v,
                selected = if (v.ok) pair else null,
                useCustom = if (v.ok && switchToPack) false else it.useCustom,
                message = if (v.ok) {
                    if (switchToPack || !it.useCustom) "Selected ${pair.id}" else "Using custom loaders (${it.custom?.label}) — unverified"
                } else {
                    "Refused ${pair.id}"
                },
                error = !v.ok,
            )
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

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
        private const val KEY_USE_CUSTOM = "use_custom_loader"
        private const val KEY_PACK_SOURCE = "installed_pack_source"
        private const val KEY_PACK_ZIP_SHA = "installed_pack_zip_sha"
        private const val KEY_PACK_INDEX_SHA = "installed_pack_index_sha"
        private const val KEY_PACK_RELEASE_TAG = "installed_pack_release_tag"
        private const val KEY_CUSTOM_LABEL = "custom_loader_label"
        private const val KEY_CUSTOM_FDL1_ADDR = "custom_loader_fdl1_addr"
        private const val KEY_CUSTOM_FDL2_ADDR = "custom_loader_fdl2_addr"
        private const val KEY_CUSTOM_STUB_ADDR = "custom_loader_stub_addr"
        private const val KEY_CUSTOM_FDL1_NAME = "custom_loader_fdl1_name"
        private const val KEY_CUSTOM_FDL2_NAME = "custom_loader_fdl2_name"
        private const val KEY_CUSTOM_STUB_NAME = "custom_loader_stub_name"
        private const val KEY_CUSTOM_FDL1_SHA = "custom_loader_fdl1_sha"
        private const val KEY_CUSTOM_FDL2_SHA = "custom_loader_fdl2_sha"
        private const val KEY_CUSTOM_STUB_SHA = "custom_loader_stub_sha"
    }
}
