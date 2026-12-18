package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.PartsTable
import io.github.seuj09.spdhost.loader.CustomLoader
import io.github.seuj09.spdhost.loader.CustomLoaderConfig
import io.github.seuj09.spdhost.loader.LoaderIndex
import io.github.seuj09.spdhost.loader.LoaderPair
import io.github.seuj09.spdhost.loader.LoaderState
import java.io.File

/**
 * Builds the P1-5 read-only session commands the way menu.sh's run_session does
 * (E2), plus validated P2/V1.0 `--confirm-plan` write templates:
 * `--timeout 3000 [--no-line-state] [--step N] [--keep-going] --part-xml DIR/meta [keep_charge 0] [exec_addr|exec_addr2 EA STUB] fdl F1 A1 fdl F2 A2 …`.
 * Default [SessionOptions] preserves E2 golden traces byte-identically.
 * Every result goes through [EngineArgv.validate] or [EngineArgv.validateWriteTemplate].
 */
object SessionArgs {
    const val TIMEOUT_MS = "3000"

    enum class Ending(val word: String, val label: String, val writeOnly: Boolean = false) {
        RESET("reset", "Reset (reboot)", false),
        POWER_OFF("power-off", "Power off", false),
        REBOOT_RECOVERY("reboot-recovery", "Reboot Recovery", true),
        REBOOT_FASTBOOT("reboot-fastboot", "Reboot Fastboot", true);

        companion object {
            val READ_ONLY_ENDINGS: List<Ending> = listOf(RESET, POWER_OFF)
        }
    }

    enum class Slot(val word: String, val label: String) {
        A("a", "Slot A"),
        B("b", "Slot B"),
    }

    enum class RebootTarget(val word: String, val label: String) {
        RECOVERY("recovery", "Recovery"),
        FASTBOOT("fastboot", "Fastbootd"),
    }

    enum class MiscRebootMode(val word: String, val label: String) {
        RECOVERY("recovery", "Recovery"),
        FASTBOOT("fastboot", "Fastbootd"),
        WIPE("wipe", "Factory Reset (Wipe BCB)"),
    }

    enum class WriteSlotMode(val cmd: String, val label: String) {
        AUTO("write-parts", "Auto (from filenames)"),
        FORCE_A("write-parts-a", "Force Slot A"),
        FORCE_B("write-parts-b", "Force Slot B"),
    }

    /** What to dump: one/many partitions, or a named core preset. */
    sealed class Preset(val words: List<String>) {
        class One(name: String) : Preset(listOf(name))
        class Many(names: List<String>) : Preset(names)
        object AllLite : Preset(listOf("all_lite"))
        object All : Preset(listOf("all"))
        object Imei : Preset(listOf("imei"))
        object Modem : Preset(listOf("preset_modem"))
        object Resign : Preset(listOf("preset_resign"))
    }

    fun loaders(
        root: String,
        ix: LoaderIndex,
        pair: LoaderPair,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        val dir = "$root/fdl"
        val soc = ix.socs[pair.soc] ?: throw EngineArgv.Refused("unknown soc ${pair.soc}")
        val verb = if (options.execAddr2) "exec_addr2" else "exec_addr"
        val ea = when (options.hexMode) {
            HexMode.PRIMARY -> {
                val stub = ix.stubs[pair.soc]
                if (soc.stub != null && stub != null) listOf(verb, soc.stub, "$dir/$stub") else emptyList()
            }
            HexMode.ALT -> {
                val stub = ix.stubsAlt[pair.soc]
                val addr = soc.stubAlt
                if (addr != null && stub != null) listOf(verb, addr, "$dir/$stub")
                else throw EngineArgv.Refused("${pair.soc} has no alternate stub (stub_alt) in the pack")
            }
            HexMode.NONE -> emptyList()
        }
        val kc = if (!options.keepCharge) listOf("keep_charge", "0") else emptyList()
        return kc + ea + listOf("fdl", "$dir/${pair.fdl1}", soc.fdl1, "fdl", "$dir/${pair.fdl2}", soc.fdl2)
    }

