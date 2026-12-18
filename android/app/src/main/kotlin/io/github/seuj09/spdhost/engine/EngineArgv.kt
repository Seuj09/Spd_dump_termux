package io.github.seuj09.spdhost.engine

import java.io.File
import java.util.Locale

/**
 * The single validator & builder for core argv (read-only sessions, offline
 * `plan`, and `--confirm-plan` planned writes). Pure JVM so every rule is
 * unit-tested without Android.
 *
 * No blanket authorization flags are ever accepted.
 */
object EngineArgv {
    /** sizeof(sockaddr_un.sun_path) on Linux/Android. */
    const val SUN_PATH_MAX = 108

    /** Session verbs allowed in read-only mode. */
    val READ_ONLY_COMMANDS: Set<String> = setOf(
        "ping", "keep_charge", "exec_addr", "exec_addr2", "fdl", "parts",
        "partition-list", "part-size", "chip-uid", "read-part", "dump",
        "ops dump", "nand_id", "rawdata", "reset", "power-off",
    )

    /** Standalone `--preset` words for `ops dump` (userdata is never offered). */
    val PRESET_WORDS: Set<String> = setOf("all", "all_lite", "imei", "preset_modem", "preset_resign")

    /** Partitions blocked from direct `write-part` in the app. */
    val WRITE_BLOCKED_PARTS: Set<String> = setOf("misc", "splloader", "splloader_bak", "persist", "frp", "userdata")

    /** Max `--preset` entries accepted by C core `ops dump` (`SPD_OPS_MAX_PRESETS`). */
    const val MAX_DUMP_PRESETS = 16

    /** Safe non-critical partitions offered as quick chips for `erase-part`. */
    val SAFE_ERASE_PARTS: Set<String> = setOf("cache", "metadata")

    /** Partitions permanently refused for `erase-part` (matches menu.sh + part_ops.c). */
    val ERASE_BLOCKED_PARTS: Set<String> = setOf(
        "persist", "splloader", "splloader_bak", "userdata", "misc", "all", "erase_all",
    )

    /** U-Boot partition names accepted in Bootloader Unlock cboot/restore flows. */
    val UNLOCK_UBOOT_PARTS: Set<String> = setOf("uboot", "uboot_a", "uboot_b")

    /** Fixed filenames permitted for single-FDL Bootloader Unlock execution. */
    val UNLOCK_LOADER_FILES: Set<String> = setOf("spl-unlock.bin", "spl-unlock-legacy.bin")

    private val PART_NAME = Regex("[A-Za-z0-9_]{1,36}")
    private val HEX = Regex("0x[0-9a-fA-F]{1,16}")
    private val NAND_ID_HEX = Regex("0x[0-9a-fA-F]{1,2}")
    private val SHA64 = Regex("[0-9a-f]{64}")
    private val SENTINEL_SHA = "0".repeat(64)
    private val STAGE_ARGS: Set<String> = setOf("0", "1", "2", "brom", "fdl1", "fdl2")
    private val MISC_BACKUP_NAME = Regex("""^misc-before-[A-Za-z0-9_-]+\.img$""")

    class Refused(msg: String) : IllegalArgumentException(msg)

    fun session(core: String, sockPath: String, eventsPath: String, commands: List<String>): List<String> {
        checkSockPath(sockPath)
        require(eventsPath.startsWith("/")) { "events path must be absolute" }
        validate(commands)
        return listOf(core, "--usb-fd-sock", sockPath, "--events", eventsPath) + commands
    }

