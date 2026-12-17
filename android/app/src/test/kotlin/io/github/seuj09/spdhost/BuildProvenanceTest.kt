// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildProvenanceTest {
    @Test fun officialReleaseCertAndPackageIdIsOfficial() {
        val info = BuildProvenance.classify(
            isDebug = false,
            packageId = BuildProvenance.OFFICIAL_PACKAGE_ID,
            signerSha256 = BuildProvenance.OFFICIAL_SIGNER_SHA256.lowercase(),
        )
        assertEquals(BuildTrust.OFFICIAL, info.trust)
        assertEquals(BuildProvenance.OFFICIAL_SIGNER_SHA256, info.signerSha256)
    }

    @Test fun debugBuildIsClassifiedAsDebug() {
        val info = BuildProvenance.classify(
            isDebug = true,
            packageId = "${BuildProvenance.OFFICIAL_PACKAGE_ID}.debug",
            signerSha256 = "AA:BB:CC",
        )
        assertEquals(BuildTrust.DEBUG, info.trust)
    }

    @Test fun resignedReleaseApkIsUnofficial() {
        val info = BuildProvenance.classify(
            isDebug = false,
            packageId = BuildProvenance.OFFICIAL_PACKAGE_ID,
            signerSha256 = "00:11:22:33:44:55",
        )
        assertEquals(BuildTrust.UNOFFICIAL, info.trust)
    }

    @Test fun repackagedApplicationIdIsUnofficial() {
        val info = BuildProvenance.classify(
            isDebug = false,
            packageId = "com.clone.fakeflasher",
            signerSha256 = BuildProvenance.OFFICIAL_SIGNER_SHA256,
        )
        assertEquals(BuildTrust.UNOFFICIAL, info.trust)
    }

    @Test fun missingSignerInReleaseIsUnofficial() {
        val info = BuildProvenance.classify(
            isDebug = false,
            packageId = BuildProvenance.OFFICIAL_PACKAGE_ID,
            signerSha256 = null,
        )
        assertEquals(BuildTrust.UNOFFICIAL, info.trust)
    }

    @Test fun formatSha256FormatsColonSeparatedUppercaseHex() {
        val formatted = BuildProvenance.formatSha256(byteArrayOf(0x00, 0x0A, 0x60, 0xFF.toByte()))
        assertEquals("00:0A:60:FF", formatted)
    }
}
