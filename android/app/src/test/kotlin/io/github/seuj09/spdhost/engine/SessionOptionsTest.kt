package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.loader.LoaderPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionOptionsTest {
    private val root = "/data/user/0/x/files/loaders"
    private val dir = "/storage/emulated/0/Android/data/x/files/dumps/20261216-120000"
    private val ix = LoaderPack.parseIndex(File("../../no-root/fdl/index").readText())
    private val pair = ix.pairs.first { it.id == "ums9230/infinix" }

    @Test fun defaultsPreserveE2ArgvAndSummaryIsNull() {
        val def = SessionOptions()
        assertTrue(def.isDefaultTransport)
        assertNull(def.activeOverridesSummary())
        assertEquals(SessionArgs.loaders(root, ix, pair), SessionArgs.loaders(root, ix, pair, def))
        assertEquals(SessionArgs.hello(), SessionArgs.hello(def))
        val l = SessionArgs.loaders(root, ix, pair, def)
        assertEquals(
            SessionArgs.dump(l, dir, SessionArgs.Preset.AllLite, SessionArgs.Ending.RESET),
            SessionArgs.dump(l, dir, SessionArgs.Preset.AllLite, SessionArgs.Ending.RESET, def),
        )
    }

    @Test fun altStubNoStubExecAddr2AndKeepChargeZero() {
        val altOpts = SessionOptions(hexMode = HexMode.ALT, execAddr2 = true, keepCharge = false)
        val altLoaders = SessionArgs.loaders(root, ix, pair, altOpts)
        assertEquals(
            listOf(
                "keep_charge", "0",
                "exec_addr2", "0x65015f48", "$root/fdl/ums9230/custom_exec_no_verify_65015f48.bin",
                "fdl", "$root/fdl/ums9230/infinix/fdl1-dl.bin", "0x65000800",
                "fdl", "$root/fdl/ums9230/infinix/fdl2-dl.bin", "0x9efffe00",
            ),
            altLoaders,
        )

        val noStubOpts = SessionOptions(hexMode = HexMode.NONE, execAddr2 = true)
        val noStubLoaders = SessionArgs.loaders(root, ix, pair, noStubOpts)
        assertEquals(
            listOf(
                "fdl", "$root/fdl/ums9230/infinix/fdl1-dl.bin", "0x65000800",
                "fdl", "$root/fdl/ums9230/infinix/fdl2-dl.bin", "0x9efffe00",
            ),
            noStubLoaders,
        )
    }

    @Test fun transportOptionsEmitValidFlagsAndValidate() {
        val opts = SessionOptions(
            hexMode = HexMode.ALT,
            execAddr2 = true,
            noLineState = true,
            timeoutMs = 10_000,
            stepBytes = 0x4000,
            keepCharge = false,
            ending = SessionArgs.Ending.POWER_OFF,
        )
        assertFalse(opts.isDefaultTransport)
        val summary = opts.activeOverridesSummary()
        assertNotNull(summary)
        assertTrue(summary!!.contains("no-line-state"))
        assertTrue(summary.contains("keep_charge=0"))

        val l = SessionArgs.loaders(root, ix, pair, opts)
        val cmds = SessionArgs.parts(l, dir, opts.ending, opts)
        assertEquals(
            listOf("--timeout", "10000", "--no-line-state", "--step", "16384", "--part-xml", "$dir/meta"),
            cmds.take(7),
        )
        EngineArgv.validate(cmds)
    }

    @Test fun stepAndTimeoutSanitizationAndRefusal() {
        assertEquals(100, SessionOptions.clampTimeout(5))
        assertEquals(600_000, SessionOptions.clampTimeout(999_999))
        assertTrue(SessionOptions.isValidStep(0))
        assertTrue(SessionOptions.isValidStep(2048))
        assertTrue(SessionOptions.isValidStep(0xf800))
        assertFalse(SessionOptions.isValidStep(1024))
        assertFalse(SessionOptions.isValidStep(3000))
        assertFalse(SessionOptions.isValidStep(65536))
        assertEquals(0, SessionOptions.sanitizeStep(-10))
        assertEquals(4096, SessionOptions.sanitizeStep(5000))
        assertEquals(0xf800, SessionOptions.sanitizeStep(999_999))

        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(listOf("--step", "3000", "ping"))
        }
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(listOf("keep_charge", "2", "fdl", "/a", "0x1", "fdl", "/b", "0x2", "parts", "/p"))
        }
    }
}