    /**
     * Builds validated Root Direct USB argv (`libspdhost.so --events FILE [--wait N] <commands>`).
     * Never passes an fd socket flag or blanket authorization flags.
     */
    fun rootSession(
        core: String,
        eventsPath: String,
        commands: List<String>,
        waitSec: Int? = null,
    ): List<String> {
        require(isCleanAbsPath(core)) { "core path must be a clean absolute path" }
        require(isCleanAbsPath(eventsPath)) { "events path must be a clean absolute path" }
        if (waitSec != null && waitSec !in 0..300) {
            throw Refused("bad --wait (need 0..300)")
        }
        validate(commands)
        val (opts, _) = splitLeadingOptions(commands)
        val prefix = buildList {
            add(core)
            add("--events")
            add(eventsPath)
            if (waitSec != null && "--wait" !in opts) {
                add("--wait")
                add(waitSec.toString())
            }
        }
        return prefix + commands
    }

    /** Builds offline `libspdhost.so [opts] plan <bodyCommands>` argv from an unconfirmed write template. */
    fun plan(core: String, templateCommands: List<String>): List<String> {
        require(core.startsWith("/")) { "core path must be absolute" }
        val (opts, body) = splitLeadingOptions(templateCommands)
        if (opts.contains("--confirm-plan")) throw Refused("plan template must not include --confirm-plan")
        validate(opts + listOf("--confirm-plan", SENTINEL_SHA) + body)
        return listOf(core) + opts + listOf("plan") + body
    }

    /** Inserts `--confirm-plan <planSha256>` into a validated write template. */
    fun withConfirmPlan(templateCommands: List<String>, planSha256: String): List<String> {
        if (!SHA64.matches(planSha256)) throw Refused("bad --confirm-plan sha256")
        val (opts, body) = splitLeadingOptions(templateCommands)
        if (opts.contains("--confirm-plan")) throw Refused("template already has --confirm-plan")
        return (opts + listOf("--confirm-plan", planSha256) + body).also(::validate)
    }

    /** Validates an unconfirmed write template (same checks as [withConfirmPlan]). */
    fun validateWriteTemplate(templateCommands: List<String>) {
        val (opts, body) = splitLeadingOptions(templateCommands)
        if (opts.contains("--confirm-plan")) throw Refused("template must not include --confirm-plan")
        validate(opts + listOf("--confirm-plan", SENTINEL_SHA) + body)
    }

    private fun splitLeadingOptions(c: List<String>): Pair<List<String>, List<String>> {
        var i = 0
        while (i < c.size && c[i].startsWith("--")) {
            i += when (c[i]) {
                "--timeout", "--step", "--part-xml", "--confirm-plan", "--wait", "--kickto" -> 2
                "--keep-going", "--no-line-state", "--kick" -> 1
                "--stage" -> if (c.getOrNull(i + 1) in STAGE_ARGS) 2 else 1
                else -> throw Refused("option '${c[i]}' is not allowed in this build")
            }
        }
        if (i > c.size) throw Refused("missing value for option '${c.last()}'")
        return c.subList(0, i) to c.subList(i, c.size)
    }

