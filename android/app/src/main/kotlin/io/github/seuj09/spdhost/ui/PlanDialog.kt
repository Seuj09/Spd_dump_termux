package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.engine.PendingPlan
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.usb.UsbState
import kotlinx.coroutines.delay

/**
 * Canonical P2/V1.0 `--confirm-plan` review dialog.
 * Displays structured visual cards for Target, Planned Steps, and Image SHA-256s,
 * a live expiry countdown, responsive 2-row actions, and a trimmed case-insensitive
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

    val expiryColor = when {
        expired -> sem.danger
        remaining <= 30L -> sem.warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (plan.isDangerous) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = sem.danger,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Text(
                        text = if (plan.isDangerous) "Dangerous Plan: ${pending.title}" else "Review Plan: ${pending.title}",
                        color = if (plan.isDangerous) sem.danger else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = expiryColor,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (expired) "EXPIRED — cancel and generate a new plan"
                        else "Expires in ${remaining / 60}m ${remaining % 60}s (single-use nonce)",
                        style = MaterialTheme.typography.bodySmall,
                        color = expiryColor,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Target & Plan Summary Card
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Target & Binding", style = MaterialTheme.typography.labelLarge)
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
                }

                // Steps Card
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Planned Steps (${plan.steps.size})", style = MaterialTheme.typography.labelLarge)
                        plan.steps.forEach { st ->
                            Mono(
                                buildString {
                                    append("#${st.index} [${st.gateClass}] ${st.op} -> ${st.part} (slot=${st.slot})")
                                    if (st.offset != "-" || st.size != "-") append("\n   offset=${st.offset} size=${st.size}")
                                    st.dataSha256?.let { append("\n   data=${it.take(24)}…") }
                                }
                            )
                        }
                    }
                }

                // Bound Images Card
                if (plan.images.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Bound Images (${plan.images.size})", style = MaterialTheme.typography.labelLarge)
                            plan.images.forEach { img ->
                                Mono("${img.label}\n   ${formatBytes(img.sizeBytes)} · sha256 ${img.sha256}")
                            }
                        }
                    }
                }

                // Dangerous confirmation gate
                if (plan.isDangerous) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = sem.dangerContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Dangerous operation: double-check every partition, table hash, and backup path above. " +
                                    "Type dangerous below to unlock execution.",
                                style = MaterialTheme.typography.bodySmall,
                                color = sem.onDangerContainer,
                            )
                            OutlinedTextField(
                                value = typedGate,
                                onValueChange = { typedGate = it },
                                label = { Text("Type dangerous to confirm") },
                                singleLine = true,
                                isError = gateHasError,
                                supportingText = {
                                    when {
                                        gateHasError -> Text("Type the word dangerous (case-insensitive)")
                                        gateSatisfied -> Text("Confirmation accepted")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val primaryColors = if (plan.isDangerous) {
                    ButtonDefaults.buttonColors(
                        containerColor = sem.danger,
                        contentColor = sem.onDanger,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
                if (usb is UsbState.Opened) {
                    Button(
                        onClick = { onApproveAndRun(pending) },
                        enabled = canApproveNow,
                        colors = primaryColors,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Approve & Run Now")
                    }
                } else {
                    Button(
                        onClick = { onArmAndRun(pending) },
                        enabled = canArm,
                        colors = primaryColors,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Arm & Wait for BROM")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (usb is UsbState.Opened) {
                        OutlinedButton(
                            onClick = { onArmAndRun(pending) },
                            enabled = canArm,
                        ) {
                            Text("Arm Instead")
                        }
                        Spacer(Modifier.size(8.dp))
                    }
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            }
        },
    )
}
