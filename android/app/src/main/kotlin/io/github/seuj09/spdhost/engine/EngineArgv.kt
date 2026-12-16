package io.github.seuj09.spdhost.engine

import java.util.Locale

/**
 * The one place the app builds a core argv for a device session (plan P1-3,
 * E2: the argv must equal what menu.sh would run) and for offline `plan`
 * generation (P2). Pure JVM, so it is unit-tested.
 *
 *     libspdhost.so --usb-fd-sock <app-private path> --events <path> <commands…>
 *
 * Rules enforced here, not by convention:
 *  - the socket path is a FILESYSTEM path (absolute) shorter than sun_path
 *    (108 bytes, NUL included, so at most 107);
 *  - two strict grammars in [validate]:
 *      1) Read-only mode (no `--confirm-plan`):
 *         [--timeout N] [--keep-going] [--part-xml ABS]
 *         ping
 *       | [exec_addr HEX ABS] fdl ABS HEX fdl ABS HEX
 *           ( parts ABS | ops dump ABS --preset P [--preset P…] ) [reset|power-off]
 *      2) Planned-write mode (`--confirm-plan <64 lowercase hex>`):
 *         [--timeout N] [--keep-going] [--part-xml ABS] --confirm-plan SHA64
 *         [exec_addr HEX ABS] fdl ABS HEX fdl ABS HEX parts ABS
 *         ( write-part NAME ABS
 *         | write-parts|write-parts-a|write-parts-b ABS
 *         | ops misc-reboot recovery|fastboot ABS [--expect SHA64]
 *         | ops set-active a|b ABS [--expect SHA64] [--ending reset|power-off] [--bcb recovery|fastboot]
 *         | verity 0|1 ABS
 *         | frp-reset ABS
 *         | repartition ABS ) [reset|power-off]
 *    No blanket authorization flags or raw destructive verbs are ever accepted.
 */
object EngineArgv {
    /** sizeof(sockaddr_un.sun_path) on Linux/Android. */
    const val SUN_PATH_MAX = 108

    /** Session verbs allowed in read-only mode. */
    val READ_ONLY_COMMANDS: Set<String> = setOf(
        "ping", "keep_charge", "exec_addr", "exec_addr2", "fdl", "parts", "chip-uid", "ops dump", "reset", "power-off",
    )

    /** Standalone `--preset` words for `ops dump` (userdata is never offered). */
    val PRESET_WORDS: Set<String> = setOf("all", "all_lite", "imei", "preset_modem", "preset_resign")

    /** Partitions blocked from direct `write-part` in the app. */
    val WRITE_BLOCKED_PARTS: Set<String> = setOf("misc", "splloader", "persist", "frp", "userdata")

    /** Safe non-critical partitions permitted for planned `erase-part` (`--confirm-plan` required). */
    val SAFE_ERASE_PARTS: Set<String> = setOf("cache", "metadata")

    private val PART_NAME = Regex("[A-Za-z0-9_]{1,36}")
    private val HEX = Regex("0x[0-9a-fA-F]{1,16}")
    private val SHA64 = Regex("[0-9a-f]{64}")
    private val SENTINEL_SHA = "0".repeat(64)

    class Refused(msg: String) : IllegalArgumentException(msg)

    fun session(core: String, sockPath: String, eventsPath: String, commands: List<String>): List<String> {
        checkSockPath(sockPath)
        require(eventsPath.startsWith("/")) { "events path must be absolute" }
        validate(commands)
        return listOf(core, "--usb-fd-sock", sockPath, "--events", eventsPath) + commands
    }

    /**
     * Builds the offline `libspdhost.so [opts] plan <bodyCommands>` argv from
     * an unconfirmed write command template (without `--confirm-plan`).
     */
    fun plan(core: String, templateCommands: List<String>): List<String> {
        require(core.startsWith("/")) { "core path must be absolute" }
        val (opts, body) = splitLeadingOptions(templateCommands)
        if (opts.contains("--confirm-plan")) throw Refused("plan template must not include --confirm-plan")
        validate(opts + listOf("--confirm-plan", SENTINEL_SHA) + body)
        return listOf(core) + opts + listOf("plan") + body
    }