    fun validate(c: List<String>) {
        if (c.isEmpty()) throw Refused("no command")
        var i = 0
        fun at(k: Int, what: String): String = c.getOrNull(k) ?: throw Refused("missing $what after '${c[k - 1]}'")
        fun abs(k: Int, what: String) = at(k, what).also {
            if (!isCleanAbsPath(it)) throw Refused("$what must be an absolute path without . or .. segments: $it")
        }
        fun hex(k: Int, what: String) = at(k, what).also {
            if (!HEX.matches(it)) throw Refused("$what must be 0x hex: $it")
        }
        fun sha64(k: Int, what: String) = at(k, what).also {
            if (!SHA64.matches(it)) throw Refused("$what must be 64 lowercase hex digits: $it")
        }

        var confirmPlan: String? = null
        var sawKick = false
        while (i < c.size && c[i].startsWith("--")) {
            when (c[i]) {
                "--timeout" -> {
                    if (at(i + 1, "N").toIntOrNull()?.takeIf { it in 100..600_000 } == null) throw Refused("bad --timeout")
                    i += 2
                }
                "--step" -> {
                    val v = at(i + 1, "BYTES").toIntOrNull()
                    if (v == null || v <= 0 || !SessionOptions.isValidStep(v)) {
                        throw Refused("bad --step (must be a multiple of 2048 in 2048..63488)")
                    }
                    i += 2
                }
                "--wait" -> {
                    if (at(i + 1, "SEC").toIntOrNull()?.takeIf { it in 0..300 } == null) {
                        throw Refused("bad --wait (need 0..300)")
                    }
                    i += 2
                }
                "--kick" -> {
                    if (sawKick) throw Refused("duplicate or conflicting --kick / --kickto")
                    sawKick = true
                    i++
                }
                "--kickto" -> {
                    if (sawKick) throw Refused("duplicate or conflicting --kick / --kickto")
                    if (at(i + 1, "MODE").toIntOrNull()?.takeIf { it in 0..127 } == null) {
                        throw Refused("bad --kickto (need 0..127)")
                    }
                    sawKick = true
                    i += 2
                }
                "--stage" -> {
                    i += if (c.getOrNull(i + 1) in STAGE_ARGS) 2 else 1
                }
                "--no-line-state" -> i++
                "--keep-going" -> i++
                "--part-xml" -> { abs(i + 1, "--part-xml DIR"); i += 2 }
                "--confirm-plan" -> {
                    if (confirmPlan != null) throw Refused("duplicate --confirm-plan")
                    confirmPlan = sha64(i + 1, "--confirm-plan SHA")
                    i += 2
                }
                else -> throw Refused("option '${c[i]}' is not allowed in this build")
            }
        }
        if (i >= c.size) throw Refused("no command")

        if (confirmPlan == null) {
            validateReadOnly(c, i, ::at, ::abs, ::hex)
        } else {
            validatePlannedWrite(c, i, ::at, ::abs, ::hex, ::sha64)
        }
    }