    /** Builds loader argv for a BYO [CustomLoaderConfig] with [options]. */
    fun loadersFromCustom(
        custom: CustomLoaderConfig,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        val kc = if (!options.keepCharge) listOf("keep_charge", "0") else emptyList()
        return kc + CustomLoader.toLoaderArgs(custom, options.hexMode, options.execAddr2)
    }

    /** Resolves loader argv from whichever mode (pinned pack vs BYO custom) is active in [state]. */
    fun activeLoaders(
        root: String,
        state: LoaderState,
        options: SessionOptions = SessionOptions(),
    ): List<String> = when {
        state.useCustom && state.custom != null -> loadersFromCustom(state.custom, options)
        state.selected != null && state.index != null -> loaders(root, state.index, state.selected, options)
        else -> throw EngineArgv.Refused("no loader selected")
    }

    fun meta(dumpDir: String) = "$dumpDir/meta"
    fun partsFile(dumpDir: String) = "${meta(dumpDir)}/partition_list.txt"

    private fun leadingOpts(
        options: SessionOptions,
        keepGoing: Boolean = false,
        partXmlDir: String? = null,
    ): List<String> = buildList {
        add("--timeout")
        add(SessionOptions.clampTimeout(options.timeoutMs).toString())
        if (options.noLineState) add("--no-line-state")
        val step = SessionOptions.sanitizeStep(options.stepBytes)
        if (step > 0) {
            add("--step")
            add(step.toString())
        }
        when (options.kickMode) {
            KickMode.OFF -> Unit
            KickMode.DIAG_BROM -> add("--kick")
            KickMode.BOOTMODE -> {
                add("--kickto")
                add(SessionOptions.clampKickToMode(options.kickToMode).toString())
            }
        }
        when (options.reconnectStage) {
            ReconnectStage.OFF -> Unit
            ReconnectStage.AUTO -> add("--stage")
            ReconnectStage.FDL1 -> {
                add("--stage")
                add("1")
            }
            ReconnectStage.FDL2 -> {
                add("--stage")
                add("2")
            }
        }
        if (keepGoing) add("--keep-going")
        if (partXmlDir != null) {
            add("--part-xml")
            add(partXmlDir)
        }
    }

    private fun rawdataTokens(options: SessionOptions): List<String> {
        val m = SessionOptions.clampRawdataMode(options.rawdataMode)
        return if (m in 1..SessionOptions.MAX_RAWDATA_MODE) listOf("rawdata", m.toString()) else emptyList()
    }

    private fun requireReadOnlyEnding(ending: Ending) {
        if (ending.writeOnly) {
            throw EngineArgv.Refused("${ending.word} is only allowed on planned write sessions")
        }
    }

    /** BootROM hello: menu.sh `run_session ping` -> `--timeout 3000 ping` (E2 golden hello). */
    fun hello(options: SessionOptions = SessionOptions()): List<String> =
        (leadingOpts(options) + "ping").also(EngineArgv::validate)

    /** Diag-mode kick probe: sends `--kick` (or `--kickto N` if BOOTMODE) + `ping`. */
    fun diagKickPing(options: SessionOptions = SessionOptions()): List<String> {
        val effective = if (options.kickMode == KickMode.OFF) {
            options.copy(kickMode = KickMode.DIAG_BROM)
        } else {
            options
        }
        return (leadingOpts(effective) + "ping").also(EngineArgv::validate)
    }

    /** Reconnect stage probe: sends `--stage [1|2]` + `ping`. */
    fun reconnectStagePing(options: SessionOptions = SessionOptions()): List<String> {
        val effective = if (options.reconnectStage == ReconnectStage.OFF) {
            options.copy(reconnectStage = ReconnectStage.AUTO)
        } else {
            options
        }
        return (leadingOpts(effective) + "ping").also(EngineArgv::validate)
    }

