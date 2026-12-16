package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.BuildConfig

private data class SafetyRule(val title: String, val detail: String)

private val SAFETY_RULES = listOf(
    SafetyRule(
        "Match loaders to your exact SoC",
        "Flashing with wrong FDL1/FDL2 binaries or mismatched partition images can hard-brick the device.",
    ),
    SafetyRule(
        "Always back up before flashing",
        "Run All Lite + IMEI/NV dumps and export them off-device before writing or erasing any partition.",
    ),
    SafetyRule(
        "Protect critical partitions",
        "Never erase or overwrite splloader, uboot, persist, prodnv, or NV partitions without verified backups.",
    ),
    SafetyRule(
        "Keep the USB OTG link steady",
        "Do not unplug the cable or let the host device sleep mid-write; a dropped write can leave a partition corrupt.",
    ),
    SafetyRule(
        "Use at your own risk",
        "spdhost is provided as-is with no warranty. Every write/erase shows a reviewable plan, and you remain responsible for operations on your hardware.",
    ),
)

/**
 * First-launch Welcome & Safety Warning gate (also re-readable from About in
 * [reviewMode] = true). Blocks entry into the main flashing UI until the user
 * explicitly confirms they have read and understood the warnings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WelcomeGateScreen(
    reviewMode: Boolean = false,
    onAccept: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val isAmoled = LocalIsAmoled.current
    var acknowledged by rememberSaveable { mutableStateOf(reviewMode) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Hero header
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BrandLogo(size = 84.dp, showGlow = true)
                    Text(
                        text = if (reviewMode) "Safety & Disclaimer" else "Welcome to spdhost",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(20.dp),
                        border = if (isAmoled) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else null,
                    ) {
                        Text(
                            text = "App v${BuildConfig.VERSION_NAME} · Rootless Unisoc BROM Toolkit",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    Text(
                        text = "Inspect, back up, and safely flash Unisoc / Spreadtrum devices over USB OTG without root.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Feature highlights
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FeaturePill(Icons.Rounded.Usb, "Rootless USB OTG")
                    FeaturePill(Icons.Rounded.Shield, "Confirm-Plan Safety")
                    FeaturePill(Icons.Rounded.CloudDownload, "Online & Offline FDLs")
                    FeaturePill(Icons.Rounded.Bolt, "Dump, Flash & PAC")
                }

                // Prominent Safety Warning card
                Surface(
                    color = sem.dangerContainer,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, sem.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = sem.danger,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = "Read Before Proceeding — Hardware Safety Warning",
                                style = MaterialTheme.typography.titleMedium,
                                color = sem.onDangerContainer,
                            )
                        }
                        HorizontalDivider(color = sem.danger.copy(alpha = 0.25f))
                        SAFETY_RULES.forEachIndexed { idx, rule ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Surface(
                                    color = sem.danger.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = sem.onDangerContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = rule.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = sem.onDangerContainer,
                                    )
                                    Text(
                                        text = rule.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = sem.onDangerContainer.copy(alpha = 0.88f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sticky acceptance bar
            Surface(
                color = if (isAmoled) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!reviewMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { acknowledged = !acknowledged }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(
                                checked = acknowledged,
                                onCheckedChange = { acknowledged = it },
                            )
                            Text(
                                text = "I have read and understood the hardware risks and safety guidelines.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Button(
                        onClick = onAccept,
                        enabled = reviewMode || acknowledged,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(if (reviewMode) "Close" else "Accept & Continue")
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturePill(icon: ImageVector, label: String) {
    val isAmoled = LocalIsAmoled.current
    Surface(
        color = if (isAmoled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
