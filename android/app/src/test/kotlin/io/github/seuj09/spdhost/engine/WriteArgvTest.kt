package io.github.seuj09.spdhost.engine

import io.github.seuj09.spdhost.dump.PartRow
import io.github.seuj09.spdhost.dump.PartsTable
import io.github.seuj09.spdhost.loader.LoaderPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WriteArgvTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root = "/data/user/0/x/files/loaders"
    private val dir = "/storage/emulated/0/Android/data/x/files/dumps/20261215-100000"
    private val sha = "a1b2c3d4".repeat(8)
    private val ix = LoaderPack.parseIndex(File("../../no-root/fdl/index").readText())
    private val pair = ix.pairs.first { it.id == "ums9230/infinix" }
    private val l = SessionArgs.loaders(root, ix, pair)

    private val abTable = PartsTable(
        shift = 10,
        verified = true,
        rows = listOf(
            PartRow(1, "boot_a", 65536, 64L shl 20),
            PartRow(2, "boot_b", 65536, 64L shl 20),
            PartRow(3, "vbmeta_a", 64, 64L shl 10),
            PartRow(4, "vbmeta_b", 64, 64L shl 10),
            PartRow(5, "misc", 1024, 1L shl 20),
            PartRow(6, "frp", 512, 512L shl 10),
            PartRow(7, "persist", 2048, 2L shl 20),
        ),
    )

    @Test fun allSevenPlannedWriteVerbsPassPlanAndConfirmPlan() {
        val templates = listOf(
            SessionArgs.writePart(l, dir, "boot_a", "/data/x/write-stage/boot_a.img", SessionArgs.Ending.RESET, abTable),
            SessionArgs.writeParts(l, dir, dir, SessionArgs.WriteSlotMode.AUTO, SessionArgs.Ending.RESET),
            SessionArgs.writeParts(l, dir, dir, SessionArgs.WriteSlotMode.FORCE_A, SessionArgs.Ending.POWER_OFF),
            SessionArgs.writeParts(l, dir, dir, SessionArgs.WriteSlotMode.FORCE_B, SessionArgs.Ending.RESET),
            SessionArgs.miscReboot(l, dir, SessionArgs.RebootTarget.RECOVERY),
            SessionArgs.miscReboot(l, dir, SessionArgs.RebootTarget.FASTBOOT),
            SessionArgs.setActive(l, dir, SessionArgs.Slot.A, SessionArgs.Ending.POWER_OFF, bcb = null),
            SessionArgs.setActive(l, dir, SessionArgs.Slot.B, ending = null, bcb = SessionArgs.RebootTarget.FASTBOOT),
            SessionArgs.verity(l, dir, "$dir/meta", enable = false, ending = SessionArgs.Ending.RESET),
            SessionArgs.verity(l, dir, "$dir/meta", enable = true, ending = SessionArgs.Ending.POWER_OFF),
            SessionArgs.frpReset(l, dir, "$dir/meta/frp-before-1.img", SessionArgs.Ending.RESET),
            SessionArgs.repartition(l, dir, "/data/x/write-stage/part.xml", SessionArgs.Ending.POWER_OFF),
        )
        for (tpl in templates) {
            val planArgv = EngineArgv.plan("/lib/libspdhost.so", tpl)
            assertEquals("/lib/libspdhost.so", planArgv[0])
            assertTrue("plan token present", "plan" in planArgv)
            assertFalse("no --confirm-plan in plan argv", "--confirm-plan" in planArgv)
            val execCmds = EngineArgv.withConfirmPlan(tpl, sha)
            val full = EngineArgv.session("/lib/libspdhost.so", "/data/run/s1", "/data/run/e1.jsonl", execCmds)
            assertTrue("--confirm-plan present", "--confirm-plan" in full)
            assertTrue(sha in full)
            assertFalse("never --yes", "--yes" in full)
            assertFalse("never --dangerous", "--dangerous" in full)
        }
    }

    @Test fun writePartBlocksCriticalPartitionsAndUnsuffixedAbPairs() {
        for (blocked in listOf("misc", "splloader", "persist", "frp", "userdata", "userdata_1", "MISC", "misc_a", "frp_b")) {
            assertFalse(blocked, EngineArgv.writePartNameOk(blocked))
            assertThrows(blocked, EngineArgv.Refused::class.java) {
                SessionArgs.writePart(l, dir, blocked, "/data/x/a.img", SessionArgs.Ending.RESET, abTable)
            }
        }
        assertTrue(SessionArgs.isUnsuffixedAbPair("boot", abTable))
        assertFalse(SessionArgs.isUnsuffixedAbPair("boot_a", abTable))
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.writePart(l, dir, "boot", "/data/x/boot.img", SessionArgs.Ending.RESET, abTable)
        }
    }

    @Test fun plannedWriteModeStillRefusesUnsafeVerbsAndMalformedShapes() {
        val prefix = listOf("--timeout", "3000", "--part-xml", "$dir/meta", "--confirm-plan", sha) + l
        val withParts = prefix + listOf("parts", "$dir/meta/partition_list.txt")

        fun bad(cmds: List<String>) = assertThrows(cmds.joinToString(" "), EngineArgv.Refused::class.java) {
            EngineArgv.validate(cmds)
        }

        // Missing parts before write
        bad(prefix + listOf("write-part", "boot_a", "/data/boot.img", "reset"))
        // Only parts, no write
        bad(withParts + listOf("reset"))
        // Forbidden verbs & protected partitions even with --confirm-plan
        bad(withParts + listOf("erase-part", "persist", "reset"))
        bad(withParts + listOf("erase-part", "userdata", "reset"))
        bad(withParts + listOf("erase-part", "splloader", "reset"))
        bad(withParts + listOf("erase-part", "misc", "reset"))
        bad(withParts + listOf("erase-part", "all", "reset"))
        bad(withParts + listOf("danger-erase", "splloader", "reset"))
        bad(withParts + listOf("danger-erase", "persist", "reset"))
        bad(withParts + listOf("write-part-plain", "boot_a", "/data/cboot.bin", "reset"))
        bad(withParts + listOf("write-part", "splloader", "/data/spl.img", "reset"))
        bad(withParts + listOf("w-force", "boot_a", "/data/boot.img", "reset"))
        bad(withParts + listOf("wof", "boot_a", "0", "/data/boot.img", "reset"))
        bad(withParts + listOf("wov", "boot_a", "0", "0x1", "reset"))
        bad(withParts + listOf("reboot-recovery"))
        // Blanket auth flags
        bad(listOf("--yes") + withParts + listOf("write-part", "boot_a", "/data/boot.img"))
        bad(listOf("--dangerous") + withParts + listOf("verity", "0", "$dir/meta"))
        bad(listOf("--confirm-token", sha) + withParts + listOf("ops", "misc-reboot", "recovery", dir))
        // Bad confirm-plan sha
        bad(listOf("--confirm-plan", "ABCD".repeat(16)) + l + listOf("parts", "$dir/meta/p.txt", "write-part", "boot_a", "/data/a.img"))
        // Trailing command after misc-reboot
        bad(withParts + listOf("ops", "misc-reboot", "recovery", dir, "reset"))
        // Conflicting --bcb and --ending power-off
        bad(withParts + listOf("ops", "set-active", "a", dir, "--bcb", "recovery", "--ending", "power-off"))
        // Relative / traversal path
        bad(withParts + listOf("write-part", "boot_a", "/data/../boot.img", "reset"))
    }

    @Test fun extendedDumpPresetsAndMultiPartitionWork() {
        assertEquals(listOf("--preset", "imei", "reset"),
            SessionArgs.dump(l, dir, SessionArgs.Preset.Imei, SessionArgs.Ending.RESET).takeLast(3))
        assertEquals(listOf("--preset", "preset_modem", "reset"),
            SessionArgs.dump(l, dir, SessionArgs.Preset.Modem, SessionArgs.Ending.RESET).takeLast(3))
        assertEquals(listOf("--preset", "preset_resign", "power-off"),
            SessionArgs.dump(l, dir, SessionArgs.Preset.Resign, SessionArgs.Ending.POWER_OFF).takeLast(3))
        assertEquals(listOf("--preset", "boot_a", "--preset", "vbmeta_a", "reset"),
            SessionArgs.dump(l, dir, SessionArgs.Preset.Many(listOf("boot_a", "vbmeta_a")), SessionArgs.Ending.RESET).takeLast(5))
        assertThrows(EngineArgv.Refused::class.java) {
            SessionArgs.dump(l, dir, SessionArgs.Preset.Many(listOf("imei", "boot_a")), SessionArgs.Ending.RESET)
        }
    }

    @Test fun coreEnvApplyPlanEnvValidatesFrpAndSetsStateDir() {
        val st = File(tmp.newFolder("state"), "spdhost-state")
        val env = mutableMapOf("PATH" to "/bin", "SPDHOST_BROM_REACQ" to "1")
        CoreEnv.sanitizeForPlan(env, st, "frp")
        assertTrue(st.isDirectory)
        assertEquals(st.absolutePath, env["SPDHOST_STATE_DIR"])
        assertEquals("frp", env["SPDHOST_FRP_PART"])
        assertFalse("SPDHOST_BROM_REACQ" in env)

        CoreEnv.applyPlanEnv(env, st, "persist")
        assertEquals("persist", env["SPDHOST_FRP_PART"])

        CoreEnv.applyPlanEnv(env, st, null)
        assertFalse("SPDHOST_FRP_PART" in env)

        assertThrows(IllegalArgumentException::class.java) {
            CoreEnv.applyPlanEnv(env, st, "boot_a")
        }
    }

    @Test fun v1SafeEraseWriteFilesAndChipUidWorkAndBlockUnsafePartitions() {
        val chipUid = SessionArgs.chipUid(l, SessionArgs.Ending.RESET)
        assertEquals(listOf("chip-uid", "reset"), chipUid.takeLast(2))

        for (safePart in listOf("cache", "metadata")) {
            val tpl = SessionArgs.eraseSafePart(l, dir, safePart, SessionArgs.Ending.RESET)
            val planArgv = EngineArgv.plan("/lib/libspdhost.so", tpl)
            assertTrue("erase-part" in planArgv)
            assertTrue(safePart in planArgv)
            val confirmed = EngineArgv.withConfirmPlan(tpl, sha)
            EngineArgv.validate(confirmed)
        }
        for (unsafePart in listOf("boot_a", "userdata", "misc", "persist", "frp", "splloader", "system")) {
            assertThrows(unsafePart, EngineArgv.Refused::class.java) {
                SessionArgs.eraseSafePart(l, dir, unsafePart, SessionArgs.Ending.RESET)
            }
        }

        val batchTpl = SessionArgs.writeFiles(l, dir, "/data/x/write-stage/batch", SessionArgs.Ending.POWER_OFF)
        val batchPlan = EngineArgv.plan("/lib/libspdhost.so", batchTpl)
        assertTrue("write-files" in batchPlan)
        EngineArgv.validate(EngineArgv.withConfirmPlan(batchTpl, sha))
    }

    @Test fun v12ParityAndGuidedUnlockCommandsValidateStrictly() {
        // Read-only parity commands
        EngineArgv.validate(SessionArgs.smokeTest(l, dir, SessionArgs.Ending.RESET))
        EngineArgv.validate(SessionArgs.powerControl(l, SessionArgs.Ending.POWER_OFF))
        EngineArgv.validate(SessionArgs.exportPartitionXml(l, dir, "$dir/meta/p.xml", SessionArgs.Ending.RESET))
        EngineArgv.validate(SessionArgs.partSize(l, dir, "boot_a", SessionArgs.Ending.RESET))
        EngineArgv.validate(SessionArgs.readUnlockStatus(l, "/data/x/status.bin"))
        EngineArgv.validate(SessionArgs.unlockBackup(l, dir, "/data/x/splloader.img", "/data/x/work"))
        EngineArgv.validate(SessionArgs.unlockSendLoader("/data/x/work/spl-unlock.bin", "0x65000800"))

        // Single FDL is refused for arbitrary non-unlock filenames
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.validate(listOf("fdl", "/data/x/random.bin", "0x65000800"))
        }

        // Planned-write parity & unlock commands
        val templates = listOf(
            SessionArgs.factoryResetWipe(l, dir),
            SessionArgs.erasePart(l, dir, "boot_a", SessionArgs.Ending.RESET, abTable),
            SessionArgs.unlockEraseSpl(l, dir),
            SessionArgs.unlockFlashCboot(l, dir, "uboot_a", "/data/x/fdl2-cboot.bin"),
            SessionArgs.unlockRestoreBackup(l, dir, "/data/x/splloader.img", "uboot_a", "/data/x/uboot_a.img"),
        )
        for (tpl in templates) {
            val planArgv = EngineArgv.plan("/lib/libspdhost.so", tpl)
            assertTrue("plan" in planArgv)
            val confirmed = EngineArgv.withConfirmPlan(tpl, sha)
            EngineArgv.validate(confirmed)
        }

        // Protected partitions still refused by erasePart
        for (prot in listOf("persist", "persist_a", "splloader", "splloader_bak", "userdata", "misc", "all", "erase_all")) {
            assertThrows(prot, EngineArgv.Refused::class.java) {
                SessionArgs.erasePart(l, dir, prot, SessionArgs.Ending.RESET, abTable)
            }
        }
    }

    @Test fun v14AuditFixesRejectNumericNamesBlockSplloaderBakCapPresetsAndIncludeStep5Stub() {
        // C4: all-digit partition names must be refused everywhere (prevents numeric index bypass in C core).
        for (num in listOf("0", "5", "42")) {
            assertFalse(num, EngineArgv.partNameOk(num))
            assertFalse(num, EngineArgv.writePartNameOk(num))
            assertFalse(num, EngineArgv.erasePartNameOk(num))
            assertThrows(num, EngineArgv.Refused::class.java) { EngineArgv.checkPresets(listOf(num)) }
            assertThrows(num, EngineArgv.Refused::class.java) {
                SessionArgs.partSize(l, dir, num, SessionArgs.Ending.RESET)
            }
            assertThrows(num, EngineArgv.Refused::class.java) {
                SessionArgs.writePart(l, dir, num, "/data/x/a.img", SessionArgs.Ending.RESET, abTable)
            }
        }
        // C4: splloader_bak blocked from direct write-part
        for (bak in listOf("splloader_bak", "SPLLOADER_BAK", "splloader_bak_a")) {
            assertFalse(bak, EngineArgv.writePartNameOk(bak))
            assertThrows(bak, EngineArgv.Refused::class.java) {
                SessionArgs.writePart(l, dir, bak, "/data/x/a.img", SessionArgs.Ending.RESET, abTable)
            }
        }

        // E1: checkPresets enforces SPD_OPS_MAX_PRESETS = 16
        val sixteen = (1..16).map { "part_$it" }
        EngineArgv.checkPresets(sixteen)
        assertThrows(EngineArgv.Refused::class.java) {
            EngineArgv.checkPresets((1..17).map { "part_$it" })
        }

        // C2: unlockSendLoader prepends exec_addr / exec_addr2 and keep_charge 0 when requested
        val withStub = SessionArgs.unlockSendLoader(
            splUnlockPath = "/data/x/work/spl-unlock.bin",
            fdl1Addr = "0x65000800",
            execAddr = "0x65015f08",
            execStubPath = "/data/x/stub.bin",
            options = SessionOptions(keepCharge = false, execAddr2 = true),
        )
        assertEquals(
            listOf(
                "--timeout", "3000",
                "keep_charge", "0",
                "exec_addr2", "0x65015f08", "/data/x/stub.bin",
                "fdl", "/data/x/work/spl-unlock.bin", "0x65000800",
            ),
            withStub,
        )
        val noStub = SessionArgs.unlockSendLoader(
            splUnlockPath = "/data/x/work/spl-unlock.bin",
            fdl1Addr = "0x65000800",
            execAddr = "0x65015f08",
            execStubPath = "/data/x/stub.bin",
            options = SessionOptions(hexMode = HexMode.NONE),
        )
        assertFalse("exec_addr" in noStub)
        assertFalse("exec_addr2" in noStub)
    }
}
