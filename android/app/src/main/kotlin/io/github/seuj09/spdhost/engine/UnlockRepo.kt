package io.github.seuj09.spdhost.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.seuj09.spdhost.loader.LoaderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.concurrent.Executors

enum class UnlockStage(val stepIndex: Int, val label: String) {
    IDLE(0, "Ready to start"),
    BACKED_UP(1, "Step 1 done: splloader & uboot backed up"),
    GENERATED(2, "Step 2 done: spl-unlock.bin built"),
    ERASED(3, "Step 3 done: splloader erased — phone won't boot until Step 6"),
    CBOOT_FLASHED(4, "Step 4 done: fdl2-cboot written to uboot"),
    UNLOCK_SENT(5, "Step 5 done: unlock loader sent"),
    STATUS_READ(5, "Lock status read — restore backup next"),
    RESTORED(6, "Step 6 done: splloader & uboot restored"),
}

data class UnlockLockStatus(
    val unlocked: Boolean,
    val summary: String,
    val asciiPreview: String,
)

data class UnlockState(
    val stage: UnlockStage = UnlockStage.IDLE,
    val busy: Boolean = false,
    val workDir: File? = null,
    val splBackup: File? = null,
    val ubootBackup: File? = null,
    val ubootRow: String? = null,
    val splUnlockFile: File? = null,
    val usedLegacy: Boolean = false,
    val patchedZeroSites: Boolean = false,
    val customCboot: File? = null,
    val customCbootName: String? = null,
    val lockStatus: UnlockLockStatus? = null,
    val message: String? = null,
    val error: String? = null,
) {
    /** True when splloader has been erased and Step 6 restore hasn't completed yet. */
    val needsRestore: Boolean
        get() = stage in setOf(
            UnlockStage.ERASED,
            UnlockStage.CBOOT_FLASHED,
            UnlockStage.UNLOCK_SENT,
            UnlockStage.STATUS_READ,
        ) && splBackup?.isFile == true && ubootBackup?.isFile == true && ubootRow != null
}

/**
 * Crash-safe state machine for the 5-session Guided Bootloader Unlock workflow
 * (matching `no-root/scripts/lib/unlock.sh`) plus standalone lock-status decoding
 * (`miscdata+8192`).
 *
 * Persists active backup paths under `noBackupFilesDir/unlock-work/state.properties`
 * so even if the app is killed mid-unlock, reopening the wizard immediately offers
 * one-tap Step 6 restoration of `splloader` + `uboot`.
 */