    /** Read-only NAND ID probe after loading both FDLs. */
    fun nandIdProbe(
        loaders: List<String>,
        options: SessionOptions = SessionOptions(),
        ending: Ending = Ending.RESET,
        nandIdHex: String? = null,
    ): List<String> {
        requireReadOnlyEnding(ending)
        val cmd = if (nandIdHex != null) listOf("nand_id", nandIdHex) else listOf("nand_id")
        return (leadingOpts(options) + loaders + cmd + listOf(ending.word)).also(EngineArgv::validate)
    }

    fun parts(
        loaders: List<String>,
        dumpDir: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), ending.word)).also(EngineArgv::validate)

    fun chipUid(
        loaders: List<String>,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options) + loaders + listOf("chip-uid", ending.word)).also(EngineArgv::validate)

    /** Safe read-only smoke test: read partition table + chip UID in one session. */
    fun smokeTest(
        loaders: List<String>,
        dumpDir: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "chip-uid", ending.word)).also(EngineArgv::validate)

    /** Standalone reboot or power-off via FDL2 (menu.sh [2] system / power off). */
    fun powerControl(
        loaders: List<String>,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options) + loaders + listOf(ending.word)).also(EngineArgv::validate)

    /** Export live partition map XML to [outXmlFile] (read-only, menu.sh [8] -> new). */
    fun exportPartitionXml(
        loaders: List<String>,
        dumpDir: String,
        outXmlFile: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("partition-list", outXmlFile, ending.word)).also(EngineArgv::validate)

    /** Live read-only partition size probe (menu.sh [10] -> [12]). */
    fun partSize(
        loaders: List<String>,
        dumpDir: String,
        partName: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "part-size", partName, ending.word)).also(EngineArgv::validate)

    /** Read-only bootloader lock status read: 64 bytes at miscdata+8192 (unlock.sh). */
    fun readUnlockStatus(
        loaders: List<String>,
        outFile: String,
        ending: Ending = Ending.RESET,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options) + loaders +
            listOf("read-part", "miscdata", "8192", "64", outFile, ending.word)).also(EngineArgv::validate)

    /** Unlock Step 1 (read-only): back up splloader (256 KiB) + uboot into [workDir]. */
    fun unlockBackup(
        loaders: List<String>,
        dumpDir: String,
        splOutFile: String,
        workDir: String,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "read-part", "splloader", "0", "262144", splOutFile, "dump", "uboot", workDir, "reset"))
            .also(EngineArgv::validate)

    /** Unlock Step 5 (single-FDL): send generated spl-unlock.bin as FDL1 (disconnect = success). */
    fun unlockSendLoader(
        splUnlockPath: String,
        fdl1Addr: String,
        execAddr: String? = null,
        execStubPath: String? = null,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        val kc = if (!options.keepCharge) listOf("keep_charge", "0") else emptyList()
        val ea = if (execAddr != null && execStubPath != null && options.hexMode != HexMode.NONE) {
            val verb = if (options.execAddr2) "exec_addr2" else "exec_addr"
            listOf(verb, execAddr, execStubPath)
        } else {
            emptyList()
        }
        return (leadingOpts(options) + kc + ea + listOf("fdl", splUnlockPath, fdl1Addr)).also(EngineArgv::validate)
    }

    fun dump(
        loaders: List<String>,
        dumpDir: String,
        preset: Preset,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, keepGoing = true, partXmlDir = meta(dumpDir)) + loaders +
            listOf("ops", "dump", dumpDir) + preset.words.flatMap { listOf("--preset", it) } +
            ending.word).also(EngineArgv::validate)

    /** True when [name] has no `_a`/`_b` suffix and both twins exist in [table]. */
    fun isUnsuffixedAbPair(name: String, table: PartsTable?): Boolean {
        if (name.endsWith("_a") || name.endsWith("_b")) return false
        val names = table?.names ?: return false
        return "${name}_a" in names && "${name}_b" in names
    }

    // ---- P2 / V1.0 planned-write templates (planned offline via `spdhost plan`, then run with `--confirm-plan SHA`) ----

    fun writePart(
        loaders: List<String>,
        dumpDir: String,
        partitionName: String,
        stagedImagePath: String,
        ending: Ending,
        table: PartsTable? = null,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        if (!EngineArgv.writePartNameOk(partitionName)) {
            throw EngineArgv.Refused("partition '$partitionName' is blocked from direct write-part")
        }
        if (isUnsuffixedAbPair(partitionName, table)) {
            throw EngineArgv.Refused(
                "'$partitionName' is an A/B pair (${partitionName}_a and ${partitionName}_b); pick an explicit slot",
            )
        }
        return (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir)) + rawdataTokens(options) +
            listOf("write-part", partitionName, stagedImagePath, ending.word))
            .also(EngineArgv::validateWriteTemplate)
    }

    /**
     * Guarded `--confirm-plan` template to restore a SHA-256 verified
     * `meta/misc-before-*.img` backup back to `misc`. Arbitrary paths are refused.
     */
    fun restoreMiscBackup(
        loaders: List<String>,
        metaDir: String,
        backupFile: String,
        ending: Ending = Ending.RESET,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        if (!EngineArgv.isGuardedMiscBackupPath(backupFile)) {
            throw EngineArgv.Refused("misc restore only permits verified meta/misc-before-*.img backups")
        }
        val cleanMeta = metaDir.trimEnd('/').let { if (it.endsWith("/meta")) it else meta(it) }
        val partsPath = "$cleanMeta/partition_list.txt"
        return (leadingOpts(options, partXmlDir = cleanMeta) + loaders +
            listOf("parts", partsPath) + rawdataTokens(options) +
            listOf("write-part", "misc", backupFile, ending.word))
            .also(EngineArgv::validateWriteTemplate)
    }

    fun restoreMiscBackup(
        loaders: List<String>,
        metaDir: String,
        backupFile: File,
        ending: Ending = Ending.RESET,
        options: SessionOptions = SessionOptions(),
    ): List<String> = restoreMiscBackup(loaders, metaDir, backupFile.absolutePath, ending, options)

    fun writeParts(
        loaders: List<String>,
        partXmlDumpDir: String,
        sourceDumpDir: String,
        mode: WriteSlotMode,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(partXmlDumpDir)) + loaders +
            listOf("parts", partsFile(partXmlDumpDir)) + rawdataTokens(options) +
            listOf(mode.cmd, sourceDumpDir, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun writeFiles(
        loaders: List<String>,
        partXmlDumpDir: String,
        stagedBatchDir: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(partXmlDumpDir)) + loaders +
            listOf("parts", partsFile(partXmlDumpDir)) + rawdataTokens(options) +
            listOf("write-files", stagedBatchDir, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun eraseSafePart(
        loaders: List<String>,
        dumpDir: String,
        partName: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        if (partName !in EngineArgv.SAFE_ERASE_PARTS) {
            throw EngineArgv.Refused(
                "safe erase only allows ${EngineArgv.SAFE_ERASE_PARTS.sorted().joinToString("/")} (refused '$partName')",
            )
        }
        return erasePart(loaders, dumpDir, partName, ending, table = null, options = options)
    }

    /** Guarded `erase-part` for any non-protected partition (matches menu.sh [10]->[13]). */
    fun erasePart(
        loaders: List<String>,
        dumpDir: String,
        partName: String,
        ending: Ending,
        table: PartsTable? = null,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        if (!EngineArgv.erasePartNameOk(partName)) {
            throw EngineArgv.Refused("partition '$partName' is protected and cannot be erased")
        }
        if (isUnsuffixedAbPair(partName, table)) {
            throw EngineArgv.Refused(
                "'$partName' is an A/B pair (${partName}_a and ${partName}_b); pick an explicit slot",
            )
        }
        return (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "erase-part", partName, ending.word))
            .also(EngineArgv::validateWriteTemplate)
    }

    fun miscReboot(
        loaders: List<String>,
        dumpDir: String,
        target: RebootTarget,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "ops", "misc-reboot", target.word, dumpDir))
            .also(EngineArgv::validateWriteTemplate)

    /** Factory reset via recovery wipe BCB (`ops misc-reboot wipe DIR`, PLAN_DANGEROUS). */
    fun factoryResetWipe(
        loaders: List<String>,
        dumpDir: String,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "ops", "misc-reboot", MiscRebootMode.WIPE.word, dumpDir))
            .also(EngineArgv::validateWriteTemplate)

    /** Unlock Step 3 (`--confirm-plan`, PLAN_DANGEROUS): erase splloader_bak then splloader. */
    fun unlockEraseSpl(
        loaders: List<String>,
        dumpDir: String,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "danger-erase", "splloader_bak", "danger-erase", "splloader", "reset"))
            .also(EngineArgv::validateWriteTemplate)

    /** Unlock Step 4 (`--confirm-plan`): flash model-specific fdl2-cboot.bin onto uboot / uboot_a / uboot_b. */
    fun unlockFlashCboot(
        loaders: List<String>,
        dumpDir: String,
        ubootPart: String,
        cbootPath: String,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "write-part-plain", ubootPart, cbootPath, "reset"))
            .also(EngineArgv::validateWriteTemplate)

    /** Unlock Step 6 (`--confirm-plan`): mandatory restore of backed-up splloader + uboot. */
    fun unlockRestoreBackup(
        loaders: List<String>,
        dumpDir: String,
        splBackupPath: String,
        ubootPart: String,
        ubootBackupPath: String,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf(
                "parts", partsFile(dumpDir),
                "write-part", "splloader", splBackupPath,
                "write-part", ubootPart, ubootBackupPath,
                "reset",
            ))
            .also(EngineArgv::validateWriteTemplate)

    fun setActive(
        loaders: List<String>,
        dumpDir: String,
        slot: Slot,
        ending: Ending? = Ending.RESET,
        bcb: RebootTarget? = null,
        options: SessionOptions = SessionOptions(),
    ): List<String> {
        val tail = if (bcb != null) listOf("--bcb", bcb.word) else listOf("--ending", (ending ?: Ending.RESET).word)
        return (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "ops", "set-active", slot.word, dumpDir) + tail)
            .also(EngineArgv::validateWriteTemplate)
    }

    fun verity(
        loaders: List<String>,
        dumpDir: String,
        backupDir: String,
        enable: Boolean,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "verity", if (enable) "1" else "0", backupDir, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun frpReset(
        loaders: List<String>,
        dumpDir: String,
        backupFile: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "frp-reset", backupFile, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun repartition(
        loaders: List<String>,
        dumpDir: String,
        stagedXmlPath: String,
        ending: Ending,
        options: SessionOptions = SessionOptions(),
    ): List<String> =
        (leadingOpts(options, partXmlDir = meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "repartition", stagedXmlPath, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    /**
     * Folders that must exist before the session (Debugger #30 leftover 1):
     * `ops dump` / `parts` do not create the `--part-xml` folder themselves,
     * nor do `verity` / `frp-reset` create missing backup parent folders.
     */
    fun dirsToCreate(commands: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        val px = commands.indexOf("--part-xml")
        if (px >= 0 && px + 1 < commands.size) out += commands[px + 1]
        val vi = commands.indexOf("verity")
        if (vi >= 0 && vi + 2 < commands.size) out += commands[vi + 2]
        val fi = commands.indexOf("frp-reset")
        if (fi >= 0 && fi + 1 < commands.size) File(commands[fi + 1]).parent?.let { out += it }
        val pl = commands.indexOf("partition-list")
        if (pl >= 0 && pl + 1 < commands.size) File(commands[pl + 1]).parent?.let { out += it }
        val rp = commands.indexOf("read-part")
        if (rp >= 0 && rp + 4 < commands.size) File(commands[rp + 4]).parent?.let { out += it }
        val dm = commands.indices.firstOrNull { idx ->
            commands[idx] == "dump" && (idx == 0 || commands[idx - 1] != "ops")
        }
        if (dm != null && dm + 2 < commands.size) out += commands[dm + 2]
        return out.toList()
    }
}
