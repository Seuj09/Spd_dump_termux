package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.engine.PendingPlan
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.usb.UsbState
import kotlinx.coroutines.delay

/**
 * Canonical P2 `--confirm-plan` review dialog.
 * Shows target chip & loaders, table SHA-256, bound steps & image SHA-256s,
 * and a live expiry countdown. When `plan.gate == "dangerous"`, requires the
 * user to type the exact word `dangerous` before enabling Approve / Arm.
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
    val plan = pending.plan
    var nowSec by remember(plan.planSha256) { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var typedGate by remember(plan.planSha256) { mutableStateOf("") }

    LaunchedEffect(plan.planSha256) {
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            if (plan.isExpired(nowSec)) break
            delay(1_000L)
        }
    }

    val remaining = plan.remainingSeconds(nowSec)
    val expired = remaining < 0L
    val gateSatisfied = !plan.isDangerous || typedGate == "dangerous"
    val canApproveNow = !expired && gateSatisfied && !engineRunning && usb is UsbState.Opened
    val canArm = !expired && gateSatisfied && !engineRunning

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (plan.isDangerous) "DANGEROUS PLAN: ${pending.title}" else "Review Plan: ${pending.title}",
                    color = if (plan.isDangerous) Color(0xFFC62828) else Color.Unspecified,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (expired) "EXPIRED — cancel and generate a new plan"
                    else "Expires in ${remaining / 60}m ${remaining % 60}s (single-use nonce)",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (expired) Color(0xFFC62828) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Mono(
                    buildString {
                        appendLine("plan-sha256  ${plan.planSha256}")
                        appendLine("chip         ${plan.chip}")
                        appendLine("table-sha256 ${plan.tableSha256}")
                        appendLine("gate         ${plan.gate}")
                        pending.frpPart?.let { appendLine("frp-part     $it") }
                    }.trimEnd()
                )

                HorizontalDivider()
                Text("Target & Loaders", style = MaterialTheme.typography.labelLarge)
                Mono(plan.target.replace(" ", "\n"))

                HorizontalDivider()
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

                if (plan.images.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Bound Images (${plan.images.size})", style = MaterialTheme.typography.labelLarge)
                    plan.images.forEach { img ->
                        Mono("${img.label}\n   ${formatBytes(img.sizeBytes)} · sha256 ${img.sha256}")
                    }
                }

                if (plan.isDangerous) {
                    HorizontalDivider()
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Dangerous operation: double-check every partition, table hash, and backup path above. " +
                                    "Type the exact word dangerous below to unlock execution.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            OutlinedTextField(
                                value = typedGate,
                                onValueChange = { typedGate = it },
                                label = { Text("Type dangerous to confirm") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (usb is UsbState.Opened) {
                    Button(
                        onClick = { onApproveAndRun(pending) },
                        enabled = canApproveNow,
                        colors = if (plan.isDangerous) {
                            ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    ) {
                        Text("Approve & Run")
                    }
                } else {
                    Button(
                        onClick = { onArmAndRun(pending) },
                        enabled = canArm,
                        colors = if (plan.isDangerous) {
                            ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                    ) {
                        Text("Arm & Run")
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (usb is UsbState.Opened) {
                    OutlinedButton(
                        onClick = { onArmAndRun(pending) },
                        enabled = canArm,
                    ) {
                        Text("Arm")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
