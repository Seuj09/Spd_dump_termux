package io.github.seuj09.spdhost.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class PlanParserTest {
    private val nonce = "0123456789abcdef0123456789abcdef"
    private val tableSha = "a".repeat(64)
    private val imgSha = "b".repeat(64)
    private val dataSha = "c".repeat(64)
    private val ldrSha = "d".repeat(64)

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun makePlan(
        bodyExtra: String,
        gate: String = "yes",
        issuedAt: Long = 1_700_000_000L,
        expiresAt: Long = 1_700_000_600L,
    ): String {
        val body = buildString {
            appendLine("spdhost-plan 1")
            appendLine("build_sha=0123456789abcdef0123456789abcdef01234567")
            appendLine("build_dirty=0")
            appendLine("protocol=1")
            appendLine("nonce=$nonce")
            appendLine("issued-at=$issuedAt")
            appendLine("expires-at=$expiresAt")
            appendLine("opt step=default")
            appendLine("opt spd-dump-slot=0")
            appendLine("opt keep-going=0")
            appendLine("opt part-xml=/D/meta")
            appendLine("env SPDHOST_FRP_PART=%00")
            appendLine("env SPDHOST_NO_KEEP_CHARGE=%00")
            appendLine("target chip=ums9230 exec=0x65015f08:$ldrSha loader1=0x65000800:$ldrSha loader2=0x9efffe00:$ldrSha")
            appendLine("table-sha256=$tableSha")
            appendLine("argc=3")
            appendLine("arg 0 parts")
            appendLine("arg 1 /D/meta/partition_list.txt")
            appendLine("arg 2 reset")
            append(bodyExtra)
            appendLine("gate=$gate")
            appendLine("end")
        }
        return body + "plan-sha256=${sha256(body)}\n"
    }

    @Test fun parsesWritePartPlanAndVerifiesSha() {
        val raw = makePlan(
            bodyExtra =
                "image arg=4 path=/stage/my%20boot_a.img size=67108864 sha256=$imgSha\n" +
                "step 1 argi=2 class=yes op=write-part part=boot_a slot=a offset=0 size=67108864 data-sha256=- verb=write\n",
            gate = "yes",
        )
        val p = PlanParser.parse(raw)
        assertEquals(nonce, p.nonce)
        assertEquals("ums9230", p.chip)
        assertEquals(tableSha, p.tableSha256)
        assertEquals("yes", p.gate)
        assertFalse(p.isDangerous)
        assertEquals(1, p.images.size)
        assertEquals("/stage/my boot_a.img", p.images[0].label)
        assertEquals(67_108_864L, p.images[0].sizeBytes)
        assertEquals(imgSha, p.images[0].sha256)
        assertEquals(1, p.steps.size)
        assertEquals("write-part", p.steps[0].op)
        assertEquals("boot_a", p.steps[0].part)
        assertEquals("a", p.steps[0].slot)
        assertNull(p.steps[0].dataSha256)
        assertFalse(p.isExpired(1_700_000_599L))
        assertTrue(p.isExpired(1_700_000_601L))
        assertEquals(100L, p.remainingSeconds(1_700_000_500L))
    }

    @Test fun parsesDangerousVerityAndDirImages() {
        val raw = makePlan(
            bodyExtra =
                "dir arg=3 path=/D images=1\n" +
                "image arg=3 file=boot_a.img size=4096 sha256=$imgSha\n" +
                "step 1 argi=2 class=dangerous op=verity-disable part=vbmeta%2A slot=active offset=0x7b size=1 data-sha256=$dataSha verb=disable%20verity\n",
            gate = "dangerous",
        )
        val p = PlanParser.parse(raw)
        assertTrue(p.isDangerous)
        assertEquals("dangerous", p.gate)
        assertEquals(1, p.images.size)
        assertTrue(p.images[0].isDirEntry)
        assertEquals("boot_a.img", p.images[0].label)
        assertEquals("vbmeta*", p.steps[0].part)
        assertEquals("disable verity", p.steps[0].verb)
        assertEquals(dataSha, p.steps[0].dataSha256)
    }

    @Test fun unquoteMatchesSpdPlanQ() {
        assertNull(PlanParser.unquote("%00"))
        assertEquals("", PlanParser.unquote("''"))
        assertEquals("/a/b c/é", PlanParser.unquote("/a/b%20c/%C3%A9"))
        assertThrows(PlanParser.BadPlan::class.java) { PlanParser.unquote("bad%2") }
        assertThrows(PlanParser.BadPlan::class.java) { PlanParser.unquote("bad%ZZ") }
    }

    @Test fun rejectsTamperedOrMalformedPlan() {
        val good = makePlan("step 1 argi=2 class=yes op=write-part part=boot_a slot=a offset=0 size=4 data-sha256=- verb=write\n")
        assertThrows(PlanParser.BadPlan::class.java) { PlanParser.parse(good.replace("boot_a", "boot_b")) }
        assertThrows(PlanParser.BadPlan::class.java) { PlanParser.parse("spdhost-plan 2\nend\nplan-sha256=$tableSha\n") }
        assertThrows(PlanParser.BadPlan::class.java) { PlanParser.parse(makePlan("")) } // no steps
        assertThrows(PlanParser.BadPlan::class.java) {
            PlanParser.parse(makePlan("step 1 argi=2 class=yes op=write-part part=boot_a slot=a offset=0 size=4 data-sha256=- verb=write\n",
                issuedAt = 200L, expiresAt = 100L))
        }
    }
}
