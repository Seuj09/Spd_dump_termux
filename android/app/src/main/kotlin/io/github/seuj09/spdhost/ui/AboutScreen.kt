package io.github.seuj09.spdhost.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import io.github.seuj09.spdhost.update.GitHubHosts
import io.github.seuj09.spdhost.update.UpdateState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REPO_URL = "https://github.com/Seuj09/Spd_dump_termux"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(
    core: CoreProbe?,
    updates: UpdateState,
    themeMode: ThemeMode,
    liquidGlass: Boolean,
    showChangelogOnStartup: Boolean = true,
    onThemeChange: (ThemeMode) -> Unit,
    onLiquidGlassChange: (Boolean) -> Unit,
    onShowChangelogOnStartupChange: (Boolean) -> Unit = {},
    onRetryCore: () -> Unit,
    onCheckUpdates: () -> Unit,
    onReviewSafety: () -> Unit,
    onOpenChangelog: () -> Unit = {},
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
        // App hero card
        GlassCard(accent = MaterialTheme.colorScheme.primary) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                BrandLogo(size = 56.dp, showGlow = true)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "spdhost",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        GlassPill(accent = MaterialTheme.colorScheme.primary) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Text(
                        text = "Rootless Unisoc / Spreadtrum BROM backup, inspection, and safety-gated flashing over USB OTG.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Core match badge
            GlassBanner(accent = if (shaMatches) sem.success else sem.warning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = if (shaMatches) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (shaMatches) sem.success else sem.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            shaMatches -> "APK & native core verified (matching build)"
                            core == null -> "Checking native flashing core…"
                            !core.present -> "Native flashing core missing for ABI $abi"
                            else -> "Core commit didn't match APK (${BuildConfig.GIT_SHA.take(7)} vs ${caps?.buildSha?.take(7) ?: "?"})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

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

            GlassOutlinedButton(onClick = onRetryCore) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Re-probe")
            }
        }

        // 2x2 Bento quick-link grid
        GlassSectionLabel("Quick links")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoActionTile(
                    title = "Changelog",
                    subtitle = "What's new & release history",
                    icon = Icons.Rounded.History,
                    accent = MaterialTheme.colorScheme.primary,
                    badge = "v${BuildConfig.VERSION_NAME.substringBefore('-')}",
                    onClick = onOpenChangelog,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                BentoActionTile(
                    title = "Quick Guide",
                    subtitle = "BROM steps & safety primer",
                    icon = Icons.Rounded.Security,
                    accent = sem.info,
                    onClick = onReviewSafety,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoActionTile(
                    title = "GitHub",
                    subtitle = "Source code & issues",
                    icon = Icons.Rounded.Code,
                    accent = sem.success,
                    onClick = { openUrl(REPO_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                BentoActionTile(
                    title = "Releases",
                    subtitle = "Signed APKs & FDL packs",
                    icon = Icons.Rounded.OpenInNew,
                    accent = sem.warning,
                    onClick = { openUrl(GitHubHosts.RELEASES_WEB_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // App & FDL Updates
        GlassSectionLabel("Updates")
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.SystemUpdate,
                        accent = if (updates.hasAppUpdate) sem.success else MaterialTheme.colorScheme.primary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "App & FDL Updates",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "GitHub release check",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                GlassPill(accent = if (updates.isOnline) sem.success else null) {
                    Text(
                        text = if (updates.isOnline) "Online" else "Offline",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (updates.isOnline) sem.success else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            GlassReveal(visible = updates.checking) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            val rel = updates.latest
            val statusMsg = when {
                updates.checking -> "Checking GitHub for updates…"
                updates.error != null -> updates.error
                rel == null && !updates.isOnline -> "You're offline — connect to the internet to check for updates."
                rel == null -> "Tap below to check for updates."
                updates.hasAppUpdate -> "Update available: App v${rel.latestAppVersion} (${rel.tagName})"
                else -> "You're up to date (App v${rel.latestAppVersion ?: BuildConfig.VERSION_NAME.substringBefore('-')})"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (updates.isOnline) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = when {
                        updates.error != null -> sem.danger
                        updates.hasAppUpdate -> sem.success
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    statusMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (updates.hasAppUpdate) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        updates.error != null -> sem.danger
                        updates.hasAppUpdate -> sem.success
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            if (updates.lastCheckedMs > 0L) {
                val ts = remember(updates.lastCheckedMs) {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(updates.lastCheckedMs))
                }
                Text(
                    "Last checked: $ts",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (updates.hasAppUpdate && rel != null) {
                    GlassButton(onClick = { openUrl(rel.htmlUrl) }) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Download v${rel.latestAppVersion}", fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassOutlinedButton(onClick = onCheckUpdates, enabled = !updates.checking) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Check for updates")
                }
            }
        }

        // Grouped Appearance & Startup settings
        GlassSectionLabel("Appearance & startup")
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Palette,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Appearance & Startup",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                GlassPill {
                    Text(
                        text = themeMode.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Theme",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { m ->
                        GlassChip(
                            selected = themeMode == m,
                            onClick = { onThemeChange(m) },
                            label = m.label,
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Liquid glass & blur", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Frosted controls, floating bars, and live backdrop blur (turn off for pure flat AMOLED)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = liquidGlass, onCheckedChange = onLiquidGlassChange)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Show changelog on startup", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Display What's New when opening the app (turn off to hide automatically)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = showChangelogOnStartup, onCheckedChange = onShowChangelogOnStartupChange)
            }
        }

        // Core Capabilities
        if (caps != null) {
            GlassSectionLabel("Diagnostics")
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        GlassIconTile(
                            icon = Icons.Rounded.Memory,
                            accent = sem.info,
                        )
                        Text(
                            text = "Core Capabilities",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    GlassPill(accent = sem.info) {
                        Text(
                            text = "${caps.caps.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = sem.info,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Mono(caps.caps.sorted().joinToString("  "))
            }
        }

        // Notices
        GlassSectionLabel("Legal")
        GlassCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassIconTile(
                    icon = Icons.Rounded.Description,
                    accent = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = "Open-Source Notices & Licenses",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Mono(noticeText)
        }
    }
}
