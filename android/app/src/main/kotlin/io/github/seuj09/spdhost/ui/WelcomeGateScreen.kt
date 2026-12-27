package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.BuildConfig

private data class QuickStep(val number: String, val title: String, val detail: String)

private val QUICK_STEPS = listOf(
    QuickStep(
        "1",
        "Load your FDL files",
        "Download the verified FDL pack online, import a ZIP offline, or set Custom Loaders for your exact SoC.",
    ),
    QuickStep(
        "2",
        "Arm first, then plug OTG",
        "Keep the target phone powered off and unplugged. Tap an action to arm it, then hold your boot key and plug USB OTG.",
    ),
    QuickStep(
        "3",
        "Read table & back up first",
        "Read the partition table and save All Lite + IMEI off-device before flashing, erasing, or unlocking anything.",
    ),
)

/**
 * Unified single-page first-install screen combining Welcome, Quick Tutorial,
 * and Safety Warning (also re-readable anytime from Settings -> Quick Guide).
 */
@Composable
fun WelcomeGateScreen(
    reviewMode: Boolean = false,
    onAccept: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    var acknowledged by rememberSaveable { mutableStateOf(reviewMode) }

    SpdhostBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 24.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Welcome Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BrandLogo(size = 44.dp, showGlow = false)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (reviewMode) "Guide & Warning" else "Welcome to spdhost",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "Rootless Unisoc BROM backup & flashing over USB OTG",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassPill(accent = MaterialTheme.colorScheme.primary) {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME.substringBefore('-')}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // Quick Tutorial
                GlassCard {
                    Text(
                        text = "Quick start",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    HorizontalDivider(
                        color = if (style == UiStyle.MINIMAL_OBSIDIAN) {
                            exp.surfaceBorder
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        },
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        QUICK_STEPS.forEach { step ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(28.dp)
                                        .background(
                                            color = if (style == UiStyle.MINIMAL_OBSIDIAN) {
                                                exp.navActivePill
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            },
                                            shape = CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = step.number,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (style == UiStyle.MINIMAL_OBSIDIAN) {
                                            exp.navActiveText
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = step.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Safety Warning
                GlassCard(accent = sem.warning) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = sem.warning,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = "Safety warning",
                            style = MaterialTheme.typography.titleLarge,
                            color = sem.warning,
                        )
                    }
                    Text(
                        text = "Using the wrong FDL loader or mismatched partition image can brick your phone. Keep the USB OTG cable steady during transfers and never unplug mid-write.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Leave splloader, uboot, persist, prodnv, and NV untouched unless you have verified off-device backups. Every write or erase shows a review plan first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Sticky Bottom Acknowledgement & Action
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!reviewMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shapes.inner)
                            .clickable { acknowledged = !acknowledged }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Checkbox(
                            checked = acknowledged,
                            onCheckedChange = { acknowledged = it },
                            colors = CheckboxDefaults.colors(
                                uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                        Text(
                            text = "I've read the guide and understand the risks",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                GlassButton(
                    onClick = onAccept,
                    enabled = reviewMode || acknowledged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(
                        text = if (reviewMode) "Close" else "Get started",
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}
