// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.DumpRepo
import io.github.seuj09.spdhost.dump.Exporter
import io.github.seuj09.spdhost.loader.LoaderPack
import io.github.seuj09.spdhost.ui.UserMessages
import io.github.seuj09.spdhost.usb.DeviceFilter
import io.github.seuj09.spdhost.usb.DeviceInfo
import io.github.seuj09.spdhost.usb.RootController
import io.github.seuj09.spdhost.usb.Selection
import io.github.seuj09.spdhost.usb.UsbIds
import io.github.seuj09.spdhost.usb.UsbState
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
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure-JVM unit tests for v2.0.0 unified Root + No-Root transport, CLI parity
 * flags (`--wait`, `--kick`, `--kickto`, `--stage`, `rawdata`, `nand_id`),
 * guarded `misc` backup restore, POSIX quoting safety, `usb-scan` parsing,
 * ETA formatting, active slot / misc backup scanning, and `EngineController`
 * event batching.
 */
class RootTransportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root = "/data/user/0/x/files/loaders"
    private val dir = "/storage/emulated/0/Android/data/x/files/dumps/20261218-120000"
    private val sha = "b2c3d4e5".repeat(8)
    private val ix = LoaderPack.parseIndex(File("../../no-root/fdl/index").readText())
    private val pair = ix.pairs.first { it.id == "ums9230/infinix" }
    private val loaders = SessionArgs.loaders(root, ix, pair)

    @Test fun rootSessionArgvInsertsEventsAndWaitWithoutFdSockOrBlanketFlags() {
        val argv = EngineArgv.rootSession(
            core = "/data/app/lib/arm64/libspdhost.so",
            eventsPath = "/data/user/0/x/no_backup/run/e1a2b.jsonl",
            commands = SessionArgs.hello(),
            waitSec = 60,
        )
        assertEquals(
            listOf(
                "/data/app/lib/arm64/libspdhost.so",
                "--events", "/data/user/0/x/no_backup/run/e1a2b.jsonl",
                "--wait", "60",
                "--timeout", "3000",
                "ping",
            ),
            argv,
        )
        assertFalse(argv.any { it.contains("usb-fd") })
        assertFalse("--yes" in argv)
        assertFalse("--dangerous" in argv)

        // If commands already include --wait, rootSession does not duplicate it.
        val withExplicitWait = EngineArgv.rootSession(
            core = "/lib/libspdhost.so",
            eventsPath = "/run/e1.jsonl",
            commands = listOf("--wait", "15", "ping"),
            waitSec = 60,
        )
        assertEquals(1, withExplicitWait.count { it == "--wait" })
        assertEquals("15", withExplicitWait[withExplicitWait.indexOf("--wait") + 1])

        // waitSec out of bounds refused
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.rootSession("/lib/libspdhost.so", "/run/e1.jsonl", listOf("ping"), waitSec = -1)
        }
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.rootSession("/lib/libspdhost.so", "/run/e1.jsonl", listOf("ping"), waitSec = 301)
        }
    }

    @Test fun leadingOptionsWaitKickKicktoStageValidateAndEnforceBounds() {
        EngineArgv.validate(listOf("--wait", "0", "ping"))
        EngineArgv.validate(listOf("--wait", "300", "--kick", "ping"))
        EngineArgv.validate(listOf("--kickto", "0", "ping"))
        EngineArgv.validate(listOf("--kickto", "127", "ping"))
        EngineArgv.validate(listOf("--stage", "ping"))
        for (st in listOf("0", "1", "2", "brom", "fdl1", "fdl2")) {
            EngineArgv.validate(listOf("--stage", st, "ping"))
        }

        // Bounds & conflict rejections
        for (bad in listOf(
            listOf("--wait", "-1", "ping"),
            listOf("--wait", "301", "ping"),
            listOf("--wait", "abc", "ping"),
            listOf("--kickto", "-1", "ping"),
            listOf("--kickto", "128", "ping"),
            listOf("--kick", "--kickto", "2", "ping"),
            listOf("--kick", "--kick", "ping"),
            listOf("--stage", "9", "ping"),
            listOf("--stage", "invalid", "ping"),
            listOf("--stage"),
        )) {
            assertThrows(bad.joinToString(" "), EngineArgv.Refused::class.java) {
                EngineArgv.validate(bad)
            }
        }
    }

    @Test fun sessionArgsHelpersForNandIdKickReconnectRawdataAndPostFlashEndings() {
        // Default options keep read-only commands byte-clean
        val def = SessionOptions()
        assertTrue(def.isDefaultTransport)
        assertNull(def.activeOverridesSummary())

        val kickPing = SessionArgs.diagKickPing(def)
        assertEquals(listOf("--timeout", "3000", "--kick", "ping"), kickPing)

        val bootKickPing = SessionArgs.diagKickPing(def.copy(kickMode = KickMode.BOOTMODE, kickToMode = 7))
        assertEquals(listOf("--timeout", "3000", "--kickto", "7", "ping"), bootKickPing)

        val stageAuto = SessionArgs.reconnectStagePing(def)
        assertEquals(listOf("--timeout", "3000", "--stage", "ping"), stageAuto)

        val stageFdl2 = SessionArgs.reconnectStagePing(def.copy(reconnectStage = ReconnectStage.FDL2))
        assertEquals(listOf("--timeout", "3000", "--stage", "2", "ping"), stageFdl2)

        val nandProbe = SessionArgs.nandIdProbe(loaders, def)
        assertEquals(listOf("nand_id", "reset"), nandProbe.takeLast(2))
        val nandHex = SessionArgs.nandIdProbe(loaders, def, SessionArgs.Ending.POWER_OFF, "0x15")
        assertEquals(listOf("nand_id", "0x15", "power-off"), nandHex.takeLast(3))

        // Bad nand_id values refused
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(loaders + listOf("nand_id", "0x100", "reset"))
        }
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(listOf("nand_id", "reset"))
        }

        // Write templates accept rawdata 1/2 and post-flash endings reboot-recovery / reboot-fastboot
        val rawOpts = def.copy(rawdataMode = 2)
        assertFalse(rawOpts.isDefaultTransport)
        assertTrue(rawOpts.activeOverridesSummary()!!.contains("rawdata=2"))
        val writeRec = SessionArgs.writePart(
            loaders, dir, "boot_a", "/data/x/boot_a.img",
            SessionArgs.Ending.REBOOT_RECOVERY, table = null, options = rawOpts,
        )
        assertTrue("rawdata" in writeRec)
        assertEquals(listOf("rawdata", "2", "write-part", "boot_a", "/data/x/boot_a.img", "reboot-recovery"), writeRec.takeLast(6))
        EngineArgv.validate(EngineArgv.withConfirmPlan(writeRec, sha))

        val writeFb = SessionArgs.writeFiles(
            loaders, dir, "/data/x/batch", SessionArgs.Ending.REBOOT_FASTBOOT, def.copy(rawdataMode = 1),
        )
        assertEquals(listOf("rawdata", "1", "write-files", "/data/x/batch", "reboot-fastboot"), writeFb.takeLast(5))
        EngineArgv.validate(EngineArgv.withConfirmPlan(writeFb, sha))

        // Read-only sessions strictly refuse reboot-recovery / reboot-fastboot
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.parts(loaders, dir, SessionArgs.Ending.REBOOT_RECOVERY)
        }
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.dump(loaders, dir, SessionArgs.Preset.AllLite, SessionArgs.Ending.REBOOT_FASTBOOT)
        }
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.nandIdProbe(loaders, def, SessionArgs.Ending.REBOOT_RECOVERY)
        }
        // Invalid rawdata mode refused
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(loaders + listOf("rawdata", "3", "reset"))
        }
    }

    @Test fun guardedMiscBackupRestoreAllowsOnlyMetaMiscBeforeAndBlocksArbitraryMisc() {
        val validBackup = "$dir/meta/misc-before-20261218-120000.img"
        assertTrue(EngineArgv.isGuardedMiscBackupPath(validBackup))
        assertTrue(EngineArgv.isGuardedMiscBackupPath("$dir/meta/misc-before-20261218-120000-1.img"))
        assertFalse(EngineArgv.isGuardedMiscBackupPath("$dir/misc.img"))
        assertFalse(EngineArgv.isGuardedMiscBackupPath("$dir/meta/misc.img"))
        assertFalse(EngineArgv.isGuardedMiscBackupPath("$dir/meta/../misc-before-1.img"))
        assertFalse(EngineArgv.isGuardedMiscBackupPath("/tmp/misc-before-1.img"))

        val tpl = SessionArgs.restoreMiscBackup(loaders, "$dir/meta", validBackup, SessionArgs.Ending.RESET)
        val planArgv = EngineArgv.plan("/lib/libspdhost.so", tpl)
        assertTrue("plan" in planArgv)
        val confirmed = EngineArgv.withConfirmPlan(tpl, sha)
        EngineArgv.validate(confirmed)

        // Direct writePart("misc", ...) is ALWAYS refused, even with a misc-before path
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.writePart(loaders, dir, "misc", validBackup, SessionArgs.Ending.RESET)
        }
        // restoreMiscBackup rejects arbitrary paths
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.restoreMiscBackup(loaders, "$dir/meta", "/data/x/random-misc.img", SessionArgs.Ending.RESET)
        }
        // Raw validate with --confirm-plan still refuses arbitrary write-part misc
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(
                listOf("--confirm-plan", sha) + loaders +
                    listOf("parts", "$dir/meta/partition_list.txt", "write-part", "misc", "/data/x/evil.img", "reset"),
            )
        }
        // Without --confirm-plan, even a valid misc-before path is refused
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(
                loaders + listOf("parts", "$dir/meta/partition_list.txt", "write-part", "misc", validBackup, "reset"),
            )
        }
    }

    @Test fun posixQuoteAndShellScriptPreventShellInjection() {
        assertEquals("'plain'", RootEngineSession.posixQuote("plain"))
        assertEquals("''", RootEngineSession.posixQuote(""))
        assertEquals("'a'\"'\"'b'", RootEngineSession.posixQuote("a'b"))
        assertEquals("'\$(rm -rf /)'", RootEngineSession.posixQuote("\$(rm -rf /)"))
        assertEquals("'`id`'", RootEngineSession.posixQuote("`id`"))
        assertEquals("'a b\nc'", RootEngineSession.posixQuote("a b\nc"))
        assertThrows(IllegalArgumentException::class.java) {
            RootEngineSession.posixQuote("bad\u0000arg")
        }

        val stateDir = tmp.newFolder("spdhost-state")
        val envAssigns = CoreEnv.rootEnvAssignments(stateDir, "frp")
        assertEquals(2, envAssigns.size)
        assertTrue(envAssigns[0].endsWith(RootEngineSession.posixQuote(stateDir.absolutePath)))
        assertTrue(envAssigns[1].endsWith("'frp'"))

        val pidFile = File(tmp.root, "p1a2b.pid")
        val eventsFile = File(tmp.root, "e1a2b.jsonl")
        val script = RootEngineSession.buildShellScript(
            argv = listOf("/lib/libspdhost.so", "--events", eventsFile.absolutePath, "--wait", "60", "ping"),
            pidFile = pidFile,
            envAssignments = envAssigns,
            myUid = 10234,
            chownPaths = listOf(eventsFile.absolutePath, stateDir.absolutePath),
        )
        assertTrue(script.startsWith("umask 0022\n"))
        assertTrue(script.contains("cpid=\$!"))
        assertTrue(script.contains("chown -R 10234:10234"))
        assertTrue(script.endsWith("exit \"\$rc\""))
    }

    @Test fun engineLaunchPolicyAllowsRootWithoutOpenedUsbAndUsesDataSync() {
        val dev = DeviceInfo("/dev/bus/usb/001/004", UsbIds.VENDOR_SPRD, UsbIds.PRODUCT_BROM)
        // No-Root requires UsbState.Opened and uses CONNECTED_DEVICE on API 29+
        assertNotNull(EngineLaunchPolicy.startRefusal(UsbState.NoDevice, TransportMode.NO_ROOT))
        assertNull(EngineLaunchPolicy.startRefusal(UsbState.Opened(dev, 5), TransportMode.NO_ROOT))
        assertEquals(0, EngineLaunchPolicy.sessionForegroundType(28, TransportMode.NO_ROOT))
        assertEquals(
            EngineLaunchPolicy.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            EngineLaunchPolicy.sessionForegroundType(34, TransportMode.NO_ROOT),
        )

        // Root Direct USB does NOT require UsbState.Opened and uses DATA_SYNC on API 29+
        assertNull(EngineLaunchPolicy.startRefusal(UsbState.NoDevice, TransportMode.ROOT_DIRECT))
        assertNull(EngineLaunchPolicy.startRefusal(UsbState.Detached(dev), TransportMode.ROOT_DIRECT))
        assertEquals(0, EngineLaunchPolicy.sessionForegroundType(28, TransportMode.ROOT_DIRECT))
        assertEquals(
            EngineLaunchPolicy.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            EngineLaunchPolicy.sessionForegroundType(34, TransportMode.ROOT_DIRECT),
        )
    }

    @Test fun deviceFilterAllowsDiagOnlyWhenOptedIn() {
        val diag = DeviceInfo("/dev/bus/usb/001/005", UsbIds.VENDOR_SPRD, UsbIds.PRODUCT_DIAG)
        assertTrue(diag.isDiag)
        assertFalse(diag.isBrom)
        assertEquals(Selection.Unsupported(diag), DeviceFilter.select(listOf(diag)))
        assertEquals(Selection.One(diag), DeviceFilter.select(listOf(diag), allowDiag = true))
        assertFalse(DeviceFilter.matches(UsbIds.VENDOR_SPRD, UsbIds.PRODUCT_DIAG))
        assertTrue(DeviceFilter.matches(UsbIds.VENDOR_SPRD, UsbIds.PRODUCT_DIAG, allowDiag = true))
    }

    @Test fun rootControllerParsesUsbScanOutput() {
        val sample = """
            # usb-scan header
            bus=002 dev=007 vid=1782 pid=4d03 speed=high mfg=Spreadtrum prod=SPRD U2S Diag
            bus=1 dev=4 vid=1782 pid=4d00 speed=full prod="SPRD BROM"
            bus=1 dev=1 vid=1d6b pid=0002 speed=high prod=Linux xHCI
            malformed line without keys
        """.trimIndent()

        val parsed = RootController.parseUsbScanOutput(sample)
        assertEquals(3, parsed.size)
        // Sorted by (bus, dev)
        assertEquals("1d6b:0002", parsed[0].vidPid)
        assertFalse(parsed[0].isSprd)

        assertEquals("1782:4d00", parsed[1].vidPid)
        assertTrue(parsed[1].isSprd)
        assertTrue(parsed[1].isBrom)
        assertFalse(parsed[1].isDiag)
        assertEquals("SPRD BROM", parsed[1].product)

        assertEquals("1782:4d03", parsed[2].vidPid)
        assertTrue(parsed[2].isSprd)
        assertTrue(parsed[2].isDiag)
        assertFalse(parsed[2].isBrom)
        assertEquals("SPRD U2S Diag", parsed[2].product)
    }

    @Test fun sessionViewComputesEtaAndActiveSlot() {
        val e0 = EngineEvent.parse("""{"ev":"preflight","op":"dump","files":3,"need":100,"headroom":10,"avail":500,"slot":"b","table_verified":true,"ok":true}""")!!
        val e1 = EngineEvent.parse("""{"ev":"progress","op":"read","name":"super","done":10000000,"total":200000000}""")!!
        val e2 = EngineEvent.parse("""{"ev":"progress","op":"read","name":"super","done":20000000,"total":200000000}""")!!

        var v = SessionView().reduce(e0, nowMs = 1_000L)
        assertEquals("b", v.activeSlot)

        v = v.reduce(e1, nowMs = 1_000L)
        assertNull(v.progressState!!.etaSec)

        // 10 MB in 1000 ms => 10.0 MB/s; 180 MB remaining => ~18s
        v = v.reduce(e2, nowMs = 2_000L)
        assertEquals(18L, v.progressState!!.etaSec)
        assertTrue("summary includes ~18s: ${v.progress}", v.progress!!.contains("· ~18s"))

        assertEquals("18s", formatEta(18L))
        assertEquals("2m 05s", formatEta(125L))
        assertEquals("1h 01m", formatEta(3660L))
    }

    @Test fun dumpRepoDetectsActiveSlotAndVerifiesMiscBackups() {
        val dumpDir = tmp.newFolder("20261218-120000")
        val meta = File(dumpDir, "meta").apply { mkdirs() }
        File(meta, "dump-manifest.txt").writeText("slot a\nplan 2 1024\n")
        assertEquals("a", DumpRepo.detectActiveSlot(dumpDir))

        val good = File(meta, "misc-before-20261218-120000.img").apply { writeBytes(ByteArray(4096) { 0x5a }) }
        val tampered = File(meta, "misc-before-20261218-115500.img").apply { writeBytes(ByteArray(4096) { 0x11 }) }
        File(meta, "SHA256SUMS").writeText(
            "${Exporter.sha256(good)}  meta/${good.name}\n" +
                "${"0".repeat(64)}  meta/${tampered.name}\n",
        )
        val backups = DumpRepo.scanMiscBackups(dumpDir)
        assertEquals(2, backups.size)
        assertEquals(good.name, backups[0].name)
        assertTrue(backups[0].verified)
        assertEquals(tampered.name, backups[1].name)
        assertFalse(backups[1].verified)
    }

    @Test fun engineControllerBatchesProgressAndFlushesCriticalEventsImmediately() {
        val clock = AtomicLong(1_000L)
        val ctl = EngineController(coalesceWindowMs = 65L, clockMs = clock::get)

        ctl.started(listOf("--timeout", "3000", "ping"))
        // Burst of progress events within 10ms (after started emitted at t=1000)
        clock.set(1_005L)
        ctl.event(EngineEvent.parse("""{"ev":"progress","op":"read","name":"boot_a","done":1024,"total":4096}""")!!)
        clock.set(1_010L)
        ctl.event(EngineEvent.parse("""{"ev":"progress","op":"read","name":"boot_a","done":2048,"total":4096}""")!!)

        // Coalesced: state not yet updated within 65ms window
        assertNull(ctl.state.value.view.progressState)

        // Critical event (`stage`) flushes immediately, including all buffered progress!
        clock.set(1_015L)
        ctl.event(EngineEvent.parse("""{"ev":"stage","stage":"fdl2"}""")!!)
        assertEquals("fdl2", ctl.state.value.view.stage)
        assertEquals(2048L, ctl.state.value.view.progressState?.done)
        assertEquals(3, ctl.state.value.events.size)

        // Coalesced log flushes immediately on exited()
        clock.set(1_020L)
        ctl.log("buffered line")
        assertFalse(ctl.state.value.log.any { it.contains("buffered line") })
        ctl.exited(0)
        assertTrue(ctl.state.value.log.any { it.contains("buffered line") })
        assertEquals(0, ctl.state.value.lastRc)
    }

    @Test fun rootControllerHelpersHandleMountMasterAndProviderSpecificHints() {
        assertEquals(listOf("su", "--mount-master", "-c", "id -u"), RootController.suArgv(true, "id -u"))
        assertEquals(listOf("su", "-c", "id -u"), RootController.suArgv(false, "id -u"))

        assertTrue(RootController.isPermissionDeniedError("Permission denied", 1))
        assertTrue(RootController.isPermissionDeniedError("request rejected by policy", 1))
        assertTrue(RootController.isPermissionDeniedError("", 13))
        assertFalse(RootController.isPermissionDeniedError("unknown option --mount-master", 1))
        assertFalse(RootController.isPermissionDeniedError("usage: su [-c cmd]", 2))

        val pkg = "io.github.seuj09.spdhost"
        val magiskHint = RootController.formatRootDeniedHint(
            provider = "31.1:MAGISKSU",
            stderr = "Permission denied",
            exitCode = 13,
            timedOut = false,
            error = null,
            packageName = pkg,
        )
        assertTrue(magiskHint.contains("31.1:MAGISKSU"))
        assertTrue(magiskHint.contains("Magisk"))
        assertTrue(magiskHint.contains(pkg))
        assertTrue(magiskHint.contains("DenyList"))

        val ksuHint = RootController.formatRootDeniedHint(
            provider = "KernelSU 1.0",
            stderr = "denied",
            exitCode = 1,
            timedOut = false,
            error = null,
            packageName = pkg,
        )
        assertTrue(ksuHint.contains("KernelSU"))
        assertTrue(ksuHint.contains(pkg))

        val apatchHint = RootController.formatRootDeniedHint(
            provider = "APatch",
            stderr = "denied",
            exitCode = 1,
            timedOut = false,
            error = null,
            packageName = pkg,
        )
        assertTrue(apatchHint.contains("APatch"))
        assertTrue(apatchHint.contains(pkg))

        val timeoutHint = RootController.formatRootDeniedHint(
            provider = null,
            stderr = "",
            exitCode = null,
            timedOut = true,
            error = null,
            packageName = pkg,
        )
        assertTrue(timeoutHint.contains("timed out"))
        assertTrue(timeoutHint.contains(pkg))

        val genericHint = RootController.formatRootDeniedHint(
            provider = null,
            stderr = "not allowed",
            exitCode = 1,
            timedOut = false,
            error = null,
            packageName = pkg,
        )
        assertTrue(genericHint.contains("not allowed"))
        assertTrue(genericHint.contains(pkg))

        val execErrHint = RootController.formatRootDeniedHint(
            provider = null,
            stderr = "",
            exitCode = null,
            timedOut = false,
            error = "Cannot run program \"su\"",
            packageName = pkg,
        )
        assertTrue(execErrHint.contains("su not available"))
    }

    @Test fun userMessagesSummarizesUsbIoBusyAndRootDeniedErrors() {
        val ioMsg = UserMessages.sessionSummary(
            rc = 1,
            stopped = false,
            logTail = listOf("err: libusb_wrap_sys_device(7): LIBUSB_ERROR_IO"),
        )
        assertTrue(ioMsg.contains("USB handle expired"))

        val busyMsg = UserMessages.sessionSummary(
            rc = 1,
            stopped = false,
            logTail = listOf("err: claim interface 0: LIBUSB_ERROR_BUSY"),
        )
        assertTrue(busyMsg.contains("busy"))

        val rootMsg = UserMessages.sessionSummary(
            rc = 1,
            stopped = false,
            logTail = listOf("Root denied: Permission denied"),
        )
        assertTrue(rootMsg.contains("Root access was denied"))
    }
}
