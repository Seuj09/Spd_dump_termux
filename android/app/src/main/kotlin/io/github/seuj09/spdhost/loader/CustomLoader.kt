package io.github.seuj09.spdhost.loader

import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.HexMode
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Bring-your-own (BYO) custom loader set stored under `filesDir/loaders/custom/`.
 * Clearly badged as unverified in the UI (not checked against [LoaderPin]), while
 * still validated for path/hex safety and SHA-256 bound by `spdhost plan`.
 */
data class CustomLoaderConfig(
    val label: String,
    val fdl1Path: String,
    val fdl1Addr: String,
    val fdl2Path: String,
    val fdl2Addr: String,
    val stubPath: String? = null,
    val stubAddr: String? = null,
    val fdl1Name: String = "fdl1.bin",
    val fdl2Name: String = "fdl2.bin",
    val stubName: String? = null,
    val fdl1Sha256: String = "",
    val fdl2Sha256: String = "",
    val stubSha256: String? = null,
) {
    val hasStub: Boolean get() = !stubPath.isNullOrBlank() && !stubAddr.isNullOrBlank()
}

/** Pure JVM validation, staging, and argv construction for BYO custom loaders. */
object CustomLoader {
    private val HEX_ADDR = Regex("^0[xX][0-9a-fA-F]{1,16}$")

    fun normalizeHexAddr(raw: String): String? {
        val t = raw.trim()
        if (!HEX_ADDR.matches(t)) return null
        return "0x" + t.substring(2).lowercase(Locale.US)
    }

    fun isValidHexAddr(raw: String): Boolean = normalizeHexAddr(raw) != null

    /** Returns a list of human-readable errors; empty means valid. */
    fun validate(cfg: CustomLoaderConfig): List<String> {
        val errs = ArrayList<String>()
        if (cfg.label.isBlank()) errs += "Label cannot be empty"
        if (!EngineArgv.isCleanAbsPath(cfg.fdl1Path)) errs += "FDL1 path must be a clean absolute path"
        if (!isValidHexAddr(cfg.fdl1Addr)) errs += "FDL1 address must be 0x hex (e.g. 0x65000800 or 0x5500)"
        if (!EngineArgv.isCleanAbsPath(cfg.fdl2Path)) errs += "FDL2 path must be a clean absolute path"
        if (!isValidHexAddr(cfg.fdl2Addr)) errs += "FDL2 address must be 0x hex (e.g. 0x9efffe00)"
        val hasPath = !cfg.stubPath.isNullOrBlank()
        val hasAddr = !cfg.stubAddr.isNullOrBlank()
        if (hasPath != hasAddr) {
            errs += "Custom stub requires both a stub file and a 0x hex address (or leave both empty)"
        } else if (hasPath && hasAddr) {
            if (!EngineArgv.isCleanAbsPath(cfg.stubPath!!)) errs += "Stub path must be a clean absolute path"
            if (!isValidHexAddr(cfg.stubAddr!!)) errs += "Stub address must be 0x hex (e.g. 0x65015f08)"
        }
        return errs
    }

    /**
     * Copies an input stream to [dest] via an atomic `.tmp` swap, enforcing
     * [LoaderPack.MAX_FILE_BYTES] and returning `(sizeBytes, sha256Hex)`.
     */
    fun stageStream(input: InputStream, dest: File): Pair<Long, String> {
        val parent = dest.parentFile ?: throw LoaderPack.Refused("invalid destination: ${dest.path}")
        if (!parent.isDirectory && !parent.mkdirs()) {
            throw LoaderPack.Refused("cannot create ${parent.path}")
        }
        val tmp = File(parent, ".${dest.name}.tmp")
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > LoaderPack.MAX_FILE_BYTES) {
                        throw LoaderPack.Refused("loader file exceeds ${LoaderPack.MAX_FILE_BYTES shr 20} MiB limit")
                    }
                    md.update(buf, 0, r)
                    out.write(buf, 0, r)
                }
            }
            if (total == 0L) throw LoaderPack.Refused("loader file is empty")
            if (dest.exists() && !dest.delete()) throw LoaderPack.Refused("cannot replace ${dest.name}")
            if (!tmp.renameTo(dest)) throw LoaderPack.Refused("cannot install ${dest.name}")
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        return total to LoaderPack.sha256Hex(md.digest())
    }

    /**
     * Builds `[exec_addr|exec_addr2 ADDR STUB] fdl FDL1 A1 fdl FDL2 A2` from a
     * validated [CustomLoaderConfig].
     */
    fun toLoaderArgs(
        cfg: CustomLoaderConfig,
        hexMode: HexMode = HexMode.PRIMARY,
        execAddr2: Boolean = false,
    ): List<String> {
        val errs = validate(cfg)
        if (errs.isNotEmpty()) throw EngineArgv.Refused(errs.joinToString("; "))
        val a1 = normalizeHexAddr(cfg.fdl1Addr)!!
        val a2 = normalizeHexAddr(cfg.fdl2Addr)!!
        val ea = if (hexMode != HexMode.NONE && cfg.hasStub) {
            val verb = if (execAddr2) "exec_addr2" else "exec_addr"
            listOf(verb, normalizeHexAddr(cfg.stubAddr!!)!!, cfg.stubPath!!)
        } else {
            emptyList()
        }
        return ea + listOf("fdl", cfg.fdl1Path, a1, "fdl", cfg.fdl2Path, a2)
    }
}
