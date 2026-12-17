// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 Seuj09 — https://github.com/Seuj09/Spd_dump_termux
package io.github.seuj09.spdhost

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

enum class BuildTrust {
    OFFICIAL,
    DEBUG,
    UNOFFICIAL,
}

data class ProvenanceInfo(
    val trust: BuildTrust,
    val signerSha256: String?,
    val packageId: String,
    val summary: String,
)

/**
 * Non-blocking cryptographic build authenticity check.
 *
 * Compares the running APK's Android signing certificate SHA-256 and package ID
 * against Seuj09's official release certificate. Purely informational: never
 * disables features or blocks open-source forks or contributor debug builds.
 */
object BuildProvenance {
    const val OFFICIAL_PACKAGE_ID = "io.github.seuj09.spdhost"
    const val OFFICIAL_SIGNER_SHA256 =
        "60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE"
    const val OFFICIAL_REPO_URL = "https://github.com/Seuj09/Spd_dump_termux"

    fun inspect(context: Context): ProvenanceInfo {
        val pkg = context.packageName
        val sha = readPrimarySignerSha256(context, pkg)
        return classify(
            isDebug = BuildConfig.DEBUG,
            packageId = pkg,
            signerSha256 = sha,
        )
    }

    internal fun classify(
        isDebug: Boolean,
        packageId: String,
        signerSha256: String?,
    ): ProvenanceInfo {
        val normalized = signerSha256?.trim()?.uppercase()
        return when {
            isDebug -> ProvenanceInfo(
                trust = BuildTrust.DEBUG,
                signerSha256 = normalized,
                packageId = packageId,
                summary = "Local debug build",
            )
            packageId == OFFICIAL_PACKAGE_ID && normalized == OFFICIAL_SIGNER_SHA256 -> ProvenanceInfo(
                trust = BuildTrust.OFFICIAL,
                signerSha256 = normalized,
                packageId = packageId,
                summary = "Official Seuj09 signed release",
            )
            else -> ProvenanceInfo(
                trust = BuildTrust.UNOFFICIAL,
                signerSha256 = normalized,
                packageId = packageId,
                summary = "Unofficial or re-signed build (not signed by Seuj09)",
            )
        }
    }

    internal fun formatSha256(bytes: ByteArray): String =
        bytes.joinToString(":") { b -> "%02X".format(b.toInt() and 0xFF) }

    internal fun sha256OfCert(certBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
        return formatSha256(digest)
    }

    private fun readPrimarySignerSha256(context: Context, packageName: String): String? {
        return runCatching {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = getPackageInfoCompat(pm, packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return null
                val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                signers?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            certBytes?.let(::sha256OfCert)
        }.getOrNull()
    }

    private fun getPackageInfoCompat(pm: PackageManager, packageName: String, flags: Int): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, flags)
        }
    }
}
