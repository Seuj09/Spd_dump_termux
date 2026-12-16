package io.github.seuj09.spdhost.loader

import io.github.seuj09.spdhost.engine.EngineArgv
import io.github.seuj09.spdhost.engine.HexMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class CustomLoaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val baseCfg = CustomLoaderConfig(
        label = "My T610",
        fdl1Path = "/data/user/0/x/files/loaders/custom/fdl1.bin",
        fdl1Addr = "0x5500",
        fdl2Path = "/data/user/0/x/files/loaders/custom/fdl2.bin",
        fdl2Addr = "0x9efffe00",
        stubPath = "/data/user/0/x/files/loaders/custom/stub.bin",
        stubAddr = "0x3ee8",
    )

    @Test fun hexAddrNormalizationAndValidation() {
        assertEquals("0x65000800", CustomLoader.normalizeHexAddr(" 0X65000800 "))
        assertEquals("0x5500", CustomLoader.normalizeHexAddr("0x5500"))
        assertTrue(CustomLoader.isValidHexAddr("0x9efffe00"))
        assertNull(CustomLoader.normalizeHexAddr("5500"))
        assertNull(CustomLoader.normalizeHexAddr("0x"))
        assertNull(CustomLoader.normalizeHexAddr("0xgggg"))
        assertFalse(CustomLoader.isValidHexAddr(""))
    }

    @Test fun validatesPathsAddressesAndOptionalStub() {
        assertEquals(emptyList<String>(), CustomLoader.validate(baseCfg))
        assertEquals(emptyList<String>(), CustomLoader.validate(baseCfg.copy(stubPath = null, stubAddr = null)))

        // Half-configured stub is refused.
        assertTrue(CustomLoader.validate(baseCfg.copy(stubAddr = null)).isNotEmpty())
        assertTrue(CustomLoader.validate(baseCfg.copy(stubPath = null)).isNotEmpty())

        // Path traversal and relative paths are refused.
        assertTrue(CustomLoader.validate(baseCfg.copy(fdl1Path = "rel/fdl1.bin")).isNotEmpty())
        assertTrue(CustomLoader.validate(baseCfg.copy(fdl2Path = "/data/../evil.bin")).isNotEmpty())
        assertTrue(CustomLoader.validate(baseCfg.copy(fdl1Addr = "1234")).isNotEmpty())
    }

    @Test fun buildsLoaderArgsForAllHexModesAndExecAddr2() {
        assertEquals(
            listOf(
                "exec_addr", "0x3ee8", baseCfg.stubPath!!,
                "fdl", baseCfg.fdl1Path, "0x5500",
                "fdl", baseCfg.fdl2Path, "0x9efffe00",
            ),
            CustomLoader.toLoaderArgs(baseCfg, HexMode.PRIMARY, execAddr2 = false),
        )
        assertEquals(
            listOf(
                "exec_addr2", "0x3ee8", baseCfg.stubPath!!,
                "fdl", baseCfg.fdl1Path, "0x5500",
                "fdl", baseCfg.fdl2Path, "0x9efffe00",
            ),
            CustomLoader.toLoaderArgs(baseCfg, HexMode.PRIMARY, execAddr2 = true),
        )
        assertEquals(
            listOf(
                "fdl", baseCfg.fdl1Path, "0x5500",
                "fdl", baseCfg.fdl2Path, "0x9efffe00",
            ),
            CustomLoader.toLoaderArgs(baseCfg, HexMode.NONE, execAddr2 = true),
        )
        assertThrows(EngineArgv.Refused::class.java) {
            CustomLoader.toLoaderArgs(baseCfg.copy(fdl1Addr = "bad"))
        }
    }

    @Test fun stageStreamCopiesHashesAndRejectsEmpty() {
        val dir = tmp.newFolder("custom")
        val dest = File(dir, "fdl1.bin")
        val payload = "hello-fdl1".toByteArray()
        val (bytes, sha) = CustomLoader.stageStream(ByteArrayInputStream(payload), dest)
        assertEquals(payload.size.toLong(), bytes)
        assertEquals(64, sha.length)
        assertTrue(dest.isFile)
        assertFalse(File(dir, ".fdl1.bin.tmp").exists())

        val emptyDest = File(dir, "empty.bin")
        assertThrows(LoaderPack.Refused::class.java) {
            CustomLoader.stageStream(ByteArrayInputStream(ByteArray(0)), emptyDest)
        }
        assertFalse(emptyDest.exists())
        assertFalse(File(dir, ".empty.bin.tmp").exists())
    }
}