    private fun validateReadOnly(
        c: List<String>,
        start: Int,
        at: (Int, String) -> String,
        abs: (Int, String) -> String,
        hex: (Int, String) -> String,
    ) {
        var i = start
        var fdl = 0
        var firstFdlPath: String? = null
        var stub = false
        var keepCharge = false
        var ended = false
        var haveParts = false
        var haveRawdata = false
        var haveNandId = false
        var work = false
        var unlockBackupSpl = false
        while (i < c.size) {
            val w = c[i]
            if (ended) throw Refused("'$w' after the ending")
            when (w) {
                "ping" -> {
                    if (fdl > 0 || stub || keepCharge) throw Refused("ping only as a BootROM hello")
                    i++
                }
                "keep_charge" -> {
                    if (keepCharge || fdl > 0) throw Refused("keep_charge must come once, before fdl")
                    val v = at(i + 1, "0|1")
                    if (v != "0" && v != "1") throw Refused("keep_charge wants 0 or 1")
                    keepCharge = true
                    i += 2
                }
                "exec_addr", "exec_addr2" -> {
                    if (stub || fdl > 0) throw Refused("$w must come once, before fdl")
                    hex(i + 1, "ADDR")
                    abs(i + 2, "STUB")
                    stub = true
                    i += 3
                }
                "fdl" -> {
                    if (++fdl > 2) throw Refused("more than two fdl")
                    val p = abs(i + 1, "FILE")
                    if (fdl == 1) firstFdlPath = p
                    hex(i + 2, "ADDR")
                    i += 3
                }
                "parts" -> {
                    if (fdl != 2 || haveParts || work) throw Refused("parts needs both fdl, once")
                    abs(i + 1, "FILE")
                    haveParts = true
                    i += 2
                }
                "partition-list" -> {
                    if (fdl != 2 || haveParts || work) throw Refused("partition-list needs both fdl, once")
                    abs(i + 1, "XML")
                    work = true
                    i += 2
                }
                "chip-uid" -> {
                    if (fdl != 2 || work) throw Refused("chip-uid needs both fdl, once")
                    work = true
                    i++
                }
                "nand_id" -> {
                    if (fdl != 2 || haveNandId) throw Refused("nand_id needs both fdl, once")
                    haveNandId = true
                    val next = c.getOrNull(i + 1)
                    i += when {
                        next != null && NAND_ID_HEX.matches(next) -> 2
                        next == null || next in setOf("reset", "power-off", "parts", "partition-list", "chip-uid", "ops", "rawdata") -> 1
                        else -> throw Refused("bad nand_id value '$next' (need 0x00..0xff)")
                    }
                }
                "rawdata" -> {
                    if (fdl != 2 || haveRawdata) throw Refused("rawdata needs both fdl, once")
                    val v = at(i + 1, "0|1|2")
                    if (v != "0" && v != "1" && v != "2") throw Refused("rawdata wants 0, 1, or 2")
                    haveRawdata = true
                    i += 2
                }
                "part-size" -> {
                    if (fdl != 2 || work) throw Refused("part-size needs both fdl, once")
                    val name = at(i + 1, "PARTITION")
                    if (!PART_NAME.matches(name) || name.all { it.isDigit() }) throw Refused("bad partition name: $name")
                    work = true
                    i += 2
                }
                "read-part" -> {
                    if (fdl != 2 || work) throw Refused("read-part needs both fdl, once")
                    val part = at(i + 1, "PARTITION")
                    val off = at(i + 2, "OFFSET")
                    val len = at(i + 3, "SIZE")
                    abs(i + 4, "OUT_FILE")
                    val isStatusRead = part == "miscdata" && off == "8192" && len == "64"
                    val isUnlockSplRead = haveParts && part == "splloader" && off == "0" && len == "262144"
                    if (!isStatusRead && !isUnlockSplRead) {
                        throw Refused("read-part is restricted to lock-status or unlock splloader backup")
                    }
                    if (isUnlockSplRead) unlockBackupSpl = true else work = true
                    i += 5
                }
                "dump" -> {
                    // Strictly allowed only immediately after `read-part splloader 0 262144` for Unlock Step 1.
                    if (!unlockBackupSpl || work) throw Refused("dump is only allowed as part of unlock backup")
                    val part = at(i + 1, "PARTITION")
                    if (part != "uboot") throw Refused("unlock backup dump only permits uboot")
                    abs(i + 2, "DIR")
                    work = true
                    i += 3
                }
                "ops" -> {
                    if (at(i + 1, "op") != "dump") throw Refused("ops ${c[i + 1]} requires --confirm-plan")
                    if (fdl != 2 || haveParts || work) throw Refused("ops dump needs both fdl, once")
                    abs(i + 2, "DIR")
                    i += 3
                    val presets = ArrayList<String>()
                    while (c.getOrNull(i) == "--preset") {
                        presets += at(i + 1, "P")
                        i += 2
                    }
                    checkPresets(presets)
                    work = true
                }
                "reset", "power-off" -> {
                    if (fdl == 0) throw Refused("$w needs FDL1")
                    if (unlockBackupSpl && !work) throw Refused("unlock backup must include uboot dump")
                    ended = true
                    i++
                }
                else -> throw Refused("command '$w' is not allowed without --confirm-plan")
            }
        }
        if (fdl == 1) {
            val fname = firstFdlPath?.let { File(it).name }
            val isUnlockSingleFdl = !haveParts && !work && !ended && fname in UNLOCK_LOADER_FILES
            if (!isUnlockSingleFdl) throw Refused("only one fdl")
        }
        if (unlockBackupSpl && !work) throw Refused("unlock backup must include uboot dump")
    }

