package io.github.seuj09.spdhost.dump

import java.util.Locale

/**
 * Parses `spdhost` partition table files:
 *  1) `meta/partition_list.txt` written by `parts FILE`:
 *     `# spdhost-parts shift S verified V [corrected 1]` followed by 2-column `name units` rows.
 *  2) `spdhost-state/table-last` written by `spd_state_save_table()`:
 *     `# spdhost-table 1 rows N` followed by 2-column `name bytes` rows.
 *  3) 3-column stdout format: `index name units` (unit test & CLI stdout compatibility).
 */
data class PartRow(val index: Int, val name: String, val units: Long, val bytes: Long?)

data class PartsTable(val shift: Int?, val verified: Boolean, val rows: List<PartRow>) {
    val names: Set<String> get() = rows.mapTo(LinkedHashSet()) { it.name }

    val isAb: Boolean get() = "uboot_a" in names && "uboot_b" in names

    /** Available uboot partition rows (preferring explicit _a/_b on A/B tables). */
    fun ubootRows(): List<String> = when {
        isAb -> listOf("uboot_a", "uboot_b").filter { it in names }
        "uboot" in names -> listOf("uboot")
        else -> rows.map { it.name }.filter { it.lowercase(Locale.US).startsWith("uboot") }
    }

    fun toJson(): String = buildString {
        append("{\"shift\":").append(shift?.toString() ?: "null")
        append(",\"verified\":").append(verified)
        append(",\"rows\":[")
        rows.forEachIndexed { k, r ->
            if (k > 0) append(',')
            append("{\"index\":").append(r.index).append(",\"name\":\"").append(esc(r.name))
            append("\",\"units\":").append(r.units).append(",\"bytes\":").append(r.bytes?.toString() ?: "null").append('}')
        }
        append("]}")
    }

    companion object {
        private val PARTS_HEADER = Regex("""#\s*spdhost-parts shift (\d+) verified ([01]).*""")
        private val STATE_TABLE_HEADER = Regex("""#\s*spdhost-table\s+\d+\s+rows\s+\d+.*""")
        private val VERIFIED_TOKEN = Regex("""\bverified\s+([01])\b""")
        private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

        fun parse(text: String): PartsTable {
            var shift: Int? = null
            var verified = false
            var stateBytesMode = false
            val rows = ArrayList<PartRow>()
            var autoIdx = 1
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val ph = PARTS_HEADER.matchEntire(line)
                if (ph != null) {
                    shift = ph.groupValues[1].toInt()
                    verified = ph.groupValues[2] == "1"
                    continue
                }
                if (STATE_TABLE_HEADER.matches(line)) {
                    shift = 0
                    verified = VERIFIED_TOKEN.find(line)?.groupValues?.get(1) == "1"
                    stateBytesMode = true
                    continue
                }
                if (line.startsWith("#")) continue
                val t = line.split(Regex("""\s+"""))
                when (t.size) {
                    2 -> {
                        val name = t[0]
                        val rawVal = t[1].toLongOrNull() ?: continue
                        val s = shift
                        val bytes = when {
                            stateBytesMode -> rawVal
                            s != null && s in 0..40 -> rawVal shl s
                            else -> null
                        }
                        rows += PartRow(autoIdx++, name, rawVal, bytes)
                    }
                    3 -> {
                        val idx = t[0].toIntOrNull() ?: continue
                        val units = t[2].toLongOrNull() ?: continue
                        val s = shift
                        val bytes = when {
                            stateBytesMode -> units
                            s != null && s in 0..40 -> units shl s
                            else -> null
                        }
                        rows += PartRow(idx, t[1], units, bytes)
                        autoIdx = maxOf(autoIdx, idx + 1)
                    }
                }
            }
            return PartsTable(shift, verified, rows)
        }
    }
}
