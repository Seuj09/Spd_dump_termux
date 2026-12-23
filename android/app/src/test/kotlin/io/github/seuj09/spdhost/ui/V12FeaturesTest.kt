package io.github.seuj09.spdhost.ui

import io.github.seuj09.spdhost.engine.PlanRunner
import io.github.seuj09.spdhost.engine.UnlockRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class V12FeaturesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun userMessagesHideCrypticExceptionsAndHttpCodes() {
        val dns = UserMessages.networkError(UnknownHostException("api.github.com"))
        assertTrue(dns.contains("internet connection", ignoreCase = true))
        assertFalse(dns.contains("UnknownHostException"))

        val timeout = UserMessages.networkError(SocketTimeoutException("connect timed out"))
        assertTrue(timeout.contains("timed out", ignoreCase = true))

        val rateLimit = UserMessages.networkError(IOException("HTTP_CODE:403"))
        assertTrue(rateLimit.contains("limiting", ignoreCase = true))
        assertFalse(rateLimit.contains("403"))

        val planNoTable = UserMessages.planError("plan: no saved partition table in state dir (table-last)")
        assertTrue(planNoTable.contains("partition table", ignoreCase = true))

        val okOne = UserMessages.sessionSummary(0, stopped = false, logTail = emptyList(), okFiles = 1)
        assertTrue(okOne.contains("1 partition "))

        val okMsg = UserMessages.sessionSummary(0, stopped = false, logTail = emptyList(), okFiles = 5)
        assertTrue(okMsg.contains("5 partitions"))

        val stoppedMsg = UserMessages.sessionSummary(143, stopped = true, logTail = emptyList())
        assertTrue(stoppedMsg.contains("Stopped", ignoreCase = true))

        val unplug = UserMessages.sessionSummary(1, stopped = false, logTail = listOf("usb read: ENODEV no such device"))
        assertTrue(unplug.contains("disconnected", ignoreCase = true))
    }

    @Test fun changelogHasLatest200AndHistory() {
        val latest = AppChangelog.latest()
        assertEquals("2.0.1", latest.versionName)
        assertEquals(20001, latest.versionCode)
        assertTrue(latest.entries.isNotEmpty())
        assertTrue(latest.items.isNotEmpty())
        assertTrue(AppChangelog.releases.size >= 8)
    }

    @Test fun unlockLockStatusDecodesLockedAndUnlockedBlobs() {
        val zeros = ByteArray(64)
        val locked = UnlockRepo.decodeLockStatus(zeros)
        assertFalse(locked.unlocked)
        assertTrue(locked.summary.contains("LOCKED"))

        val token = "unlocked-token-1234".toByteArray() + ByteArray(45)
        val unlocked = UnlockRepo.decodeLockStatus(token)
        assertTrue(unlocked.unlocked)
        assertTrue(unlocked.summary.contains("UNLOCKED"))
        assertTrue(unlocked.asciiPreview.contains("unlocked-token-1234"))
    }

    @Test fun repartitionXmlPreviewValidatesAndCatchesDuplicates() {
        val good = File(tmp.root, "good.xml").apply {
            writeText(
                """
                <Partitions>
                  <Partition id="misc" size="1"/>
                  <Partition id="boot_a" size="64"/>
                  <Partition id="userdata" size="0xffffffff"/>
                </Partitions>
                """.trimIndent()
            )
        }
        val ok = PlanRunner.previewRepartitionXml(good)
        assertTrue(ok.ok)
        assertEquals(3, ok.entryCount)
        assertEquals(listOf("misc", "boot_a", "userdata"), ok.partitionNames)

        val dup = File(tmp.root, "dup.xml").apply {
            writeText(
                """
                <Partitions>
                  <Partition id="boot_a" size="64"/>
                  <Partition id="boot_a" size="64"/>
                </Partitions>
                """.trimIndent()
            )
        }
        val bad = PlanRunner.previewRepartitionXml(dup)
        assertFalse(bad.ok)
        assertTrue(bad.error.orEmpty().contains("Duplicate"))
    }
}
