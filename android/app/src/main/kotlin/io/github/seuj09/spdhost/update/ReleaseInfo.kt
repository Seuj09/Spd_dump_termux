package io.github.seuj09.spdhost.update

import java.net.URI
import java.util.Locale

/**
 * Pure-JVM semantic version (`major.minor.patch`), stripping optional leading `v`
 * and prerelease/build suffixes (`-debug`, `-rc1`, `+meta`).
 */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val RE = Regex("""^v?(\d+)\.(\d+)(?:\.(\d+))?(?:[-+].*)?$""")

        fun parse(raw: String?): SemVer? {
            val s = raw?.trim() ?: return null
            val m = RE.matchEntire(s) ?: return null
            val maj = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: return null
            val pat = m.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            return SemVer(maj, min, pat)
        }
    }
}

/** Strict HTTPS + GitHub host allowlist for update checks and online FDL downloads. */
object GitHubHosts {
    const val REPO_SLUG = "Seuj09/Spd_dump_termux"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_SLUG/releases/latest"
    const val RELEASES_WEB_URL = "https://github.com/$REPO_SLUG/releases"

    private val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    fun isAllowedHttpsUrl(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host in ALLOWED_HOSTS
    }
}

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val htmlUrl: String,
    val publishedAt: String?,
    val notesSummary: String?,
    val latestAppVersion: String?,
    val apkAssetName: String?,
    val apkDownloadUrl: String?,
    val fdlPackName: String?,
    val fdlPackUrl: String?,
    val fdlPackSha256Url: String?,
    val sha256SumsUrl: String?,
) {
    fun isNewerAppThan(currentVersionName: String): Boolean {
        val remote = SemVer.parse(latestAppVersion) ?: return false
        val local = SemVer.parse(currentVersionName) ?: return false
        return remote > local
    }
}

/**
 * Pure-JVM GitHub Releases JSON + SHA256SUMS parser (no Android `org.json`
 * dependency so JVM unit tests run identically without Robolectric).
 */
object ReleaseParser {
    private val APK_NAME_RE = Regex("""^spdhost-app-(\d+\.\d+\.\d+)-(release|debug)\.apk$""")
    private val TITLE_APP_RE = Regex("""Android App v(\d+\.\d+\.\d+)""", RegexOption.IGNORE_CASE)
    private val FDL_ZIP_RE = Regex("""^fdl-pack-[A-Za-z0-9._-]+\.zip$""")
    private val SHA_LINE_RE = Regex("""^([0-9a-fA-F]{64})\s+\*?(\S+)$""")

    fun parseLatestReleaseJson(json: String): ReleaseInfo? {
        val root = runCatching { MiniJson.parse(json) as? Map<*, *> }.getOrNull() ?: return null
        val tag = root.str("tag_name")?.takeIf { it.isNotBlank() } ?: return null
        val title = root.str("name")?.takeIf { it.isNotBlank() } ?: tag
        val htmlUrl = root.str("html_url")?.takeIf { GitHubHosts.isAllowedHttpsUrl(it) }
            ?: GitHubHosts.RELEASES_WEB_URL
        val publishedAt = root.str("published_at")?.takeIf { it.isNotBlank() }
        val body = root.str("body")

        val assets = (root["assets"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()

        var bestApkVer: String? = null
        var bestApkName: String? = null
        var bestApkUrl: String? = null
        var bestIsRelease = false

        var fdlZipName: String? = null
        var fdlZipUrl: String? = null
        var fdlShaUrl: String? = null
        var shaSumsUrl: String? = null

        for (a in assets) {
            val name = a.str("name") ?: continue
            val url = a.str("browser_download_url") ?: continue
            if (!GitHubHosts.isAllowedHttpsUrl(url)) continue

            val apkMatch = APK_NAME_RE.matchEntire(name)
            if (apkMatch != null) {
                val ver = apkMatch.groupValues[1]
                val isRel = apkMatch.groupValues[2] == "release"
                if (bestApkName == null || (isRel && !bestIsRelease)) {
                    bestApkVer = ver
                    bestApkName = name
                    bestApkUrl = url
                    bestIsRelease = isRel
                }
                continue
            }

            if (FDL_ZIP_RE.matches(name)) {
                fdlZipName = name
                fdlZipUrl = url
            } else if (name.startsWith("fdl-pack-") && name.endsWith(".zip.sha256")) {
                fdlShaUrl = url
            } else if (name == "SHA256SUMS") {
                shaSumsUrl = url
            }
        }

        val resolvedAppVer = bestApkVer ?: TITLE_APP_RE.find(title)?.groupValues?.getOrNull(1)
        val summary = body?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("|") && !it.startsWith("```") }
            ?.take(3)
            ?.joinToString("\n")
            ?.take(280)
            ?.takeIf { it.isNotBlank() }

        return ReleaseInfo(
            tagName = tag,
            title = title,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
            notesSummary = summary,
            latestAppVersion = resolvedAppVer,
            apkAssetName = bestApkName,
            apkDownloadUrl = bestApkUrl,
            fdlPackName = fdlZipName,
            fdlPackUrl = fdlZipUrl,
            fdlPackSha256Url = fdlShaUrl,
            sha256SumsUrl = shaSumsUrl,
        )
    }

    /**
     * Parses a `SHA256SUMS` file or single-line `<file>.sha256` sidecar for [fileName].
     * Returns lowercase 64-char hex or null if absent/malformed.
     */
    fun parseSha256ForFile(text: String, fileName: String): String? {
        val targetBase = fileName.substringAfterLast('/')
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val m = SHA_LINE_RE.matchEntire(line) ?: continue
            val hash = m.groupValues[1].lowercase(Locale.US)
            val entry = m.groupValues[2].substringAfterLast('/')
            if (entry == targetBase) return hash
        }
        return null
    }

    private fun Map<*, *>.str(key: String): String? = this[key] as? String
}

/** Tiny strict recursive-descent JSON parser for GitHub API payloads. */
internal object MiniJson {
    fun parse(input: String): Any? {
        val p = Parser(input)
        val v = p.value()
        p.skipWs()
        if (!p.eof()) error("trailing characters at ${p.pos}")
        return v
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun eof() = pos >= s.length

        fun skipWs() {
            while (pos < s.length && s[pos] <= ' ') pos++
        }

        fun value(): Any? {
            skipWs()
            if (eof()) error("unexpected EOF")
            return when (s[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                '-', in '0'..'9' -> number()
                else -> error("unexpected char '${s[pos]}' at $pos")
            }
        }

        private fun obj(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (!eof() && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (eof() || s[pos] != '"') error("expected string key at $pos")
                val k = str()
                skipWs()
                if (eof() || s[pos] != ':') error("expected ':' at $pos")
                pos++
                map[k] = value()
                skipWs()
                if (eof()) error("unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> error("expected ',' or '}' at $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (!eof() && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += value()
                skipWs()
                if (eof()) error("unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> error("expected ',' or ']' at $pos")
                }
            }
        }

        private fun str(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (!eof()) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (eof()) error("unterminated escape")
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) error("truncated \\u escape")
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("unterminated string")
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, pos)) error("expected $word at $pos")
            pos += word.length
            return value
        }

        private fun number(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (!eof() && s[pos] in '0'..'9') pos++
            var isFloat = false
            if (!eof() && s[pos] == '.') {
                isFloat = true; pos++
                while (!eof() && s[pos] in '0'..'9') pos++
            }
            if (!eof() && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true; pos++
                if (!eof() && (s[pos] == '+' || s[pos] == '-')) pos++
                while (!eof() && s[pos] in '0'..'9') pos++
            }
            val raw = s.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }
    }
}
