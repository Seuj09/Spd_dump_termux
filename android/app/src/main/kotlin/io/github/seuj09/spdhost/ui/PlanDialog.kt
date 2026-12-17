package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.seuj09.spdhost.engine.PendingPlan
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.usb.UsbState
import kotlinx.coroutines.delay

/**
 * Canonical P2/V1.0 `--confirm-plan` review dialog.
 * Displays structured frosted cards for Target, Planned Steps, and Image SHA-256s,
 * a live expiry countdown pill, responsive glass actions, and a trimmed case-insensitive
 * `dangerous` confirmation gate when `plan.gate == "dangerous"`.
 */
@Composable
fun PlanDialog(
    pending: PendingPlan,
    usb: UsbState,
    engineRunning: Boolean,
    onApproveAndRun: (PendingPlan) -> Unit,
    onArmAndRun: (PendingPlan) -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val plan = pending.plan
    var nowSec by remember(plan.planSha256) { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var typedGate by rememberSaveable(plan.planSha256) { mutableStateOf("") }

    LaunchedEffect(plan.planSha256) {
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            if (plan.isExpired(nowSec)) break
            delay(1_000L)
        }
    }

    val remaining = plan.remainingSeconds(nowSec)
    val expired = remaining < 0L
    val gateTrim = typedGate.trim()
    val gateSatisfied = !plan.isDangerous || gateTrim.equals("dangerous", ignoreCase = true)
    val gateHasError = plan.isDangerous && gateTrim.isNotEmpty() && !gateSatisfied
    val canApproveNow = !expired && gateSatisfied && !engineRunning && usb is UsbState.Opened
    val canArm = !expired && gateSatisfied && !engineRunning

    val modalAccent = if (plan.isDangerous) sem.danger else MaterialTheme.colorScheme.primary
    val expiryAccent = when {
        expired -> sem.danger
        remaining <= 30L -> sem.warning
        else -> sem.info
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassModalCard(accent = modalAccent) {
                // Header with GlassIconTile + Title + Expiry Badge Pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIconTile(
                        icon = if (plan.isDangerous) Icons.Rounded.Warning else Icons.Rounded.Shield,
                        accent = modalAccent,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (plan.isDangerous) "Dangerous Plan" else "Review Plan",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (plan.isDangerous) sem.danger else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = pending.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassPill(accent = expiryAccent) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = expiryAccent,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (expired) "EXPIRED" else "${remaining / 60}m ${remaining % 60}s",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = expiryAccent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                if (expired) {
                    GlassBanner(accent = sem.danger) {
                        Text(
                            text = "EXPIRED — cancel and generate a new plan (single-use nonce elapsed).",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = sem.danger,
                        )
                    }
                } else {
                    Text(
                        text = "Single-use nonce · expires in ${remaining / 60}m ${remaining % 60}s",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (remaining <= 30L) sem.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // Scrollable Plan Details
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Target & Binding
                    GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                        GlassSectionLabel("TARGET & BINDING")
                        Mono(
                            buildString {
                                appendLine("chip         ${plan.chip}")
                                appendLine("gate         ${plan.gate}")
                                appendLine("plan-sha256  ${plan.planSha256}")
                                appendLine("table-sha256 ${plan.tableSha256}")
                                pending.frpPart?.let { appendLine("frp-part     $it") }
                            }.trimEnd()
                        )
                        Mono(plan.target.replace(" ", "\n"))
                    }

                    // Frosted Step Cards
                    GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                        GlassSectionLabel("PLANNED STEPS (${plan.steps.size})")
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            plan.steps.forEach { st ->
                                val stepAccent = if (st.gateClass.equals("dangerous", ignoreCase = true)) {
                                    sem.danger
                                } else {
                                    sem.info
                                }
                                Surface(
                                    color = sem.monoSurface.copy(alpha = 0.78f),
                                    shape = GlassInnerShape,
                                    border = glassSpecularBorder(accent = stepAccent),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "#${st.index}  ${st.op} -> ${st.part}",
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.size(6.dp))
                                            GlassPill(accent = stepAccent) {
                                                Text(
                                                    text = st.gateClass,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = stepAccent,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }
                                        val metaLine = buildString {
                                            append("slot=${st.slot}")
                                            if (st.offset != "-" || st.size != "-") {
                                                append(" · offset=${st.offset} · size=${st.size}")
                                            }
                                            st.dataSha256?.let { append("\ndata=${it.take(24)}…") }
                                        }
                                        Text(
                                            text = metaLine,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bound Images
                    if (plan.images.isNotEmpty()) {
                        GlassCard(shape = GlassInnerShape, contentPadding = 12.dp) {
                            GlassSectionLabel("BOUND IMAGES (${plan.images.size})")
                            plan.images.forEach { img ->
                                Mono("${img.label}\n   ${formatBytes(img.sizeBytes)} · sha256 ${img.sha256}")
                            }
                        }
                    }

                    // Dangerous confirmation gate
                    if (plan.isDangerous) {
                        GlassBanner(accent = sem.danger) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "Dangerous operation — type dangerous below to unlock execution.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                GlassTextField(
                                    value = typedGate,
                                    onValueChange = { typedGate = it },
                                    label = "Type dangerous to confirm",
                                    placeholder = "dangerous",
                                    singleLine = true,
                                    trailingIcon = when {
                                        gateHasError -> {
                                            {
                                                Icon(
                                                    Icons.Rounded.Error,
                                                    contentDescription = null,
                                                    tint = sem.danger,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                        gateSatisfied -> {
                                            {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = sem.success,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                        else -> null
                                    },
                                )
                                when {
                                    gateHasError -> Text(
                                        text = "Type the word dangerous (case-insensitive)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = sem.danger,
                                    )
                                    gateSatisfied -> Text(
                                        text = "Confirmation accepted",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = sem.success,
                                    )
                                }
                            }
                        }
                    }
                }

                // Actions
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val primaryAccent = if (plan.isDangerous) sem.danger else MaterialTheme.colorScheme.primary
                    val primaryFg = if (plan.isDangerous) sem.onDanger else MaterialTheme.colorScheme.onPrimary
                    if (usb is UsbState.Opened) {
                        GlassButton(
                            onClick = { onApproveAndRun(pending) },
                            enabled = canApproveNow,
                            accent = primaryAccent,
                            contentColor = primaryFg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Approve & Run Now", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        GlassButton(
                            onClick = { onArmAndRun(pending) },
                            enabled = canArm,
                            accent = primaryAccent,
                            contentColor = primaryFg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Arm & Wait for BROM", fontWeight = FontWeight.Bold)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (usb is UsbState.Opened) {
                            GlassOutlinedButton(
                                onClick = { onArmAndRun(pending) },
                                enabled = canArm,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Arm Instead")
                            }
                        }
                        GlassOutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }
}
