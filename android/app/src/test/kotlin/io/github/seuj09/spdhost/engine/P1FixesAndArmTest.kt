package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.DumpRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class P1FixesAndArmTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun refusedClearsLastRcSoPriorZeroCannotMaskIt() {
        val ctl = EngineController()
        ctl.started(listOf("--timeout", "3000", "ping"))
        ctl.exited(0)
        assertEquals(0, ctl.state.value.lastRc)
        ctl.refused("USB device is not open")
        assertNull(ctl.state.value.lastRc)
        assertEquals("USB device is not open", ctl.state.value.refusal)
        assertFalse(ctl.state.value.running)
    }

    @Test fun sessionViewFormatsBytesFractionAndRollingSpeed() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("512 B", formatBytes(512))
        assertEquals("64.0 KiB", formatBytes(64L shl 10))
        assertEquals("10.0 MiB", formatBytes(10L shl 20))
        assertEquals("2.00 GiB", formatBytes(2L shl 30))
        assertEquals("unknown", formatBytes(null))
        assertEquals("unknown", formatBytes(-1))

        val e1 = EngineEvent.parse("""{"ev":"progress","op":"read","name":"boot_a","done":1048576,"total":4194304}""")!!
        val e2 = EngineEvent.parse("""{"ev":"progress","op":"read","name":"boot_a","done":3145728,"total":4194304}""")!!
        var v = SessionView().reduce(e1, nowMs = 1_000L)
        assertEquals(0.25f, v.progressState!!.fraction!!, 0.001f)
        assertNull(v.progressState!!.speedMbps)
        v = v.reduce(e2, nowMs = 2_000L)
        assertEquals(0.75f, v.progressState!!.fraction!!, 0.001f)
        assertNotNull(v.progressState!!.speedMbps)
        assertTrue(v.progress!!.contains("MiB"))
        assertTrue(v.progress!!.contains("MB/s"))
    }

    @Test fun armControllerValidatesAndConsumesAtomically() {
        val arm = ArmController()
        assertNull(arm.consumeIfArmed())
        assertThrows(EngineArgv.Refused::class.java) { arm.arm("bad", listOf("erase-part", "misc")) }
        arm.arm("Hello", SessionArgs.hello())
        assertEquals("Hello", arm.armed.value?.label)
        val got = arm.consumeIfArmed()
        assertNotNull(got)
        assertEquals(SessionArgs.hello(), got!!.commands)
        assertNull(arm.armed.value)
        assertNull(arm.consumeIfArmed())

        // E10: ArmedAction expiry check and expired consume rejection
        arm.arm("Planned", SessionArgs.hello(), expiresAtEpochSec = 1000L)
        assertFalse(arm.armed.value!!.isExpired(999L))
        assertTrue(arm.armed.value!!.isExpired(1000L))
        assertNull(arm.consumeIfArmed(nowEpochSec = 1005L))
        assertNull(arm.armed.value)

        arm.arm("Planned Fresh", SessionArgs.hello(), expiresAtEpochSec = 2000L)
        val fresh = arm.consumeIfArmed(nowEpochSec = 1500L)
        assertNotNull(fresh)
        assertEquals("Planned Fresh", fresh!!.label)
    }

    @Test fun prunesOnlyOrphanedRunFiles() {
        val dir = tmp.newFolder("run")
        File(dir, "s1a2b3c").writeText("")
        File(dir, "e1a2b3c.jsonl").writeText("{}\n")
        File(dir, "keep.txt").writeText("hi")
        assertEquals(2, EngineSession.pruneOrphanedRunFiles(dir))
        assertFalse(File(dir, "s1a2b3c").exists())
        assertFalse(File(dir, "e1a2b3c.jsonl").exists())
        assertTrue(File(dir, "keep.txt").exists())
    }

    @Test fun dumpRepoAvoidsSameSecondCollisionsAndScansFolders() {
        val base = tmp.newFolder("dumps")
        val f1 = DumpRepo.allocateFolder(base, "20261215-110000")!!
        val f2 = DumpRepo.allocateFolder(base, "20261215-110000")!!
        val f3 = DumpRepo.allocateFolder(base, "20261215-110000")!!
        assertEquals("20261215-110000", f1.name)
        assertEquals("20261215-110000-1", f2.name)
        assertEquals("20261215-110000-2", f3.name)

        File(f2, "boot_a.img").writeBytes(ByteArray(2048))
        File(f2, "meta").mkdirs()
        File(f2, "meta/SHA256SUMS").writeText("0".repeat(64) + "  boot_a.img\n")
        File(f2, "meta/partition_list.txt").writeText("# spdhost-parts shift 10 verified 1\n")

        val scanned = DumpRepo.scanFolders(base)
        assertEquals(3, scanned.size)
        val s2 = scanned.first { it.name == "20261215-110000-1" }
        assertEquals(1, s2.imageCount)
        assertEquals(2048L, s2.totalBytes)
        assertTrue(s2.hasSums)
        assertTrue(s2.hasTable)
    }
}
