package io.github.seuj09.spdhost.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.seuj09.spdhost.e8.E8App
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = E8App::class)
class UpdateRepoTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun fetchesReleaseCachesEtagHonorsCooldownAndDismisses() {
        val fdlSha = "24101d878d9314f2abecbc403b628fe8e5c515c2895bda9e6b197c11a35ce142"
        val releaseJson = """
            {
              "tag_name": "v2.1.0",
              "name": "spdhost CLI v2.1.0 / Android App v1.2.0",
              "html_url": "https://github.com/Seuj09/Spd_dump_termux/releases/tag/v2.1.0",
              "assets": [
                {
                  "name": "spdhost-app-1.2.0-release.apk",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/spdhost-app-1.2.0-release.apk"
                },
                {
                  "name": "fdl-pack-test.zip",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/fdl-pack-test.zip"
                },
                {
                  "name": "fdl-pack-test.zip.sha256",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/fdl-pack-test.zip.sha256"
                }
              ]
            }
        """.trimIndent()

        var calls = 0
        var lastEtagSent: String? = null
        var clock = 1_000_000L
        var online = true

        val fakeHttp = object : UpdateHttpClient {
            override fun get(url: String, etag: String?): HttpTextResponse {
                calls++
                return when {
                    url == GitHubHosts.LATEST_RELEASE_API -> {
                        lastEtagSent = etag
                        if (etag == "\"e1\"") HttpTextResponse(304, null, "\"e1\"")
                        else HttpTextResponse(200, releaseJson, "\"e1\"")
                    }
                    url.endsWith(".sha256") -> HttpTextResponse(200, "$fdlSha  fdl-pack-test.zip\n", null)
                    else -> HttpTextResponse(404, null, null)
                }
            }
        }

        val repo = UpdateRepo(
            ctx = ctx,
            currentAppVersion = "1.1.0",
            http = fakeHttp,
            connectivityCheck = { online },
            nowMs = { clock },
            runAsync = { it.run() },
        )

        // First auto-check fetches release + .sha256 sidecar.
        repo.checkIfOnlineAndStale()
        assertEquals(2, calls)
        assertTrue(repo.state.value.hasAppUpdate)
        assertTrue(repo.state.value.showAppUpdateBanner)
        assertEquals(fdlSha, repo.state.value.remoteFdlSha256)

        // Within 6h cooldown: auto-check makes zero HTTP calls.
        clock += 60_000L
        repo.checkIfOnlineAndStale()
        assertEquals(2, calls)

        // Past 6h cooldown: sends saved ETag and accepts 304 cleanly.
        clock += UpdateRepo.AUTO_CHECK_COOLDOWN_MS + 1000L
        repo.checkIfOnlineAndStale()
        assertEquals(3, calls)
        assertEquals("\"e1\"", lastEtagSent)
        assertEquals("1.2.0", repo.state.value.latest?.latestAppVersion)

        // Dismissing hides banner for 1.2.0.
        repo.dismissAppUpdate("1.2.0")
        assertFalse(repo.state.value.showAppUpdateBanner)

        // Offline manual check reports clean friendly offline message without calling HTTP.
        online = false
        repo.checkNow()
        assertEquals(3, calls)
        assertTrue(repo.state.value.error.orEmpty().contains("offline", ignoreCase = true))
        assertTrue(repo.state.value.error.orEmpty().contains("internet", ignoreCase = true))
    }

    @Test fun bypassesEtagWhenCachedLatestIsNull() {
        val prefs = ctx.getSharedPreferences("spdhost_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .remove("update_cached_release_json")
            .putString("update_cached_etag", "\"stale-etag\"")
            .putLong("update_last_checked_ms", 0L)
            .commit()

        val releaseJson = """
            {
              "tag_name": "v2.1.0",
              "name": "spdhost CLI v2.1.0 / Android App v1.4.0",
              "html_url": "https://github.com/Seuj09/Spd_dump_termux/releases/tag/v2.1.0",
              "assets": [
                {
                  "name": "spdhost-app-1.4.0-release.apk",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/spdhost-app-1.4.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        var sentEtag: String? = "SENTINEL"
        val fakeHttp = object : UpdateHttpClient {
            override fun get(url: String, etag: String?): HttpTextResponse {
                sentEtag = etag
                return if (etag != null) HttpTextResponse(304, null, etag)
                else HttpTextResponse(200, releaseJson, "\"fresh-etag\"")
            }
        }

        val repo = UpdateRepo(
            ctx = ctx,
            currentAppVersion = "1.3.0",
            http = fakeHttp,
            connectivityCheck = { true },
            nowMs = { 5_000_000L },
            runAsync = { it.run() },
        )
        assertEquals(null, repo.state.value.latest)
        repo.checkIfOnlineAndStale()
        assertEquals(null, sentEtag)
        assertEquals("1.4.0", repo.state.value.latest?.latestAppVersion)
        assertTrue(repo.state.value.hasAppUpdate)
    }
}
