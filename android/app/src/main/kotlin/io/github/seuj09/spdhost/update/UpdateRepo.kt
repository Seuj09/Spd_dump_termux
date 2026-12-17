package io.github.seuj09.spdhost.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.ui.UserMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class HttpTextResponse(
    val code: Int,
    val body: String? = null,
    val etag: String? = null,
)

interface UpdateHttpClient {
    @Throws(IOException::class)
    fun get(url: String, etag: String? = null): HttpTextResponse
}

class DefaultUpdateHttpClient(
    private val userAgent: String = "spdhost-android/${BuildConfig.VERSION_NAME}",
) : UpdateHttpClient {
    override fun get(url: String, etag: String?): HttpTextResponse {
        var current = url
        for (hop in 0 until MAX_REDIRECTS) {
            if (!GitHubHosts.isAllowedHttpsUrl(current)) {
                throw IOException("Refused untrusted URL host")
            }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", userAgent)
                if (current.startsWith("https://api.github.com/")) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (!etag.isNullOrBlank() && hop == 0) {
                    setRequestProperty("If-None-Match", etag)
                }
            }
            try {
                val code = conn.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IOException("HTTP $code without Location")
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return HttpTextResponse(code = code, body = null, etag = conn.getHeaderField("ETag") ?: etag)
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_TEXT_BYTES) throw IOException("Response too large (> ${MAX_TEXT_BYTES / 1024} KiB)")
                        out.write(buf, 0, r)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
                return HttpTextResponse(code = code, body = body, etag = conn.getHeaderField("ETag"))
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_TEXT_BYTES = 512 * 1024
    }
}

data class UpdateState(
    val checking: Boolean = false,
    val isOnline: Boolean = false,
    val latest: ReleaseInfo? = null,
    val remoteFdlSha256: String? = null,
    val hasAppUpdate: Boolean = false,
    val dismissedAppVersion: String? = null,
    val lastCheckedMs: Long = 0L,
    val error: String? = null,
) {
    val showAppUpdateBanner: Boolean
        get() {
            val ver = latest?.latestAppVersion ?: return false
            return hasAppUpdate && dismissedAppVersion != ver
        }

    fun hasFdlUpdateFor(installedPackSha256: String?): Boolean {
        val remote = remoteFdlSha256 ?: return false
        val rel = latest ?: return false
        if (rel.fdlPackUrl == null) return false
        return installedPackSha256 == null || !installedPackSha256.equals(remote, ignoreCase = true)
    }
}

/**
 * Automatic GitHub Release update notifier + online FDL metadata fetcher.
 * Uses ETag + 6-hour cooldown on auto-checks, never blocks startup, and
 * gracefully degrades offline.
 */
