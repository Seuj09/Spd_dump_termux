package io.github.seuj09.spdhost.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PacRunnerTest {
    private val sampleList = """
        pac_version: BP_R1.0.0
        pac_size: 4294967296
        fw_name: UMS9230_1H10
        fw_version: X6815B-H6916-S-230410
        fw_alias: X6815B
        head_crc: 0x1a2b
        type = 0, size = 0x12000, offset = 0x84c, addr = 0x65000800, id = "FDL", name = "fdl1-sign.bin"
        type = 0, size = 0x86400, offset = 0x1284c, addr = 0x9efffe00, id = "FDL2", name = "fdl2-sign.bin"
        type = 2, size = 0x4000000, offset = 0x98c4c, id = "BOOT", name = "boot.img"
        type = 0x101, id = "EraseUBOOT"
    """.trimIndent() + "\n"

    @Test fun parsesListHeaderAndEntries() {
        val info = PacRunner.parseListOutput(sampleList)
        assertEquals("BP_R1.0.0", info.version)
        assertEquals(4294967296L, info.sizeBytes)
        assertEquals("UMS9230_1H10", info.product)
        assertEquals("X6815B-H6916-S-230410", info.firmware)
        assertEquals("X6815B", info.alias)
        assertTrue(info.headCrcOk)
        assertEquals(4, info.entries.size)

        val fdl1 = info.entries[0]
        assertEquals("FDL", fdl1.id)
        assertEquals("fdl1-sign.bin", fdl1.name)
        assertEquals(0x12000L, fdl1.sizeBytes)
        assertEquals(0x84cL, fdl1.offsetBytes)
        assertEquals("0x65000800", fdl1.addr)
        assertTrue(fdl1.extractable)

        val boot = info.entries[2]
        assertEquals("boot.img", boot.name)
        assertNull(boot.addr)
        assertTrue(boot.extractable)

        val eraseOp = info.entries[3]
        assertEquals("EraseUBOOT", eraseOp.id)
        assertEquals("", eraseOp.name)
        assertFalse(eraseOp.extractable)
    }

    @Test fun parsesCheckOutputOkAndMismatch() {
        val ok = PacRunner.parseCheckOutput(0, "head_crc: 0x1a2b\ndata_crc: 0x3c4d\n", "")
        assertTrue(ok.ok)
        assertEquals("head_crc: 0x1a2b", ok.headCrcLine)
        assertEquals("data_crc: 0x3c4d", ok.dataCrcLine)

        val badData = PacRunner.parseCheckOutput(1, "head_crc: 0x1a2b\ndata_crc: 0x3c4d (expected 0xffff)\n", "")
        assertFalse(badData.ok)

        val badRc = PacRunner.parseCheckOutput(1, "head_crc: 0x1a2b\ndata_crc: 0x3c4d\n", "read failed")
        assertFalse(badRc.ok)
    }

    @Test fun buildsSafeArgvAndRejectsBadPathsOrFilters() {
        assertEquals(
            listOf("/lib/libspdhost.so", "unpac", "list", "/data/pac/a.pac"),
            PacRunner.listArgv("/lib/libspdhost.so", "/data/pac/a.pac"),
        )
        assertEquals(
            listOf("/lib/libspdhost.so", "unpac", "check", "/data/pac/a.pac"),
            PacRunner.checkArgv("/lib/libspdhost.so", "/data/pac/a.pac"),
        )
        assertEquals(
            listOf("/lib/libspdhost.so", "unpac", "-d", "/ext/unpac/fw", "extract", "/data/pac/a.pac", "boot.img", "fdl1-sign.bin"),
            PacRunner.extractArgv("/lib/libspdhost.so", "/ext/unpac/fw", "/data/pac/a.pac", listOf("boot.img", "fdl1-sign.bin")),
        )
        assertThrows(IllegalArgumentException::class.java) {
            PacRunner.extractArgv("/lib/libspdhost.so", "/ext/unpac/fw", "/data/pac/a.pac", listOf("../evil"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PacRunner.extractArgv("/lib/libspdhost.so", "/ext/unpac/fw", "/data/pac/a.pac", listOf("-d"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PacRunner.listArgv("rel/core", "/data/pac/a.pac")
        }
    }

    @Test fun sanitizesFilenames() {
        assertEquals("X6815B_fw_v1", PacRunner.sanitizeBaseName("X6815B fw/v1.pac"))
        assertEquals("firmware.pac", PacRunner.sanitizeName(""))
        assertEquals("firmware.pac", PacRunner.sanitizeName("."))
        assertEquals("firmware.pac", PacRunner.sanitizeName(".."))
        assertEquals("firmware.pac", PacRunner.sanitizeName("..."))
        assertEquals("pac", PacRunner.sanitizeBaseName("."))
        assertEquals("pac", PacRunner.sanitizeBaseName(".."))
        assertEquals("pac", PacRunner.sanitizeBaseName("...pac"))
    }
}
