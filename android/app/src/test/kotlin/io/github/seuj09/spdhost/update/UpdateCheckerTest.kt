package io.github.seuj09.spdhost.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test fun semVerParsingAndComparison() {
        assertEquals(SemVer(1, 0, 0), SemVer.parse("1.0.0"))
        assertEquals(SemVer(1, 1, 0), SemVer.parse("v1.1.0-debug"))
        assertEquals(SemVer(2, 10, 3), SemVer.parse("2.10.3+build9"))
        assertEquals(SemVer(2, 0, 0), SemVer.parse("v2.0"))
        assertNull(SemVer.parse(""))
        assertNull(SemVer.parse("not-a-version"))

        assertTrue(SemVer.parse("1.1.0")!! > SemVer.parse("1.0.0-debug")!!)
        assertTrue(SemVer.parse("1.10.0")!! > SemVer.parse("1.2.0")!!)
        assertFalse(SemVer.parse("1.1.0")!! > SemVer.parse("1.1.0-debug")!!)
    }

    @Test fun allowedHttpsHostGuard() {
        assertTrue(GitHubHosts.isAllowedHttpsUrl("https://api.github.com/repos/Seuj09/Spd_dump_termux/releases/latest"))
        assertTrue(GitHubHosts.isAllowedHttpsUrl("https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.0.0/fdl-pack-abc.zip"))
        assertTrue(GitHubHosts.isAllowedHttpsUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(GitHubHosts.isAllowedHttpsUrl("https://release-assets.githubusercontent.com/file.zip"))

        assertFalse(GitHubHosts.isAllowedHttpsUrl("http://github.com/Seuj09/Spd_dump_termux/releases"))
        assertFalse(GitHubHosts.isAllowedHttpsUrl("https://evil.example.com/fdl-pack.zip"))
        assertFalse(GitHubHosts.isAllowedHttpsUrl("https://github.com.evil.test/file"))
        assertFalse(GitHubHosts.isAllowedHttpsUrl(""))
    }

    @Test fun parsesGitHubReleaseJsonAndPrefersReleaseApk() {
        val sample = """
            {
              "tag_name": "v2.1.0",
              "name": "spdhost CLI v2.1.0 / Android App v1.2.0",
              "html_url": "https://github.com/Seuj09/Spd_dump_termux/releases/tag/v2.1.0",
              "published_at": "2026-12-17T10:00:00Z",
              "body": "## Highlights\nAdded new SoCs and fixes.\nSecond line of notes.",
              "assets": [
                {
                  "name": "spdhost-app-1.2.0-debug.apk",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/spdhost-app-1.2.0-debug.apk"
                },
                {
                  "name": "spdhost-app-1.2.0-release.apk",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/spdhost-app-1.2.0-release.apk"
                },
                {
                  "name": "fdl-pack-abc1234.zip",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/fdl-pack-abc1234.zip"
                },
                {
                  "name": "fdl-pack-abc1234.zip.sha256",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/fdl-pack-abc1234.zip.sha256"
                },
                {
                  "name": "SHA256SUMS",
                  "browser_download_url": "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/SHA256SUMS"
                },
                {
                  "name": "spdhost-app-9.9.9-release.apk",
                  "browser_download_url": "https://untrusted.example.org/evil.apk"
                }
              ]
            }
        """.trimIndent()

        val info = ReleaseParser.parseLatestReleaseJson(sample)
        assertNotNull(info)
        info!!
        assertEquals("v2.1.0", info.tagName)
        assertEquals("1.2.0", info.latestAppVersion)
        assertEquals("spdhost-app-1.2.0-release.apk", info.apkAssetName)
        assertEquals("fdl-pack-abc1234.zip", info.fdlPackName)
        assertTrue(info.isNewerAppThan("1.1.0-debug"))
        assertFalse(info.isNewerAppThan("1.2.0"))
        assertFalse(info.isNewerAppThan("1.3.0"))
        assertTrue(info.notesSummary!!.contains("Added new SoCs"))
    }

    @Test fun parsesSha256SumsAndSidecar() {
        val fdlHash = "24101d878d9314f2abecbc403b628fe8e5c515c2895bda9e6b197c11a35ce142"
        val sums = """
            88262ec9f66c5e9d9e685e3e1b8bf673add6356bbf9e43467eccdbb0617c1e59  spdhost-arm32-static-50f8a3c.zip
            $fdlHash  fdl-pack-50f8a3c.zip
            552d2a210219209d829dd1abda77f43c57bbf4badefaf6648bf8e668ae041023 *spdhost-app-1.0.0-debug.apk
        """.trimIndent()

        assertEquals(fdlHash, ReleaseParser.parseSha256ForFile(sums, "fdl-pack-50f8a3c.zip"))
        assertEquals(
            "552d2a210219209d829dd1abda77f43c57bbf4badefaf6648bf8e668ae041023",
            ReleaseParser.parseSha256ForFile(sums, "spdhost-app-1.0.0-debug.apk"),
        )
        assertNull(ReleaseParser.parseSha256ForFile(sums, "missing.zip"))
    }

    @Test fun updateStateBannerAndFdlUpdateFlags() {
        val rel = ReleaseInfo(
            tagName = "v2.1.0",
            title = "v2.1.0",
            htmlUrl = GitHubHosts.RELEASES_WEB_URL,
            publishedAt = null,
            notesSummary = null,
            latestAppVersion = "1.2.0",
            apkAssetName = "spdhost-app-1.2.0-release.apk",
            apkDownloadUrl = "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/spdhost-app-1.2.0-release.apk",
            fdlPackName = "fdl-pack-new.zip",
            fdlPackUrl = "https://github.com/Seuj09/Spd_dump_termux/releases/download/v2.1.0/fdl-pack-new.zip",
            fdlPackSha256Url = null,
            sha256SumsUrl = null,
        )
        val sha = "a".repeat(64)
        val s = UpdateState(isOnline = true, latest = rel, remoteFdlSha256 = sha, hasAppUpdate = true)
        assertTrue(s.showAppUpdateBanner)
        assertFalse(s.copy(dismissedAppVersion = "1.2.0").showAppUpdateBanner)
        assertTrue(s.hasFdlUpdateFor(null))
        assertTrue(s.hasFdlUpdateFor("b".repeat(64)))
        assertFalse(s.hasFdlUpdateFor(sha))
    }
}
