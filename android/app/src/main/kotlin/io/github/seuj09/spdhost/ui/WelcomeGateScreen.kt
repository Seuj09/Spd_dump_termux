package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.seuj09.spdhost.BuildConfig

private data class QuickStep(val number: String, val title: String, val detail: String)

private val QUICK_STEPS = listOf(
    QuickStep(
        "1",
        "Load your FDL files",
        "Download the FDL pack online, import a ZIP offline, or pick Custom Loaders for your chip.",
    ),
    QuickStep(
        "2",
        "Arm, then plug in",
        "Leave the target phone powered off and unplugged. Tap an action to arm it, then hold your phone's boot key and plug OTG.",
    ),
    QuickStep(
        "3",
        "Back up before flashing",
        "Read the partition table and save All Lite + IMEI off-device before writing or erasing anything.",
    ),
)

/**
 * Compact frosted first-launch Quick Guide & Safety Warning modal shown over
 * the live blurred app (also re-readable anytime from About -> Quick guide & warning).
 */
@Composable
fun WelcomeGateScreen(
    reviewMode: Boolean = false,
    onAccept: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    var acknowledged by rememberSaveable { mutableStateOf(reviewMode) }

    Dialog(
        onDismissRequest = { if (reviewMode) onAccept() },
        properties = DialogProperties(
            dismissOnBackPress = reviewMode,
            dismissOnClickOutside = reviewMode,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassModalCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BrandLogo(size = 34.dp, showGlow = false)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (reviewMode) "Quick guide & warning" else "spdhost",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Rootless Unisoc BROM tool over USB OTG",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassPill {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME.substringBefore('-')}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "How it works",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    QUICK_STEPS.forEach { step ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(22.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = step.number,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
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

                    GlassBanner(accent = sem.warning) {
                        Text(
                            text = "Heads up: wrong FDL loaders or mismatched images can brick a device. Keep the OTG cable steady during transfers. Every write shows a review plan before touching the phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                        )
                    }
                }

                if (!reviewMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { acknowledged = !acknowledged }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text(
                            text = "I understand",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                GlassButton(
                    onClick = onAccept,
                    enabled = reviewMode || acknowledged,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (reviewMode) "Close" else "Continue",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
