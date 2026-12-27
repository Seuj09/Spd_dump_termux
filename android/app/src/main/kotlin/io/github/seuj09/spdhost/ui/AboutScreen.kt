package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.BuildConfig
import io.github.seuj09.spdhost.BuildProvenance
import io.github.seuj09.spdhost.BuildTrust
import io.github.seuj09.spdhost.engine.CoreProbe
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.update.GitHubHosts
import io.github.seuj09.spdhost.update.UpdateState
import io.github.seuj09.spdhost.usb.RootProbeState
import io.github.seuj09.spdhost.usb.RootStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REPO_URL = "https://github.com/Seuj09/Spd_dump_termux"

/**
 * Settings tab: Appearance Studio launcher, Updates, Startup toggle,
 * Quick Links (2x2 Bento), and collapsible Build Info / Capabilities / Licenses.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(
    core: CoreProbe?,
    updates: UpdateState,
    appearance: UiAppearance,
    rootStatus: RootStatus? = null,
    showChangelogOnStartup: Boolean = true,
    onOpenAppearanceStudio: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onShowChangelogOnStartupChange: (Boolean) -> Unit = {},
    onRetryCore: () -> Unit,
    onCheckUpdates: () -> Unit,
    onReviewSafety: () -> Unit,
    onOpenChangelog: () -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val dividerColor = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        exp.surfaceBorder
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    var showBuildInfo by rememberSaveable { mutableStateOf(false) }
    var showCapabilities by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    val noticeText = remember {
        runCatching { ctx.assets.open("NOTICE.txt").bufferedReader().use { it.readText() } }
            .getOrElse { "NOTICE.txt missing: ${it.message}" }
    }
    val provenance = remember(ctx) { BuildProvenance.inspect(ctx) }
    val caps = core?.caps
    val shaMatches = caps?.buildSha != null &&
        BuildConfig.GIT_SHA != "unknown" &&
        caps.buildSha == BuildConfig.GIT_SHA
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

    val accentLabel = when (appearance.accentMode) {
        AccentMode.PRESET -> appearance.accentPreset.label
        AccentMode.CUSTOM_HEX -> appearance.customAccentHex
        AccentMode.MATERIAL_YOU -> "Wallpaper"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(density.sectionGap),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // 1. Live-preview Appearance Studio Hero Tile
        GlassCard(
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(shapes.card)
                .clickable(role = Role.Button, onClick = onOpenAppearanceStudio),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Palette,
                        accent = MaterialTheme.colorScheme.primary,
                        size = 42.dp,
                        iconSize = 22.dp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Appearance Studio",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${appearance.summaryText()} · $accentLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Open Appearance Studio",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            // Compact live swatch & spec preview strip
            Surface(
                color = if (style == UiStyle.MINIMAL_OBSIDIAN) exp.canvas else MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = shapes.inner,
                border = if (style == UiStyle.MINIMAL_OBSIDIAN) BorderStroke(1.dp, exp.surfaceBorder) else null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            text = accentLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "Expressive & Minimal Obsidian styles",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = appearance.density.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Motion ${appearance.motionPreset.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 1b. Expert Diagnostics Tile
        val rootBadge = when (rootStatus?.state) {
            RootProbeState.AVAILABLE -> rootStatus.suProvider?.let { "Root: $it" } ?: "Root ready"
            RootProbeState.PROBING -> "Probing…"
            RootProbeState.UNAVAILABLE -> "No root"
            else -> null
        }
        GlassCard(
            accent = sem.info,
            modifier = Modifier
                .clip(shapes.card)
                .clickable(role = Role.Button, onClick = onOpenDiagnostics),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassIconTile(
                        icon = Icons.Rounded.Build,
                        accent = sem.info,
                        size = 42.dp,
                        iconSize = 22.dp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Expert Diagnostics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (rootBadge != null) {
                                GlassPill(
                                    accent = if (rootStatus?.state == RootProbeState.AVAILABLE) sem.success else sem.warning,
                                ) {
                                    Text(
                                        text = rootBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (rootStatus?.state == RootProbeState.AVAILABLE) sem.success else sem.warning,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Root su/SELinux health · /dev/bus/usb · NAND & Diag probes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Open Expert Diagnostics",
                    tint = sem.info,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 2. Updates (single deduplicated connectivity indicator)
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
                    Text(
                        text = "Updates",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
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
                updates.checking -> "Checking GitHub Releases…"
                updates.error != null -> updates.error
                rel == null && !updates.isOnline -> "Connect to the internet to check for app or FDL updates."
                rel == null -> "Tap below to check GitHub Releases."
                updates.hasAppUpdate -> "Update available: v${rel.latestAppVersion} (${rel.tagName})"
                else -> "Up to date (v${rel.latestAppVersion ?: BuildConfig.VERSION_NAME.substringBefore('-')})"
            }
            Text(
                text = statusMsg,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (updates.hasAppUpdate) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    updates.error != null -> sem.danger
                    updates.hasAppUpdate -> sem.success
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            if (updates.lastCheckedMs > 0L) {
                val ts = remember(updates.lastCheckedMs) {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(updates.lastCheckedMs))
                }
                Text(
                    "Last checked $ts",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (updates.hasAppUpdate && rel != null) {
                    GlassButton(onClick = { onOpenUrl(rel.htmlUrl) }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Download v${rel.latestAppVersion}", fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassOutlinedButton(onClick = onCheckUpdates, enabled = !updates.checking) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Check now")
                }
            }
        }

        // 3. Startup
        GlassCard {
            GlassSwitchRow(
                title = "Show changelog on startup",
                subtitle = "Open What's New when launching the app",
                checked = showChangelogOnStartup,
                onCheckedChange = onShowChangelogOnStartupChange,
            )
        }

        // 4. Quick Links (2x2 Bento)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoActionTile(
                    title = "Changelog",
                    subtitle = "Release history",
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
                    subtitle = "BROM steps & safety",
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
                    subtitle = "Source & issues",
                    icon = Icons.Rounded.Code,
                    accent = sem.success,
                    onClick = { onOpenUrl(REPO_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                BentoActionTile(
                    title = "Releases",
                    subtitle = "APKs & FDL packs",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    accent = sem.warning,
                    onClick = { onOpenUrl(GitHubHosts.RELEASES_WEB_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // 5. About & Collapsible Diagnostics (Build Info / Core Capabilities / Licenses)
        GlassCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                BrandLogo(size = 44.dp, showGlow = false)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "spdhost",
                            style = MaterialTheme.typography.titleLarge,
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
                        text = "Unified No-Root & Root Direct USB Unisoc BROM tool",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val trustAccent = when (provenance.trust) {
                BuildTrust.OFFICIAL -> sem.success
                BuildTrust.DEBUG -> sem.info
                BuildTrust.UNOFFICIAL -> sem.warning
            }
            GlassBanner(accent = trustAccent) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = when (provenance.trust) {
                            BuildTrust.OFFICIAL -> Icons.Rounded.Security
                            BuildTrust.DEBUG -> Icons.Rounded.Code
                            BuildTrust.UNOFFICIAL -> Icons.Rounded.Warning
                        },
                        contentDescription = null,
                        tint = trustAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = provenance.summary,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (provenance.trust == BuildTrust.UNOFFICIAL) {
                            Text(
                                text = "Verify official releases at github.com/Seuj09/Spd_dump_termux",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (provenance.trust == BuildTrust.UNOFFICIAL) {
                        GlassOutlinedButton(onClick = { onOpenUrl(GitHubHosts.RELEASES_WEB_URL) }) {
                            Text("Verify")
                        }
                    }
                }
            }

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
                            else -> "Core commit differs from APK (${BuildConfig.GIT_SHA.take(7)} vs ${caps?.buildSha?.take(7) ?: "?"})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            HorizontalDivider(color = dividerColor)

            // Collapsible Build Info
            CollapsibleRow(
                title = "Build info",
                subtitle = "$abi · API ${Build.VERSION.SDK_INT}",
                icon = Icons.Rounded.Memory,
                expanded = showBuildInfo,
                onToggle = { showBuildInfo = !showBuildInfo },
            )
            GlassReveal(visible = showBuildInfo) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Mono(
                        buildString {
                            appendLine("App version  ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
                            appendLine("Author       Seuj09 (${caps?.license ?: "GPL-3.0-or-later"})")
                            appendLine("Authenticity ${provenance.summary}")
                            appendLine("Core CLI     ${caps?.version ?: "unknown"} (protocol ${caps?.protocol ?: "?"})")
                            appendLine("Package      ${BuildConfig.APPLICATION_ID}")
                            appendLine("Device ABI   $abi (API ${Build.VERSION.SDK_INT})")
                            appendLine("APK commit   ${BuildConfig.GIT_SHA.take(12)}")
                            appendLine("Core commit  ${caps?.buildSha?.take(12) ?: "unavailable"}")
                            appendLine("Signer SHA   ${provenance.signerSha256 ?: "unavailable"}")
                            if (core != null && core.present) {
                                appendLine("Core binary  ${formatBytes(core.sizeBytes)} (${core.elapsedMs} ms)")
                            }
                        }.trimEnd()
                    )
                    GlassOutlinedButton(onClick = onRetryCore) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Re-probe core")
                    }
                }
            }

            if (caps != null) {
                HorizontalDivider(color = dividerColor)
                CollapsibleRow(
                    title = "Core capabilities",
                    subtitle = "${caps.caps.size} reported",
                    icon = Icons.Rounded.CheckCircle,
                    expanded = showCapabilities,
                    onToggle = { showCapabilities = !showCapabilities },
                )
                GlassReveal(visible = showCapabilities) {
                    Mono(caps.caps.sorted().joinToString("  "))
                }
            }

            HorizontalDivider(color = dividerColor)

            // Collapsible Open-Source Licenses
            CollapsibleRow(
                title = "Open-source licenses",
                subtitle = "NOTICE.txt",
                icon = Icons.Rounded.Description,
                expanded = showLicenses,
                onToggle = { showLicenses = !showLicenses },
            )
            GlassReveal(visible = showLicenses) {
                Mono(noticeText)
            }
        }
    }
}

@Composable
private fun CollapsibleRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val shapes = LocalGlassShapes.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shapes.inner)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