    private fun validatePlannedWrite(
        c: List<String>,
        start: Int,
        at: (Int, String) -> String,
        abs: (Int, String) -> String,
        hex: (Int, String) -> String,
        sha64: (Int, String) -> String,
    ) {
        var i = start
        var fdl = 0
        var stub = false
        var keepCharge = false
        var haveParts = false
        var haveRawdata = false
        var haveWrite = false
        var ended = false
        while (i < c.size) {
            val w = c[i]
            if (ended) throw Refused("'$w' after the ending")
            when (w) {
                "keep_charge" -> {
                    if (keepCharge || fdl > 0) throw Refused("keep_charge must come once, before fdl")
                    val v = at(i + 1, "0|1")
                    if (v != "0" && v != "1") throw Refused("keep_charge wants 0 or 1")
                    keepCharge = true
                    i += 2
                }
                "exec_addr", "exec_addr2" -> {
                    if (stub || fdl > 0) throw Refused("$w must come once, before fdl")
                    hex(i + 1, "ADDR")
                    abs(i + 2, "STUB")
                    stub = true
                    i += 3
                }
                "fdl" -> {
                    if (haveParts || ++fdl > 2) throw Refused("fdl must appear twice before parts")
                    abs(i + 1, "FILE")
                    hex(i + 2, "ADDR")
                    i += 3
                }
                "parts" -> {
                    if (fdl != 2 || haveParts || haveWrite) throw Refused("parts must come once after both fdl and before write")
                    abs(i + 1, "FILE")
                    haveParts = true
                    i += 2
                }
                "rawdata" -> {
                    if (fdl != 2 || haveRawdata || haveWrite) throw Refused("rawdata must come once after both fdl and before write")
                    val v = at(i + 1, "0|1|2")
                    if (v != "0" && v != "1" && v != "2") throw Refused("rawdata wants 0, 1, or 2")
                    haveRawdata = true
                    i += 2
                }
                "write-part" -> {
                    if (!haveParts || haveWrite) throw Refused("write-part must come once after parts")
                    val part = at(i + 1, "PARTITION")
                    if (part == "splloader") {
                        // Unlock Step 6 mandatory restore pair ONLY: write-part splloader SPL write-part uboot* UBOOT
                        abs(i + 2, "SPL_IMAGE")
                        if (at(i + 3, "write-part") != "write-part") {
                            throw Refused("splloader write is only allowed paired with uboot restore")
                        }
                        val ubootPart = at(i + 4, "UBOOT_PARTITION")
                        if (ubootPart !in UNLOCK_UBOOT_PARTS) {
                            throw Refused("unlock restore second partition must be uboot/uboot_a/uboot_b")
                        }
                        abs(i + 5, "UBOOT_IMAGE")
                        haveWrite = true
                        i += 6
                    } else if (part == "misc") {
                        // Guarded misc backup restore ONLY: verified .../meta/misc-before-*.img inside --confirm-plan.
                        val backupPath = abs(i + 2, "MISC_BACKUP")
                        if (!isGuardedMiscBackupPath(backupPath)) {
                            throw Refused("partition 'misc' is blocked from direct write-part (only meta/misc-before-*.img backups are allowed)")
                        }
                        haveWrite = true
                        i += 3
                    } else {
                        if (!writePartNameOk(part)) throw Refused("partition '$part' is blocked from direct write-part")
                        abs(i + 2, "IMAGE")
                        haveWrite = true
                        i += 3
                    }
                }
                "write-part-plain" -> {
                    // Unlock Step 4 ONLY: flash model-specific fdl2-cboot.bin onto uboot / uboot_a / uboot_b.
                    if (!haveParts || haveWrite) throw Refused("write-part-plain must come once after parts")
                    val part = at(i + 1, "PARTITION")
                    if (part !in UNLOCK_UBOOT_PARTS) {
                        throw Refused("write-part-plain is restricted to uboot/uboot_a/uboot_b for bootloader unlock")
                    }
                    abs(i + 2, "CBOOT_IMAGE")
                    haveWrite = true
                    i += 3
                }
                "danger-erase" -> {
                    // Unlock Step 3 ONLY: exact pair `danger-erase splloader_bak danger-erase splloader`.
                    if (!haveParts || haveWrite) throw Refused("danger-erase must come once after parts")
                    val p1 = at(i + 1, "PARTITION")
                    if (p1 != "splloader_bak" ||
                        c.getOrNull(i + 2) != "danger-erase" ||
                        c.getOrNull(i + 3) != "splloader"
                    ) {
                        throw Refused("danger-erase is strictly restricted to the bootloader unlock splloader pair")
                    }
                    haveWrite = true
                    i += 4
                }
                "write-parts", "write-parts-a", "write-parts-b", "write-files" -> {
                    if (!haveParts || haveWrite) throw Refused("$w must come once after parts")
                    abs(i + 1, "DIR")
                    haveWrite = true
                    i += 2
                }
                "erase-part" -> {
                    if (!haveParts || haveWrite) throw Refused("erase-part must come once after parts")
                    val part = at(i + 1, "PARTITION")
                    if (!erasePartNameOk(part)) {
                        throw Refused("partition '$part' is protected and refused for erase-part")
                    }
                    haveWrite = true
                    i += 2
                }
                "ops" -> {
                    if (!haveParts || haveWrite) throw Refused("ops must come once after parts")
                    when (val sub = at(i + 1, "op")) {
                        "misc-reboot" -> {
                            val target = at(i + 2, "recovery|fastboot|wipe")
                            if (target != "recovery" && target != "fastboot" && target != "wipe") {
                                throw Refused("ops misc-reboot wants recovery, fastboot, or wipe")
                            }
                            abs(i + 3, "DIR")
                            i += 4
                            var sawExpect = false
                            while (i < c.size && c[i].startsWith("--")) {
                                when (c[i]) {
                                    "--expect" -> {
                                        if (sawExpect) throw Refused("duplicate --expect")
                                        sha64(i + 1, "--expect SHA")
                                        sawExpect = true
                                        i += 2
                                    }
                                    else -> throw Refused("unknown ops misc-reboot option '${c[i]}'")
                                }
                            }
                            haveWrite = true
                            ended = true
                        }
                        "set-active" -> {
                            val slot = at(i + 2, "a|b")
                            if (slot != "a" && slot != "b") throw Refused("ops set-active wants a or b")
                            abs(i + 3, "DIR")
                            i += 4
                            var sawExpect = false
                            var endingOpt: String? = null
                            var bcbOpt: String? = null
                            while (i < c.size && c[i].startsWith("--")) {
                                when (c[i]) {
                                    "--expect" -> {
                                        if (sawExpect) throw Refused("duplicate --expect")
                                        sha64(i + 1, "--expect SHA")
                                        sawExpect = true
                                        i += 2
                                    }
                                    "--ending" -> {
                                        if (endingOpt != null) throw Refused("duplicate --ending")
                                        val ev = at(i + 1, "reset|power-off")
                                        if (ev != "reset" && ev != "power-off") {
                                            throw Refused("ops set-active --ending wants reset or power-off")
                                        }
                                        endingOpt = ev
                                        i += 2
                                    }
                                    "--bcb" -> {
                                        if (bcbOpt != null) throw Refused("duplicate --bcb")
                                        val bv = at(i + 1, "recovery|fastboot")
                                        if (bv != "recovery" && bv != "fastboot") {
                                            throw Refused("ops set-active --bcb wants recovery or fastboot")
                                        }
                                        bcbOpt = bv
                                        i += 2
                                    }
                                    else -> throw Refused("unknown ops set-active option '${c[i]}'")
                                }
                            }
                            if (bcbOpt != null && endingOpt == "power-off") {
                                throw Refused("ops set-active cannot combine --bcb with --ending power-off")
                            }
                            haveWrite = true
                            if (endingOpt != null || bcbOpt != null) ended = true
                        }
                        else -> throw Refused("ops $sub is not allowed in a planned write")
                    }
                }
                "verity" -> {
                    if (!haveParts || haveWrite) throw Refused("verity must come once after parts")
                    val mode = at(i + 1, "0|1")
                    if (mode != "0" && mode != "1") throw Refused("verity wants 0 or 1")
                    abs(i + 2, "BACKUP_DIR")
                    haveWrite = true
                    i += 3
                }
                "frp-reset" -> {
                    if (!haveParts || haveWrite) throw Refused("frp-reset must come once after parts")
                    abs(i + 1, "BACKUP_FILE")
                    haveWrite = true
                    i += 2
                }
                "repartition" -> {
                    if (!haveParts || haveWrite) throw Refused("repartition must come once after parts")
                    abs(i + 1, "XML")
                    haveWrite = true
                    i += 2
                }
                "reset", "power-off", "reboot-recovery", "reboot-fastboot" -> {
                    if (!haveWrite) throw Refused("$w must come after the write command")
                    ended = true
                    i++
                }
                else -> throw Refused("command '$w' is not allowed in this build")
            }
        }
        if (fdl != 2) throw Refused("planned write needs both fdl")
        if (!haveParts) throw Refused("planned write needs parts before the write command")
        if (!haveWrite) throw Refused("planned write needs a write command")
    }