class UnlockRepo(private val ctx: Context) {
    private val _state = MutableStateFlow(UnlockState())
    val state: StateFlow<UnlockState> = _state.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "unlock-repo").apply { isDaemon = true }
    }

    private val rootDir: File get() = File(ctx.noBackupFilesDir, "unlock-work")
    private val stateFile: File get() = File(rootDir, "state.properties")
    private val customCbootFile: File get() = File(rootDir, "custom-fdl2-cboot.bin")

    fun load() = worker.execute {
        val loaded = readPersistedState()
        _state.value = loaded
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** Resolves model-specific `fdl2-cboot.bin` beside the selected model's FDL1, or custom SAF cboot. */
    fun resolveCboot(loadersRoot: File, loaders: LoaderState): File? {
        val custom = _state.value.customCboot?.takeIf { it.isFile && it.length() > 0L }
        if (custom != null) return custom
        if (loaders.useCustom) return null
        val pair = loaders.selected ?: return null
        // Match unlock.sh: refuse generic 'universal' unless user explicitly picks custom cboot.
        if (pair.id.endsWith("/universal")) return null
        val fdl1 = File(File(loadersRoot, "fdl"), pair.fdl1)
        val beside = fdl1.parentFile?.let { File(it, "fdl2-cboot.bin") }
        return beside?.takeIf { it.isFile && it.length() > 0L }
    }

    /** Returns the active FDL1 hex address for single-FDL Step 5 execution. */
    fun resolveFdl1Addr(loaders: LoaderState): String? = when {
        loaders.useCustom -> loaders.custom?.fdl1Addr
        loaders.selected != null && loaders.index != null -> loaders.index.socs[loaders.selected.soc]?.fdl1
        else -> null
    }

    fun stageCustomCboot(uri: Uri) = worker.execute {
        _state.update { it.copy(busy = true, error = null, message = "Loading fdl2-cboot.bin…") }
        runCatching {
            rootDir.mkdirs()
            val name = queryDisplayName(uri) ?: "fdl2-cboot.bin"
            val input = ctx.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Couldn't open selected file")
            val bytes = input.use { it.readBytes() }
            if (bytes.isEmpty() || bytes.size > 16 * 1024 * 1024) {
                throw IllegalArgumentException("Invalid cboot file size (${bytes.size} bytes)")
            }
            customCbootFile.writeBytes(bytes)
            name
        }.onSuccess { name ->
            _state.update {
                it.copy(
                    busy = false,
                    customCboot = customCbootFile,
                    customCbootName = name,
                    message = "Loaded custom cboot: $name (${formatBytes(customCbootFile.length())})",
                    error = null,
                )
            }
            persistCurrent()
        }.onFailure { e ->
            _state.update { it.copy(busy = false, error = e.message ?: "Couldn't load cboot file") }
        }
    }

    fun clearCustomCboot() = worker.execute {
        runCatching { customCbootFile.delete() }
        _state.update { it.copy(customCboot = null, customCbootName = null) }
        persistCurrent()
    }

    /** Allocates a fresh workspace directory for Step 1 backup. */
    fun prepareNewWorkDir(): Pair<File, File> {
        rootDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dir = File(rootDir, "unlock-$stamp")
        var n = 1
        while (dir.exists()) {
            dir = File(rootDir, "unlock-$stamp-$n")
            n++
        }
        dir.mkdirs()
        val spl = File(dir, "splloader.img")
        _state.update {
            it.copy(
                workDir = dir,
                splBackup = spl,
                ubootBackup = null,
                ubootRow = null,
                splUnlockFile = null,
                usedLegacy = false,
                patchedZeroSites = false,
                lockStatus = null,
                error = null,
                message = "Backup folder ready: ${dir.name}",
            )
        }
        persistCurrent()
        return dir to spl
    }

    /** Allocates a status output file for standalone or Step 5b lock status read. */
    fun statusOutputFile(): File {
        val base = _state.value.workDir?.takeIf { it.isDirectory } ?: rootDir.also { it.mkdirs() }
        return File(base, "unlock-status.bin")
    }

    /** Validates Step 1 backup files (`splloader.img` == 262,144 B and non-empty `uboot*.img`). */
    fun verifyStep1Backup(workDir: File = _state.value.workDir ?: rootDir) = worker.execute {
        val spl = File(workDir, "splloader.img")
        if (!spl.isFile || spl.length() != SPLLOADER_BYTES) {
            _state.update {
                it.copy(
                    error = "splloader backup is missing or incomplete (${if (spl.isFile) spl.length() else 0} of $SPLLOADER_BYTES bytes). Nothing was erased.",
                )
            }
            return@execute
        }
        val candidates = listOf("uboot_a.img" to "uboot_a", "uboot_b.img" to "uboot_b", "uboot.img" to "uboot")
        val picked = candidates.firstOrNull { (fname, _) ->
            val f = File(workDir, fname)
            f.isFile && f.length() > 0L
        }
        if (picked == null) {
            _state.update {
                it.copy(error = "uboot backup was not found in ${workDir.name}. Nothing was erased.")
            }
            return@execute
        }
        val ubootFile = File(workDir, picked.first)
        _state.update {
            it.copy(
                stage = UnlockStage.BACKED_UP,
                workDir = workDir,
                splBackup = spl,
                ubootBackup = ubootFile,
                ubootRow = picked.second,
                error = null,
                message = "Backed up splloader (${formatBytes(spl.length())}) and ${picked.first} (${formatBytes(ubootFile.length())}).",
            )
        }
        persistCurrent()
    }

    /** Offline Step 2: run `libspdhost.so gen-spl-unlock` (or `gen-spl-unlock-legacy`) on backed-up splloader. */
    fun generateSplUnlock(legacy: Boolean = false) = worker.execute {
        val s = _state.value
        val work = s.workDir ?: run {
            _state.update { it.copy(error = "Run Step 1 backup first.") }
            return@execute
        }
        val spl = s.splBackup?.takeIf { it.isFile && it.length() == SPLLOADER_BYTES } ?: run {
            _state.update { it.copy(error = "Valid 256 KiB splloader backup not found.") }
            return@execute
        }
        val core = CoreRunner.corePath(ctx)
        if (!core.isFile) {
            _state.update { it.copy(error = "Flashing core binary is missing from this APK.") }
            return@execute
        }
        val cmd = if (legacy) "gen-spl-unlock-legacy" else "gen-spl-unlock"
        val out = File(work, if (legacy) "spl-unlock-legacy.bin" else "spl-unlock.bin")
        _state.update { it.copy(busy = true, error = null, message = "Building ${out.name}…") }

        val res = runCatching {
            val pb = ProcessBuilder(core.path, cmd, spl.absolutePath, out.absolutePath).redirectErrorStream(true)
            CoreEnv.sanitize(pb.environment())
            val p = pb.start()
            p.outputStream.close()
            val text = p.inputStream.bufferedReader().use { it.readText().trim() }
            var rc: Int? = null
            val w = Thread { rc = runCatching { p.waitFor() }.getOrNull() }.apply { isDaemon = true; start() }
            w.join(15_000L)
            if (w.isAlive) p.destroy()
            Triple(rc, text, out.isFile && out.length() > 0L)
        }.getOrElse { Triple(null, it.message ?: "error", false) }

        val (rc, output, exists) = res
        val zeroPatched = output.contains("patched 0 signature site", ignoreCase = true)
        if (rc == 0 && exists && !zeroPatched) {
            _state.update {
                it.copy(
                    busy = false,
                    stage = UnlockStage.GENERATED,
                    splUnlockFile = out,
                    usedLegacy = legacy,
                    patchedZeroSites = false,
                    error = null,
                    message = "Built ${out.name} (${formatBytes(out.length())}). ${output.lines().lastOrNull().orEmpty()}".trim(),
                )
            }
            persistCurrent()
        } else if (rc == 0 && exists && zeroPatched) {
            _state.update {
                it.copy(
                    busy = false,
                    splUnlockFile = null,
                    usedLegacy = legacy,
                    patchedZeroSites = true,
                    error = if (legacy) {
                        "Neither standard nor legacy pattern matched this splloader. Stopping safely before any erase."
                    } else {
                        "Standard pattern matched 0 signature sites. Try the Legacy algorithm below (read-only)."
                    },
                )
            }
            persistCurrent()
        } else {
            _state.update {
                it.copy(
                    busy = false,
                    error = output.ifEmpty { "$cmd failed (exit ${rc ?: "timeout"}). Nothing was erased." },
                )
            }
        }
    }

    /** Updates stage after a device session finishes cleanly (Steps 3, 4, 5, 6). */
    fun onSessionCompleted(commands: List<String>, rc: Int?) = worker.execute {
        val cur = _state.value
        when {
            "read-part" in commands && "splloader" in commands && "dump" in commands && "uboot" in commands -> {
                if (rc == 0 && cur.workDir != null) {
                    verifyStep1BackupNow(cur.workDir)
                }
            }
            "danger-erase" in commands && "splloader" in commands -> {
                if (rc == 0) {
                    _state.update {
                        it.copy(
                            stage = UnlockStage.ERASED,
                            error = null,
                            message = "splloader erased. Continue to Step 4 (or Step 6 to restore).",
                        )
                    }
                    persistCurrent()
                }
            }
            "write-part-plain" in commands -> {
                if (rc == 0) {
                    _state.update {
                        it.copy(
                            stage = UnlockStage.CBOOT_FLASHED,
                            error = null,
                            message = "fdl2-cboot written. Continue to Step 5 (send unlock loader).",
                        )
                    }
                    persistCurrent()
                }
            }
            commands.count { it == "fdl" } == 1 -> {
                // Single-FDL unlock loader disconnects on success, so any exit advances to Status/Restore.
                _state.update {
                    it.copy(
                        stage = UnlockStage.UNLOCK_SENT,
                        error = null,
                        message = "Unlock loader sent. Read lock status next, then restore backup in Step 6.",
                    )
                }
                persistCurrent()
            }
            "read-part" in commands && "miscdata" in commands -> {
                val idx = commands.indexOf("read-part")
                val outPath = commands.getOrNull(idx + 4)
                val outFile = outPath?.let { File(it) }
                if (rc == 0 && outFile != null && outFile.isFile) {
                    val decoded = decodeLockStatus(outFile.readBytes())
                    _state.update {
                        it.copy(
                            stage = if (it.stage == UnlockStage.UNLOCK_SENT) UnlockStage.STATUS_READ else it.stage,
                            lockStatus = decoded,
                            error = null,
                            message = decoded.summary,
                        )
                    }
                    persistCurrent()
                }
            }
            "write-part" in commands && "splloader" in commands -> {
                if (rc == 0) {
                    _state.update {
                        it.copy(
                            stage = UnlockStage.RESTORED,
                            error = null,
                            message = "Restored splloader and ${cur.ubootRow ?: "uboot"}. Phone can boot normally now.",
                        )
                    }
                    persistCurrent()
                }
            }
        }
    }

    private fun verifyStep1BackupNow(workDir: File) {
        val spl = File(workDir, "splloader.img")
        if (!spl.isFile || spl.length() != SPLLOADER_BYTES) return
        val candidates = listOf("uboot_a.img" to "uboot_a", "uboot_b.img" to "uboot_b", "uboot.img" to "uboot")
        val picked = candidates.firstOrNull { (fname, _) ->
            val f = File(workDir, fname)
            f.isFile && f.length() > 0L
        } ?: return
        val ubootFile = File(workDir, picked.first)
        _state.update {
            it.copy(
                stage = UnlockStage.BACKED_UP,
                workDir = workDir,
                splBackup = spl,
                ubootBackup = ubootFile,
                ubootRow = picked.second,
                error = null,
                message = "Step 1 complete: backed up splloader + ${picked.first}.",
            )
        }
        persistCurrent()
    }

    /** Resets wizard state after a finished restore (or when nothing was erased). */
    fun resetWizard() = worker.execute {
        if (_state.value.needsRestore) {
            _state.update { it.copy(error = "Restore splloader & uboot first before clearing this session.") }
            return@execute
        }
        runCatching { stateFile.delete() }
        val custom = customCbootFile.takeIf { it.isFile && it.length() > 0L }
        _state.value = UnlockState(
            customCboot = custom,
            customCbootName = if (custom != null) _state.value.customCbootName ?: "fdl2-cboot.bin" else null,
        )
    }

    private fun persistCurrent() {
        runCatching {
            val s = _state.value
            rootDir.mkdirs()
            val p = Properties()
            p.setProperty("stage", s.stage.name)
            s.workDir?.absolutePath?.let { p.setProperty("workDir", it) }
            s.splBackup?.absolutePath?.let { p.setProperty("splBackup", it) }
            s.ubootBackup?.absolutePath?.let { p.setProperty("ubootBackup", it) }
            s.ubootRow?.let { p.setProperty("ubootRow", it) }
            s.splUnlockFile?.absolutePath?.let { p.setProperty("splUnlockFile", it) }
            p.setProperty("usedLegacy", s.usedLegacy.toString())
            s.customCbootName?.let { p.setProperty("customCbootName", it) }
            stateFile.outputStream().use { p.store(it, "spdhost unlock state") }
        }
    }

    private fun readPersistedState(): UnlockState {
        val custom = customCbootFile.takeIf { it.isFile && it.length() > 0L }
        if (!stateFile.isFile) {
            return UnlockState(customCboot = custom, customCbootName = if (custom != null) "fdl2-cboot.bin" else null)
        }
        return runCatching {
            val p = Properties()
            stateFile.inputStream().use { p.load(it) }
            val stage = runCatching { UnlockStage.valueOf(p.getProperty("stage", "IDLE")) }.getOrDefault(UnlockStage.IDLE)
            val workDir = p.getProperty("workDir")?.let(::File)?.takeIf { it.isDirectory }
            val spl = p.getProperty("splBackup")?.let(::File)?.takeIf { it.isFile }
            val uboot = p.getProperty("ubootBackup")?.let(::File)?.takeIf { it.isFile }
            val ubootRow = p.getProperty("ubootRow")?.takeIf { it.isNotBlank() }
            val unlockFile = p.getProperty("splUnlockFile")?.let(::File)?.takeIf { it.isFile }
            val statusFile = workDir?.let { File(it, "unlock-status.bin") }?.takeIf { it.isFile }
            val lockStatus = statusFile?.let { runCatching { decodeLockStatus(it.readBytes()) }.getOrNull() }
            UnlockState(
                stage = stage,
                workDir = workDir,
                splBackup = spl,
                ubootBackup = uboot,
                ubootRow = ubootRow,
                splUnlockFile = unlockFile,
                usedLegacy = p.getProperty("usedLegacy") == "true",
                customCboot = custom,
                customCbootName = p.getProperty("customCbootName") ?: if (custom != null) "fdl2-cboot.bin" else null,
                lockStatus = lockStatus,
            )
        }.getOrElse {
            UnlockState(customCboot = custom, customCbootName = if (custom != null) "fdl2-cboot.bin" else null)
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        const val SPLLOADER_BYTES = 262_144L

        /** Decodes the 64-byte slice at `miscdata+8192` (matching unlock.sh unlock_describe_status). */
        fun decodeLockStatus(bytes: ByteArray): UnlockLockStatus {
            if (bytes.isEmpty()) {
                return UnlockLockStatus(false, "No status bytes read from miscdata.", "")
            }
            val allZero = bytes.all { it == 0.toByte() }
            if (allZero) {
                return UnlockLockStatus(
                    unlocked = false,
                    summary = "Bootloader is LOCKED (64 zero bytes at miscdata+8192).",
                    asciiPreview = "00 00 … (all zeros)",
                )
            }
            val ascii = buildString {
                for (b in bytes) {
                    val v = b.toInt() and 0xff
                    if (v in 0x20..0x7e) append(v.toChar()) else if (v != 0) append('.')
                }
            }.trim()
            return UnlockLockStatus(
                unlocked = true,
                summary = "Bootloader is UNLOCKED (unlock token present at miscdata+8192).",
                asciiPreview = ascii.ifEmpty { bytes.take(16).joinToString(" ") { "%02x".format(Locale.US, it) } },
            )
        }
    }
}
