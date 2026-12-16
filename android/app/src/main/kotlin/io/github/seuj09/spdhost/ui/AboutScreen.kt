package io.github.seuj09.spdhost.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.formatBytes

private const val REPO_URL = "https://github.com/Seuj09/Spd_dump_termux"
private const val RELEASES_URL = "https://github.com/Seuj09/Spd_dump_termux/releases"

@Composable
fun AboutScreen(
    core: CoreProbe?,
    onRetryCore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val sem = LocalSpdhostColors.current
    val noticeText = remember {
        runCatching { ctx.assets.open("NOTICE.txt").bufferedReader().use { it.readText() } }
            .getOrElse { "NOTICE.txt missing: ${it.message}" }
    }
    val caps = core?.caps
    val shaMatches = caps?.buildSha != null &&
        BuildConfig.GIT_SHA != "unknown" &&
        caps.buildSha == BuildConfig.GIT_SHA
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

    fun openUrl(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("Spdhost Android App") {
            Text(
                "Rootless Unisoc / Spreadtrum BROM partition backup, inspection, and safety-gated flashing over USB OTG.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Mono(
                buildString {
                    appendLine("App version  ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
                    appendLine("Core CLI     ${caps?.version ?: "unknown"} (protocol ${caps?.protocol ?: "?"})")
                    appendLine("Package      ${BuildConfig.APPLICATION_ID}")
                    appendLine("Device ABI   $abi (API ${Build.VERSION.SDK_INT})")
                    appendLine("APK commit   ${BuildConfig.GIT_SHA.take(12)}")
                    appendLine("Core commit  ${caps?.buildSha?.take(12) ?: "unavailable"}")
                    if (core != null && core.present) {
                        appendLine("Core binary  ${formatBytes(core.sizeBytes)} (${core.elapsedMs} ms)")
                    }
                }.trimEnd()
            )
            Surface(
                color = if (shaMatches) sem.successContainer else sem.warningContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (shaMatches) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (shaMatches) sem.onSuccessContainer else sem.onWarningContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            shaMatches -> "APK & native core commit SHA verified"
                            core == null -> "Probing native core…"
                            !core.present -> "Native core missing for ABI $abi"
                            else -> "Commit SHA could not be matched (${BuildConfig.GIT_SHA.take(7)} vs ${caps?.buildSha?.take(7) ?: "?"})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (shaMatches) sem.onSuccessContainer else sem.onWarningContainer,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { openUrl(REPO_URL) }) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("GitHub")
                }
                OutlinedButton(onClick = { openUrl(RELEASES_URL) }) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Releases")
                }
                OutlinedButton(onClick = onRetryCore) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Re-probe")
                }
            }
        }

        if (caps != null) {
            Section("Core Capabilities (${caps.caps.size})") {
                Mono(caps.caps.sorted().joinToString("  "))
            }
        }

        Section("Open-Source Notices & Licenses") {
            Mono(noticeText)
        }
    }
}