    fun checkPresets(p: List<String>) {
        if (p.isEmpty()) throw Refused("ops dump needs a --preset")
        if (p.size > MAX_DUMP_PRESETS) throw Refused("ops dump supports at most $MAX_DUMP_PRESETS --preset entries")
        if (p.any { it in PRESET_WORDS } && p.size != 1) throw Refused("preset word must be the only preset")
        for (x in p) {
            if (x in PRESET_WORDS) continue
            if (!PART_NAME.matches(x) || x.all { it.isDigit() }) throw Refused("bad partition name: $x")
            if (x.lowercase(Locale.US).startsWith("userdata")) throw Refused("userdata is not offered by the app")
        }
    }

    /** Absolute, and no "." or ".." segment anywhere. */
    fun isCleanAbsPath(p: String): Boolean =
        p.startsWith("/") && p.split('/').none { it == "." || it == ".." }

    /** Guarded path rule for `--confirm-plan` `misc` backup restore: `.../meta/misc-before-*.img`. */
    fun isGuardedMiscBackupPath(p: String): Boolean {
        if (!isCleanAbsPath(p)) return false
        val f = File(p)
        return f.parentFile?.name == "meta" && MISC_BACKUP_NAME.matches(f.name)
    }

    /** The app's partition-name rule (stricter than core name_ok; fails closed). */
    fun partNameOk(name: String): Boolean =
        PART_NAME.matches(name) && !name.all { it.isDigit() } && !name.lowercase(Locale.US).startsWith("userdata")

    /** Direct `write-part` target name rule: valid name and never a blocked critical partition. */
    fun writePartNameOk(name: String): Boolean {
        if (!partNameOk(name)) return false
        val low = name.lowercase(Locale.US)
        if (low in WRITE_BLOCKED_PARTS) return false
        val base = if (low.endsWith("_a") || low.endsWith("_b")) low.dropLast(2) else low
        return base !in WRITE_BLOCKED_PARTS
    }

    /** Guarded `erase-part` target name rule (matches menu.sh [10]->[13] + part_ops.c). */
    fun erasePartNameOk(name: String): Boolean {
        if (!partNameOk(name)) return false
        val low = name.lowercase(Locale.US)
        if (low in ERASE_BLOCKED_PARTS) return false
        val base = if (low.endsWith("_a") || low.endsWith("_b")) low.dropLast(2) else low
        return base !in ERASE_BLOCKED_PARTS
    }

    fun checkSockPath(path: String) {
        if (!path.startsWith("/")) throw Refused("socket path must be an absolute filesystem path")
        val n = path.toByteArray(Charsets.UTF_8).size
        if (n >= SUN_PATH_MAX) throw Refused("socket path is $n bytes; must be < $SUN_PATH_MAX")
    }
}