    /**
     * Inserts `--confirm-plan <planSha256>` into a validated write template so
     * the resulting command list matches the exact options and body that were planned.
     */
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
                "--timeout", "--step", "--part-xml", "--confirm-plan" -> 2
                "--keep-going", "--no-line-state" -> 1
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
        var fdl = 0; var stub = false; var keepCharge = false; var ended = false; var work = false
        while (i < c.size) {
            val w = c[i]
            if (ended) throw Refused("'$w' after the ending")
            when (w) {
                "ping" -> { if (fdl > 0 || stub || keepCharge) throw Refused("ping only as a BootROM hello"); i++ }
                "keep_charge" -> {
                    if (keepCharge || fdl > 0) throw Refused("keep_charge must come once, before fdl")
                    val v = at(i + 1, "0|1")
                    if (v != "0" && v != "1") throw Refused("keep_charge wants 0 or 1")
                    keepCharge = true; i += 2
                }
                "exec_addr", "exec_addr2" -> {
                    if (stub || fdl > 0) throw Refused("$w must come once, before fdl")
                    hex(i + 1, "ADDR"); abs(i + 2, "STUB"); stub = true; i += 3
                }
                "fdl" -> { if (++fdl > 2) throw Refused("more than two fdl"); abs(i + 1, "FILE"); hex(i + 2, "ADDR"); i += 3 }
                "parts" -> { if (fdl != 2 || work) throw Refused("parts needs both fdl, once"); abs(i + 1, "FILE"); work = true; i += 2 }
                "chip-uid" -> { if (fdl != 2 || work) throw Refused("chip-uid needs both fdl, once"); work = true; i++ }
                "ops" -> {
                    if (at(i + 1, "op") != "dump") throw Refused("ops ${c[i + 1]} requires --confirm-plan")
                    if (fdl != 2 || work) throw Refused("ops dump needs both fdl, once")
                    abs(i + 2, "DIR"); i += 3
                    val presets = ArrayList<String>()
                    while (c.getOrNull(i) == "--preset") { presets += at(i + 1, "P"); i += 2 }
                    checkPresets(presets)
                    work = true
                }
                "reset", "power-off" -> { if (fdl == 0) throw Refused("$w needs FDL1"); ended = true; i++ }
                else -> throw Refused("command '$w' is not allowed without --confirm-plan")
            }
        }
        if (fdl == 1) throw Refused("only one fdl")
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
        var fdl = 0; var stub = false; var keepCharge = false; var haveParts = false; var haveWrite = false; var ended = false
        while (i < c.size) {
            val w = c[i]
            if (ended) throw Refused("'$w' after the ending")
            when (w) {
                "keep_charge" -> {
                    if (keepCharge || fdl > 0) throw Refused("keep_charge must come once, before fdl")
                    val v = at(i + 1, "0|1")
                    if (v != "0" && v != "1") throw Refused("keep_charge wants 0 or 1")
                    keepCharge = true; i += 2
                }
                "exec_addr", "exec_addr2" -> {
                    if (stub || fdl > 0) throw Refused("$w must come once, before fdl")
                    hex(i + 1, "ADDR"); abs(i + 2, "STUB"); stub = true; i += 3
                }
                "fdl" -> {
                    if (haveParts || ++fdl > 2) throw Refused("fdl must appear twice before parts")
                    abs(i + 1, "FILE"); hex(i + 2, "ADDR"); i += 3
                }
                "parts" -> {
                    if (fdl != 2 || haveParts || haveWrite) throw Refused("parts must come once after both fdl and before write")
                    abs(i + 1, "FILE"); haveParts = true; i += 2
                }
                "write-part" -> {
                    if (!haveParts || haveWrite) throw Refused("write-part must come once after parts")
                    val part = at(i + 1, "PARTITION")
                    if (!writePartNameOk(part)) throw Refused("partition '$part' is blocked from direct write-part")
                    abs(i + 2, "IMAGE")
                    haveWrite = true; i += 3
                }
                "write-parts", "write-parts-a", "write-parts-b", "write-files" -> {
                    if (!haveParts || haveWrite) throw Refused("$w must come once after parts")
                    abs(i + 1, "DIR")
                    haveWrite = true; i += 2
                }
                "erase-part" -> {
                    if (!haveParts || haveWrite) throw Refused("erase-part must come once after parts")
                    val part = at(i + 1, "PARTITION")
                    if (part !in SAFE_ERASE_PARTS) {
                        throw Refused("erase-part is restricted to ${SAFE_ERASE_PARTS.sorted().joinToString("/")} (refused '$part')")
                    }
                    haveWrite = true; i += 2
                }
                "ops" -> {
                    if (!haveParts || haveWrite) throw Refused("ops must come once after parts")
                    when (val sub = at(i + 1, "op")) {
                        "misc-reboot" -> {
                            val target = at(i + 2, "recovery|fastboot")
                            if (target != "recovery" && target != "fastboot") throw Refused("ops misc-reboot wants recovery or fastboot")
                            abs(i + 3, "DIR")
                            i += 4
                            var sawExpect = false
                            while (i < c.size && c[i].startsWith("--")) {
                                when (c[i]) {
                                    "--expect" -> {
                                        if (sawExpect) throw Refused("duplicate --expect")
                                        sha64(i + 1, "--expect SHA")
                                        sawExpect = true; i += 2
                                    }
                                    else -> throw Refused("unknown ops misc-reboot option '${c[i]}'")
                                }
                            }
                            haveWrite = true
                            ended = true // ops misc-reboot always finishes with reset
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
                                        sawExpect = true; i += 2
                                    }
                                    "--ending" -> {
                                        if (endingOpt != null) throw Refused("duplicate --ending")
                                        val ev = at(i + 1, "reset|power-off")
                                        if (ev != "reset" && ev != "power-off") throw Refused("ops set-active --ending wants reset or power-off")
                                        endingOpt = ev; i += 2
                                    }
                                    "--bcb" -> {
                                        if (bcbOpt != null) throw Refused("duplicate --bcb")
                                        val bv = at(i + 1, "recovery|fastboot")
                                        if (bv != "recovery" && bv != "fastboot") throw Refused("ops set-active --bcb wants recovery or fastboot")
                                        bcbOpt = bv; i += 2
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
                    haveWrite = true; i += 3
                }
                "frp-reset" -> {
                    if (!haveParts || haveWrite) throw Refused("frp-reset must come once after parts")
                    abs(i + 1, "BACKUP_FILE")
                    haveWrite = true; i += 2
                }
                "repartition" -> {
                    if (!haveParts || haveWrite) throw Refused("repartition must come once after parts")
                    abs(i + 1, "XML")
                    haveWrite = true; i += 2
                }
                "reset", "power-off" -> {
                    if (!haveWrite) throw Refused("$w must come after the write command")
                    ended = true; i++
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
        if (p.any { it in PRESET_WORDS } && p.size != 1) throw Refused("preset word must be the only preset")
        for (x in p) {
            if (x in PRESET_WORDS) continue
            if (!PART_NAME.matches(x)) throw Refused("bad partition name: $x")
            if (x.startsWith("userdata")) throw Refused("userdata is not offered by the app")
        }
    }

    /** Absolute, and no "." or ".." segment anywhere (P1-5 review note 1). */
    fun isCleanAbsPath(p: String): Boolean =
        p.startsWith("/") && p.split('/').none { it == "." || it == ".." }

    /** The app's partition-name rule (stricter than the core's name_ok; fails closed). */
    fun partNameOk(name: String): Boolean = PART_NAME.matches(name) && !name.lowercase(Locale.US).startsWith("userdata")

    /** Direct `write-part` target name rule: valid name and never a blocked critical partition. */
    fun writePartNameOk(name: String): Boolean {
        if (!partNameOk(name)) return false
        val low = name.lowercase(Locale.US)
        if (low in WRITE_BLOCKED_PARTS) return false
        val base = when {
            low.endsWith("_a") || low.endsWith("_b") -> low.dropLast(2)
            else -> low
        }
        return base !in WRITE_BLOCKED_PARTS
    }

    fun checkSockPath(path: String) {
        if (!path.startsWith("/")) throw Refused("socket path must be an absolute filesystem path")
        val n = path.toByteArray(Charsets.UTF_8).size
        if (n >= SUN_PATH_MAX) throw Refused("socket path is $n bytes; must be < $SUN_PATH_MAX")
    }
}