class UpdateRepo(
    private val ctx: Context,
    private val currentAppVersion: String = BuildConfig.VERSION_NAME,
    private val http: UpdateHttpClient = DefaultUpdateHttpClient(),
    private val connectivityCheck: () -> Boolean = { checkNetworkOnline(ctx) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val runAsync: (Runnable) -> Unit = { r -> defaultWorker.execute(r) },
) {
    private val prefs by lazy { ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private fun loadInitialState(): UpdateState {
        val cachedJson = prefs.getString(KEY_CACHED_JSON, null)
        val cachedRelease = cachedJson?.let { ReleaseParser.parseLatestReleaseJson(it) }
        val cachedFdlSha = prefs.getString(KEY_CACHED_FDL_SHA, null)
        val dismissed = prefs.getString(KEY_DISMISSED_APP_VER, null)
        val lastChecked = prefs.getLong(KEY_LAST_CHECKED_MS, 0L)
        val online = runCatching { connectivityCheck() }.getOrDefault(false)
        return UpdateState(
            isOnline = online,
            latest = cachedRelease,
            remoteFdlSha256 = cachedFdlSha,
            hasAppUpdate = cachedRelease?.isNewerAppThan(currentAppVersion) == true,
            dismissedAppVersion = dismissed,
            lastCheckedMs = lastChecked,
        )
    }

    fun refreshConnectivity() {
        val online = runCatching { connectivityCheck() }.getOrDefault(false)
        _state.update { it.copy(isOnline = online) }
    }

    /** Auto-check called on launch/resume when online and past the cooldown window. */
    fun checkIfOnlineAndStale() = runAsync {
        val online = runCatching { connectivityCheck() }.getOrDefault(false)
        _state.update { it.copy(isOnline = online) }
        if (!online) return@runAsync
        val elapsed = nowMs() - _state.value.lastCheckedMs
        if (_state.value.latest != null && elapsed in 0 until AUTO_CHECK_COOLDOWN_MS) return@runAsync
        performCheck(manual = false)
    }

    /** User-triggered check (bypasses cooldown, reports clear status). */
    fun checkNow() = runAsync {
        val online = runCatching { connectivityCheck() }.getOrDefault(false)
        _state.update { it.copy(isOnline = online) }
        if (!online) {
            _state.update { it.copy(checking = false, error = "You're offline — check your internet connection and try again.") }
            return@runAsync
        }
        performCheck(manual = true)
    }

    fun dismissAppUpdate(version: String) {
        prefs.edit().putString(KEY_DISMISSED_APP_VER, version).apply()
        _state.update { it.copy(dismissedAppVersion = version) }
    }

    private fun performCheck(manual: Boolean) {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true, error = null) }
        try {
            val savedEtag = if (manual || _state.value.latest == null) null else prefs.getString(KEY_ETAG, null)
            val resp = http.get(GitHubHosts.LATEST_RELEASE_API, savedEtag)
            val now = nowMs()

            when (resp.code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    prefs.edit().putLong(KEY_LAST_CHECKED_MS, now).apply()
                    val cur = _state.value.latest
                    var fdlSha = _state.value.remoteFdlSha256
                    if (cur != null && fdlSha == null) {
                        fdlSha = fetchFdlSha256(cur)
                        if (fdlSha != null) prefs.edit().putString(KEY_CACHED_FDL_SHA, fdlSha).apply()
                    }
                    _state.update {
                        it.copy(
                            checking = false,
                            isOnline = true,
                            remoteFdlSha256 = fdlSha,
                            lastCheckedMs = now,
                            error = null,
                        )
                    }
                }
                in 200..299 -> {
                    val body = resp.body ?: throw IOException("Empty GitHub response")
                    val info = ReleaseParser.parseLatestReleaseJson(body)
                        ?: throw IOException("Could not parse GitHub release metadata")
                    val fdlSha = fetchFdlSha256(info)
                    prefs.edit()
                        .putString(KEY_CACHED_JSON, body)
                        .putString(KEY_ETAG, resp.etag)
                        .putString(KEY_CACHED_FDL_SHA, fdlSha)
                        .putLong(KEY_LAST_CHECKED_MS, now)
                        .apply()
                    _state.update {
                        it.copy(
                            checking = false,
                            isOnline = true,
                            latest = info,
                            remoteFdlSha256 = fdlSha,
                            hasAppUpdate = info.isNewerAppThan(currentAppVersion),
                            lastCheckedMs = now,
                            error = null,
                        )
                    }
                }
                else -> throw IOException("HTTP_CODE:${resp.code}")
            }
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    checking = false,
                    error = if (manual) UserMessages.networkError(e) else null,
                )
            }
        }
    }

    private fun fetchFdlSha256(info: ReleaseInfo): String? {
        val zipName = info.fdlPackName ?: return null
        val urls = listOfNotNull(info.fdlPackSha256Url, info.sha256SumsUrl)
        for (u in urls) {
            val text = runCatching {
                val r = http.get(u)
                if (r.code in 200..299) r.body else null
            }.getOrNull() ?: continue
            ReleaseParser.parseSha256ForFile(text, zipName)?.let { return it }
        }
        return null
    }

    companion object {
        const val AUTO_CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L
        private const val PREFS_NAME = "spdhost_prefs"
        private const val KEY_CACHED_JSON = "update_cached_release_json"
        private const val KEY_ETAG = "update_cached_etag"
        private const val KEY_CACHED_FDL_SHA = "update_cached_fdl_sha"
        private const val KEY_DISMISSED_APP_VER = "update_dismissed_app_ver"
        private const val KEY_LAST_CHECKED_MS = "update_last_checked_ms"

        private val defaultWorker = Executors.newSingleThreadExecutor { r ->
            Thread(r, "update-check").apply { isDaemon = true }
        }

        fun checkNetworkOnline(ctx: Context): Boolean {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }
}
