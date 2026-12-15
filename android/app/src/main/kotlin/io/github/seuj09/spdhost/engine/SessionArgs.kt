package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.PartsTable
import io.github.seuj09.spdhost.loader.LoaderIndex
import io.github.seuj09.spdhost.loader.LoaderPair
import java.io.File

/**
 * Builds the P1-5 read-only session commands the way menu.sh's run_session does
 * (E2), plus validated P2 `--confirm-plan` write templates:
 * `--timeout 3000 [--keep-going] --part-xml DIR/meta exec_addr EA STUB fdl F1 A1 fdl F2 A2 …`.
 * Every result goes through [EngineArgv.validate] or [EngineArgv.validateWriteTemplate].
 */
object SessionArgs {
    const val TIMEOUT_MS = "3000"

    enum class Ending(val word: String, val label: String) {
        RESET("reset", "Reset (reboot)"),
        POWER_OFF("power-off", "Power off"),
    }

    enum class Slot(val word: String, val label: String) {
        A("a", "Slot A"),
        B("b", "Slot B"),
    }

    enum class RebootTarget(val word: String, val label: String) {
        RECOVERY("recovery", "Recovery"),
        FASTBOOT("fastboot", "Fastbootd"),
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

    fun loaders(root: String, ix: LoaderIndex, pair: LoaderPair): List<String> {
        val dir = "$root/fdl"
        val soc = ix.socs[pair.soc] ?: throw EngineArgv.Refused("unknown soc ${pair.soc}")
        val stub = ix.stubs[pair.soc]
        val ea = if (soc.stub != null && stub != null) listOf("exec_addr", soc.stub, "$dir/$stub") else emptyList()
        return ea + listOf("fdl", "$dir/${pair.fdl1}", soc.fdl1, "fdl", "$dir/${pair.fdl2}", soc.fdl2)
    }

    fun meta(dumpDir: String) = "$dumpDir/meta"
    fun partsFile(dumpDir: String) = "${meta(dumpDir)}/partition_list.txt"

    /** BootROM hello: menu.sh `run_session ping` -> `--timeout 3000 ping` (E2 golden hello). */
    fun hello(): List<String> = listOf("--timeout", TIMEOUT_MS, "ping").also(EngineArgv::validate)

    fun parts(loaders: List<String>, dumpDir: String, ending: Ending): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), ending.word)).also(EngineArgv::validate)

    fun dump(loaders: List<String>, dumpDir: String, preset: Preset, ending: Ending): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--keep-going", "--part-xml", meta(dumpDir)) + loaders +
            listOf("ops", "dump", dumpDir) + preset.words.flatMap { listOf("--preset", it) } +
            ending.word).also(EngineArgv::validate)

    /** True when [name] has no `_a`/`_b` suffix and both twins exist in [table]. */
    fun isUnsuffixedAbPair(name: String, table: PartsTable?): Boolean {
        if (name.endsWith("_a") || name.endsWith("_b")) return false
        val names = table?.names ?: return false
        return "${name}_a" in names && "${name}_b" in names
    }

    // ---- P2 planned-write templates (planned offline via `spdhost plan`, then run with `--confirm-plan SHA`) ----

    fun writePart(
        loaders: List<String>,
        dumpDir: String,
        partitionName: String,
        stagedImagePath: String,
        ending: Ending,
        table: PartsTable? = null,
    ): List<String> {
        if (isUnsuffixedAbPair(partitionName, table)) {
            throw EngineArgv.Refused(
                "'$partitionName' is an A/B pair (${partitionName}_a and ${partitionName}_b); pick an explicit slot",
            )
        }
        return (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "write-part", partitionName, stagedImagePath, ending.word))
            .also(EngineArgv::validateWriteTemplate)
    }

    fun writeParts(
        loaders: List<String>,
        partXmlDumpDir: String,
        sourceDumpDir: String,
        mode: WriteSlotMode,
        ending: Ending,
    ): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(partXmlDumpDir)) + loaders +
            listOf("parts", partsFile(partXmlDumpDir), mode.cmd, sourceDumpDir, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun miscReboot(
        loaders: List<String>,
        dumpDir: String,
        target: RebootTarget,
    ): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "ops", "misc-reboot", target.word, dumpDir))
            .also(EngineArgv::validateWriteTemplate)

    fun setActive(
        loaders: List<String>,
        dumpDir: String,
        slot: Slot,
        ending: Ending? = Ending.RESET,
        bcb: RebootTarget? = null,
    ): List<String> {
        val tail = if (bcb != null) listOf("--bcb", bcb.word) else listOf("--ending", (ending ?: Ending.RESET).word)
        return (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "ops", "set-active", slot.word, dumpDir) + tail)
            .also(EngineArgv::validateWriteTemplate)
    }

    fun verity(
        loaders: List<String>,
        dumpDir: String,
        backupDir: String,
        enable: Boolean,
        ending: Ending,
    ): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "verity", if (enable) "1" else "0", backupDir, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun frpReset(
        loaders: List<String>,
        dumpDir: String,
        backupFile: String,
        ending: Ending,
    ): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
            listOf("parts", partsFile(dumpDir), "frp-reset", backupFile, ending.word))
            .also(EngineArgv::validateWriteTemplate)

    fun repartition(
        loaders: List<String>,
        dumpDir: String,
        stagedXmlPath: String,
        ending: Ending,
    ): List<String> =
        (listOf("--timeout", TIMEOUT_MS, "--part-xml", meta(dumpDir)) + loaders +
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
        return out.toList()
    }
}
