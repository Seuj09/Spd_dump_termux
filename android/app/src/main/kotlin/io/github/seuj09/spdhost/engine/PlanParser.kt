package io.github.seuj09.spdhost.engine

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale

/** One bound image or directory entry printed by `spdhost plan`. */
data class PlanImage(
    val arg: Int,
    val label: String,
    val isDirEntry: Boolean,
    val sizeBytes: Long,
    val sha256: String,
)

/** One gated step printed by `spdhost plan`. */
data class PlanStep(
    val index: Int,
    val argi: Int,
    val gateClass: String,
    val op: String,
    val part: String,
    val slot: String,
    val offset: String,
    val size: String,
    val dataSha256: String?,
    val verb: String,
)

/** Parsed canonical `spdhost-plan 1` record (no-root/src/plan_cli.c). */
data class ConfirmPlan(
    val planSha256: String,
    val nonce: String,
    val issuedAt: Long,
    val expiresAt: Long,
    val target: String,
    val chip: String,
    val tableSha256: String,
    val images: List<PlanImage>,
    val steps: List<PlanStep>,
    val gate: String,
    val rawText: String,
) {
    val isDangerous: Boolean get() = gate == "dangerous"

    fun remainingSeconds(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Long =
        expiresAt - nowEpochSec

    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAt
}

/**
 * Pure JVM parser for `spdhost-plan 1` stdout produced by `libspdhost.so plan`.
 * Matches `plan_build()` (no-root/src/plan_cli.c) and `spd_plan_q()` (no-root/src/plan.c),
 * including verifying that SHA-256 of the canonical body equals `plan-sha256=`.
 */
object PlanParser {
    class BadPlan(msg: String) : IllegalArgumentException(msg)

    private val SHA64 = Regex("[0-9a-f]{64}")
    private val NONCE32 = Regex("[0-9a-f]{32}")
    private val GATES = setOf("yes", "dangerous")

    /** Reverses `spd_plan_q()` (`%00` -> null, `''` -> "", `%XX` -> raw UTF-8 byte). */
    fun unquote(token: String): String? {
        if (token == "%00") return null
        if (token == "''") return ""
        val bos = ByteArrayOutputStream(token.length)
        var i = 0
        while (i < token.length) {
            val ch = token[i]
            if (ch == '%') {
                if (i + 2 >= token.length) throw BadPlan("truncated percent escape in '$token'")
                val v = token.substring(i + 1, i + 3).toIntOrNull(16)
                    ?: throw BadPlan("bad percent escape in '$token'")
                bos.write(v)
                i += 3
            } else {
                bos.write(ch.code and 0xff)
                i++
            }
        }
        return String(bos.toByteArray(), Charsets.UTF_8)
    }

    fun parse(output: String): ConfirmPlan {
        val norm = output.replace("\r\n", "\n")
        val lines = norm.trimEnd('\n').split('\n')
        if (lines.size < 4 || lines.first() != "spdhost-plan 1") {
            throw BadPlan("missing 'spdhost-plan 1' header")
        }
        val shaLine = lines.last()
        if (!shaLine.startsWith("plan-sha256=")) throw BadPlan("missing trailing plan-sha256=")
        val planSha = shaLine.removePrefix("plan-sha256=")
        if (!SHA64.matches(planSha)) throw BadPlan("malformed plan-sha256")

        val endIdx = lines.size - 2
        if (lines[endIdx] != "end") throw BadPlan("missing 'end' line before plan-sha256")

        // Verify plan-sha256 against the exact canonical body up to and including "end\n".
        val bodyText = lines.subList(0, endIdx + 1).joinToString("\n") + "\n"
        val computed = sha256Hex(bodyText.toByteArray(Charsets.UTF_8))
        if (computed != planSha) {
            throw BadPlan("plan-sha256 mismatch: computed $computed != $planSha")
        }

        var nonce: String? = null
        var issuedAt: Long? = null
        var expiresAt: Long? = null
        var target: String? = null
        var chip = "unknown"
        var tableSha: String? = null
        var gate: String? = null
        val images = ArrayList<PlanImage>()
        val steps = ArrayList<PlanStep>()

        for (line in lines.subList(1, endIdx)) {
            if (line == "end") throw BadPlan("unexpected 'end' inside plan body")
            when {
                line.startsWith("nonce=") -> nonce = line.removePrefix("nonce=")
                line.startsWith("issued-at=") -> issuedAt = line.removePrefix("issued-at=").toLongOrNull()
                line.startsWith("expires-at=") -> expiresAt = line.removePrefix("expires-at=").toLongOrNull()
                line.startsWith("target ") -> {
                    target = line.removePrefix("target ")
                    val kv = parseKv(target.split(' '))
                    chip = kv["chip"] ?: "unknown"
                }
                line.startsWith("table-sha256=") -> tableSha = line.removePrefix("table-sha256=")
                line.startsWith("gate=") -> gate = line.removePrefix("gate=")
                line.startsWith("image ") -> images += parseImage(line)
                line.startsWith("step ") -> steps += parseStep(line)
            }
        }

        val finalNonce = nonce?.takeIf { NONCE32.matches(it) } ?: throw BadPlan("missing or bad nonce")
        val finalIssued = issuedAt?.takeIf { it >= 0L } ?: throw BadPlan("missing or bad issued-at")
        val finalExpires = expiresAt?.takeIf { it >= finalIssued } ?: throw BadPlan("missing or bad expires-at")
        val finalTarget = target ?: throw BadPlan("missing target")
        val finalTable = tableSha?.takeIf { SHA64.matches(it) } ?: throw BadPlan("missing or bad table-sha256")
        val finalGate = gate?.takeIf { it in GATES } ?: throw BadPlan("missing or bad gate")
        if (steps.isEmpty()) throw BadPlan("plan has no gated steps")

        return ConfirmPlan(
            planSha256 = planSha,
            nonce = finalNonce,
            issuedAt = finalIssued,
            expiresAt = finalExpires,
            target = finalTarget,
            chip = chip,
            tableSha256 = finalTable,
            images = images,
            steps = steps,
            gate = finalGate,
            rawText = norm,
        )
    }

    private fun parseImage(line: String): PlanImage {
        val kv = parseKv(line.removePrefix("image ").split(' '))
        val arg = kv["arg"]?.toIntOrNull() ?: throw BadPlan("image missing arg: $line")
        val isDirEntry = "file" in kv
        val rawLabel = kv["file"] ?: kv["path"] ?: throw BadPlan("image missing path/file: $line")
        val label = unquote(rawLabel) ?: ""
        val size = kv["size"]?.toLongOrNull()?.takeIf { it >= 0L } ?: throw BadPlan("image bad size: $line")
        val sha = kv["sha256"]?.takeIf { SHA64.matches(it) } ?: throw BadPlan("image bad sha256: $line")
        return PlanImage(arg, label, isDirEntry, size, sha)
    }

    private fun parseStep(line: String): PlanStep {
        val parts = line.split(' ')
        if (parts.size < 10) throw BadPlan("malformed step line: $line")
        val idx = parts[1].toIntOrNull() ?: throw BadPlan("step bad index: $line")
        val kv = parseKv(parts.drop(2))
        val argi = kv["argi"]?.toIntOrNull() ?: throw BadPlan("step missing argi: $line")
        val cls = kv["class"]?.takeIf { it in GATES } ?: throw BadPlan("step bad class: $line")
        val op = unquote(kv["op"] ?: throw BadPlan("step missing op")) ?: ""
        val part = unquote(kv["part"] ?: throw BadPlan("step missing part")) ?: ""
        val slot = kv["slot"] ?: throw BadPlan("step missing slot")
        val offset = unquote(kv["offset"] ?: throw BadPlan("step missing offset")) ?: ""
        val size = unquote(kv["size"] ?: throw BadPlan("step missing size")) ?: ""
        val dataRaw = kv["data-sha256"] ?: throw BadPlan("step missing data-sha256")
        val dataSha = when {
            dataRaw == "-" -> null
            SHA64.matches(dataRaw) -> dataRaw
            else -> throw BadPlan("step bad data-sha256: $dataRaw")
        }
        val verb = unquote(kv["verb"] ?: throw BadPlan("step missing verb")) ?: ""
        return PlanStep(idx, argi, cls, op, part, slot, offset, size, dataSha, verb)
    }

    private fun parseKv(tokens: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (t in tokens) {
            val eq = t.indexOf('=')
            if (eq > 0) out[t.substring(0, eq)] = t.substring(eq + 1)
        }
        return out
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.US, it) }
}
