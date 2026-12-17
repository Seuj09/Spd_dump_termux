package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.PartRow
import io.github.seuj09.spdhost.dump.PartsTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Targeted pure-JVM unit tests for v1.4.0 audit fixes (C2, C3, E4, E8, E9). */
class AuditV14BackendTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun unlockPreflightValidatesTableVerificationAbLayoutAndCbootSize() {
        val cbootSmall = File(tmp.root, "fdl2-cboot.bin").apply { writeBytes(ByteArray(512 * 1024)) }
        val cbootHuge = File(tmp.root, "fdl2-cboot-huge.bin").apply { writeBytes(ByteArray(3 * 1024 * 1024)) }
        val abVerified = PartsTable(
            shift = 10,
            verified = true,
            rows = listOf(
                PartRow(1, "uboot_a", 2048, 2L shl 20),
                PartRow(2, "uboot_b", 2048, 2L shl 20),
            ),
        )
        val abUnverified = abVerified.copy(verified = false)
        val nonAb = PartsTable(
            shift = 10,
            verified = true,
            rows = listOf(PartRow(1, "uboot", 2048, 2L shl 20)),
        )

        assertTrue(UnlockRepo.evaluatePreflight(abVerified, cbootSmall).ok)
        assertFalse(UnlockRepo.evaluatePreflight(null, cbootSmall).ok)
        assertFalse(UnlockRepo.evaluatePreflight(abUnverified, cbootSmall).ok)
        assertFalse(UnlockRepo.evaluatePreflight(nonAb, cbootSmall).ok)
        assertFalse(UnlockRepo.evaluatePreflight(abVerified, null).ok)
        assertFalse(UnlockRepo.evaluatePreflight(abVerified, File(tmp.root, "missing.bin")).ok)
        val tooBig = UnlockRepo.evaluatePreflight(abVerified, cbootHuge)
        assertFalse(tooBig.ok)
        assertTrue(tooBig.reasons.any { it.contains("exceeds", ignoreCase = true) })
    }

    @Test fun unlockStep5SuccessRequiresCleanRcOrLoaderProgress() {
        val splPath = "/data/x/unlock-work/spl-unlock.bin"
        val cmds = listOf("--timeout", "3000", "fdl", splPath, "0x65000800")

        // rc=0 always succeeds
        assertTrue(UnlockRepo.isStep5Success(cmds, 0, null))
        // rc=null, rc=2 (usage), rc=130 (SIGINT), or zero progress must NOT mark UNLOCK_SENT
        assertFalse(UnlockRepo.isStep5Success(cmds, null, null))
        assertFalse(UnlockRepo.isStep5Success(cmds, 1, null))
        assertFalse(UnlockRepo.isStep5Success(cmds, 1, SessionView()))
        assertFalse(UnlockRepo.isStep5Success(cmds, 2, SessionView(stage = "fdl1")))
        assertFalse(UnlockRepo.isStep5Success(cmds, 130, SessionView(stage = "fdl1")))

        // Progress on a different file (e.g. exec_addr stub) does not count
        val stubOnly = SessionView(
            progressState = ProgressState("loader", "/data/x/stub.bin", 512L, 512L, 1f, null, 0L, 512L),
        )
        assertFalse(UnlockRepo.isStep5Success(cmds, 1, stubOnly))

        // Real upload progress on spl-unlock.bin followed by USB disconnect counts as sent
        val sentSpl = SessionView(
            progressState = ProgressState("loader", splPath, 65536L, 262144L, 0.25f, null, 0L, 65536L),
        )
        assertTrue(UnlockRepo.isStep5Success(cmds, 1, sentSpl))
        assertTrue(UnlockRepo.isStep5Success(cmds, 1, SessionView(stage = "fdl1")))
    }

    @Test fun decodeLockStatusRequiresExact64Bytes() {
        assertFalse(UnlockRepo.decodeLockStatus(ByteArray(0)).unlocked)
        assertFalse(UnlockRepo.decodeLockStatus(ByteArray(16) { 0x41 }).unlocked)
        assertTrue(UnlockRepo.decodeLockStatus(ByteArray(16) { 0x41 }).summary.contains("16 of 64"))
        assertFalse(UnlockRepo.decodeLockStatus(ByteArray(128) { 0x41 }).unlocked)
        assertFalse(UnlockRepo.decodeLockStatus(ByteArray(64)).unlocked)
        assertTrue(UnlockRepo.decodeLockStatus(ByteArray(64) { if (it < 4) 0x41 else 0 }).unlocked)
    }

    @Test fun planRunnerSanitizesDotFilenamesAndScopedWritePartCleanup() {
        assertEquals("misc.img", PlanRunner.sanitizeStageFilename(".", "misc.img"))
        assertEquals("misc.img", PlanRunner.sanitizeStageFilename("..", "misc.img"))
        assertEquals("misc.img", PlanRunner.sanitizeStageFilename("...", "misc.img"))
        assertEquals("boot_a.img", PlanRunner.sanitizeBatchFilename("boot_a.img"))
        assertThrows(IllegalArgumentException::class.java) { PlanRunner.sanitizeBatchFilename(".") }
        assertThrows(IllegalArgumentException::class.java) { PlanRunner.sanitizeBatchFilename("..") }
        assertThrows(IllegalArgumentException::class.java) { PlanRunner.sanitizeBatchFilename("...") }

        val flashStaged = "/data/x/write-stage/s123-boot_a.img"
        val step6Cmds = listOf(
            "--confirm-plan", "0".repeat(64),
            "parts", "/d/meta/partition_list.txt",
            "write-part", "splloader", "/data/x/unlock-work/splloader.img",
            "write-part", "uboot_a", "/data/x/unlock-work/uboot_a.img",
            "reset",
        )
        assertFalse(PlanRunner.writePartReferencesPath(step6Cmds, flashStaged))

        val flashCmds = listOf(
            "--confirm-plan", "0".repeat(64),
            "parts", "/d/meta/partition_list.txt",
            "write-part", "boot_a", flashStaged,
            "reset",
        )
        assertTrue(PlanRunner.writePartReferencesPath(flashCmds, flashStaged))
    }
}
