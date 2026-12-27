package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.seuj09.spdhost.engine.PendingPlan
import io.github.seuj09.spdhost.engine.PlanStep
import io.github.seuj09.spdhost.engine.formatBytes
import io.github.seuj09.spdhost.usb.UsbState
import kotlinx.coroutines.delay

/**
 * Plan review dialog for confirm-plan write and repartition operations.
 * Renders Material 3 Expressive crimson/tonal hero cards or Minimal Obsidian
 * amber-bordered cards while preserving expiry countdown, plan/table SHA-256
 * binding, and the typed confirmation gate for dangerous operations.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanDialog(
    pending: PendingPlan,
    usb: UsbState,
    engineRunning: Boolean,
    isRootMode: Boolean = false,
    onApproveAndRun: (PendingPlan) -> Unit,
    onArmAndRun: (PendingPlan) -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSpdhostColors.current
    val exp = LocalExpressiveColors.current
    val uiStyle = LocalUiStyle.current
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val focusManager = LocalFocusManager.current
    val plan = pending.plan

    var nowSec by remember(plan.planSha256) { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var typedGate by rememberSaveable(plan.planSha256) { mutableStateOf("") }
    var showBinding by rememberSaveable(plan.planSha256) { mutableStateOf(false) }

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
    val canApproveNow = !expired && gateSatisfied && !engineRunning && (isRootMode || usb is UsbState.Opened)
    val canArm = !expired && gateSatisfied && !engineRunning

    val isRepartition = pending.title.contains("repartition", ignoreCase = true) ||
        plan.steps.any { it.op.contains("repartition", ignoreCase = true) }

    val modalAccent = when {
        plan.isDangerous && uiStyle == UiStyle.MINIMAL_OBSIDIAN -> exp.amber
        plan.isDangerous -> exp.crimson
        else -> null
    }
    val expiryAccent = when {
        expired -> sem.danger
        remaining <= 30L -> sem.warning
        else -> if (uiStyle == UiStyle.MINIMAL_OBSIDIAN) exp.emerald else sem.info
    }

    val primaryLabel = when {
        isRootMode -> "Wait & Run (Root)"
        usb is UsbState.Opened && isRepartition -> "Repartition"
        usb is UsbState.Opened -> "Approve & Run"
        else -> "Arm & Run"
    }

    GlassModalDialog(
        onDismissRequest = onDismiss,
        accent = modalAccent,
    ) {
        if (uiStyle == UiStyle.EXPRESSIVE) {
            // ==================== EXPRESSIVE PLAN DIALOG ====================
            val heroBg = if (plan.isDangerous) exp.dangerHero else exp.hero
            val heroFg = if (plan.isDangerous) exp.onDangerHero else exp.onHero
            val heroEyebrow = when {
                isRepartition -> "data will move"
                plan.isDangerous -> "dangerous operation"
                else -> "confirm write plan"
            }
            val heroHeading = if (isRepartition) {
                "${UserMessages.plural(plan.steps.size, "step")} change layout"
            } else {
                pending.title
            }
            val heroSubtext = when {
                isRepartition -> "prodnv, miscdata, l_fixnv* and persist hold IMEI and calibration. Verify every row before continuing."
                plan.isDangerous -> "Bound to chip ${plan.chip} · table ${plan.tableSha256.take(12)}… · plan ${plan.planSha256.take(12)}…"
                else -> "Chip ${plan.chip} · ${UserMessages.plural(plan.steps.size, "step")} bound to live partition table."
            }

            // Bold crimson (or lime tonal) hero warning card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = heroBg,
                contentColor = heroFg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = heroEyebrow,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = heroFg.copy(alpha = 0.85f),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Surface(
                            shape = CircleShape,
                            color = heroFg.copy(alpha = 0.14f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    tint = if (expired) sem.danger else heroFg,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = if (expired) "EXPIRED" else "${remaining / 60}m ${remaining % 60}s",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (expired) sem.danger else heroFg,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    Text(
                        text = heroHeading,
                        style = MaterialTheme.typography.headlineSmall,
                        color = heroFg,
                    )
                    Text(
                        text = heroSubtext,
                        style = MaterialTheme.typography.bodySmall,
                        color = heroFg.copy(alpha = 0.88f),
                    )
                }
            }

            if (expired) {
                GlassBanner(accent = sem.danger) {
                    Text(
                        text = "Plan expired — cancel and generate a fresh plan.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = sem.danger,
                    )
                }
            }

            // Scrollable diff/step pills + binding + gate
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Compact FlowRow diff/step pills
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    plan.steps.forEach { st ->
                        val isStepDanger = st.gateClass.equals("dangerous", ignoreCase = true)
                        val pillBg = if (isStepDanger) exp.dangerHero else exp.surface
                        val pillFg = if (isStepDanger) exp.onDangerHero else MaterialTheme.colorScheme.onSurface
                        Surface(
                            shape = CircleShape,
                            color = pillBg,
                            border = if (isStepDanger) null else BorderStroke(1.dp, exp.surfaceBorder),
                        ) {
                            Text(
                                text = formatStepPill(st),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = pillFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                // Bound images summary
                if (plan.images.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassSectionLabel("BOUND IMAGES (${plan.images.size})")
                        plan.images.forEach { img ->
                            Mono("${img.label}\n${formatBytes(img.sizeBytes)} · sha256 ${img.sha256}")
                        }
                    }
                }

                // Compact plan SHA-256 + expandable full binding details
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "sha256 ${plan.planSha256.take(16)}…",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showBinding = !showBinding }) {
                        Text(if (showBinding) "Hide details" else "Plan details")
                        Icon(
                            imageVector = if (showBinding) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                GlassReveal(visible = showBinding) {
                    PlanBindingBlock(pending = pending)
                }

                // High-contrast outlined pill text field for dangerous confirmation
                if (plan.isDangerous) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "type dangerous to continue",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        GlassTextField(
                            value = typedGate,
                            onValueChange = { typedGate = it },
                            label = "Confirmation phrase",
                            placeholder = "dangerous",
                            singleLine = true,
                            isError = gateHasError,
                            supportingText = when {
                                gateHasError -> "Must match: dangerous"
                                gateSatisfied -> "Confirmation accepted"
                                else -> null
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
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
                    }
                }
            }

            // Full-width pill primary CTA + tonal pill Cancel
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val primaryEnabled = if (isRootMode || usb is UsbState.Opened) canApproveNow else canArm
                val primaryBg = when {
                    !primaryEnabled -> MaterialTheme.colorScheme.surfaceContainerHighest
                    plan.isDangerous -> exp.crimson
                    else -> exp.heroPrimaryPill
                }
                val primaryFg = when {
                    !primaryEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    plan.isDangerous -> Color.White
                    else -> exp.onHeroPrimaryPill
                }

                GlassButton(
                    onClick = {
                        if (isRootMode || usb is UsbState.Opened) {
                            onApproveAndRun(pending)
                        } else {
                            onArmAndRun(pending)
                        }
                    },
                    enabled = primaryEnabled,
                    accent = primaryBg,
                    contentColor = primaryFg,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(primaryLabel, fontWeight = FontWeight.Bold)
                }

                if (!isRootMode && usb is UsbState.Opened) {
                    GlassOutlinedButton(
                        onClick = { onArmAndRun(pending) },
                        enabled = canArm,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Arm Instead", fontWeight = FontWeight.SemiBold)
                    }
                }

                GlassButton(
                    onClick = onDismiss,
                    accent = exp.bentoPing,
                    contentColor = exp.onBentoPing,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Cancel", fontWeight = FontWeight.Bold)
                }
            }
        } else {
            // ==================== MINIMAL OBSIDIAN PLAN DIALOG ====================
            // Header + live monospace expiry badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isRepartition) "Repartition" else if (plan.isDangerous) "Dangerous Plan" else "Review Plan",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(8.dp))
                GlassPill(accent = expiryAccent) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = expiryAccent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = if (expired) "EXPIRED" else "${remaining / 60}m ${remaining % 60}s",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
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
                        text = "Plan expired — cancel and generate a fresh plan.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = sem.danger,
                    )
                }
            }

            // Scrollable Obsidian cards
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 350.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Amber-bordered DATA WILL MOVE / DANGEROUS warning card
                if (plan.isDangerous) {
                    val warnBg = if (isDark) {
                        lerp(exp.surface, exp.amber, 0.09f)
                    } else {
                        sem.warningContainer
                    }
                    Surface(
                        shape = shapes.inner,
                        color = warnBg,
                        border = BorderStroke(1.dp, exp.amber.copy(alpha = 0.52f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (isRepartition) "DATA WILL MOVE" else "DANGEROUS OPERATION",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.9.sp,
                                color = exp.amber,
                            )
                            Text(
                                text = if (isRepartition) {
                                    "${UserMessages.plural(plan.steps.size, "row")} affected by layout change"
                                } else {
                                    pending.title
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (isRepartition) {
                                    "prodnv, miscdata, l_fixnv* and persist hold IMEI and calibration. A moved row is lost or misread."
                                } else {
                                    "Bound to chip ${plan.chip} and live table ${plan.tableSha256.take(12)}…. Review every step below."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Aligned monospace DIFF VS LIVE TABLE / PLANNED STEPS card
                Surface(
                    shape = shapes.inner,
                    color = exp.surface,
                    border = BorderStroke(1.dp, exp.surfaceBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassSectionLabel(
                            if (isRepartition) "DIFF VS LIVE TABLE" else "PLANNED STEPS (${plan.steps.size})",
                        )
                        plan.steps.forEach { st ->
                            val isStepDanger = st.gateClass.equals("dangerous", ignoreCase = true)
                            val rightColor = if (isStepDanger) exp.crimson else exp.emerald
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = st.part.ifBlank { st.op },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.size(8.dp))
                                Text(
                                    text = st.size.takeIf { it != "-" && it.isNotBlank() } ?: st.slot,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Spacer(Modifier.size(12.dp))
                                Text(
                                    text = st.op.ifBlank { st.gateClass },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = rightColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        HorizontalDivider(color = exp.surfaceBorder)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "plan ${plan.planSha256.take(14)}…",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showBinding = !showBinding }) {
                                Text(if (showBinding) "Hide binding" else "Binding", fontSize = 12.sp)
                            }
                        }
                        GlassReveal(visible = showBinding) {
                            PlanBindingBlock(pending = pending)
                        }
                    }
                }

                if (plan.images.isNotEmpty()) {
                    Surface(
                        shape = shapes.inner,
                        color = exp.surface,
                        border = BorderStroke(1.dp, exp.surfaceBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GlassSectionLabel("BOUND IMAGES (${plan.images.size})")
                            plan.images.forEach { img ->
                                Text(
                                    text = "${img.label} · ${formatBytes(img.sizeBytes)}\nsha256 ${img.sha256}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Flat TYPE DANGEROUS TO CONTINUE card
                if (plan.isDangerous) {
                    Surface(
                        shape = shapes.inner,
                        color = exp.surface,
                        border = BorderStroke(1.dp, exp.surfaceBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassSectionLabel("TYPE DANGEROUS TO CONTINUE")
                            GlassTextField(
                                value = typedGate,
                                onValueChange = { typedGate = it },
                                label = "dangerous",
                                placeholder = "dangerous",
                                singleLine = true,
                                isError = gateHasError,
                                supportingText = when {
                                    gateHasError -> "Must match: dangerous"
                                    gateSatisfied -> "Confirmation accepted"
                                    else -> null
                                },
                                keyboardOptions = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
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
                        }
                    }
                }
            }

            // Pill primary action + clean centered text Cancel
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val primaryEnabled = if (isRootMode || usb is UsbState.Opened) canApproveNow else canArm
                val primaryBg = when {
                    !primaryEnabled -> MaterialTheme.colorScheme.surfaceContainerHigh
                    plan.isDangerous -> exp.crimson
                    else -> exp.heroPrimaryPill
                }
                val primaryFg = when {
                    !primaryEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    plan.isDangerous -> Color.White
                    else -> exp.onHeroPrimaryPill
                }

                GlassButton(
                    onClick = {
                        if (isRootMode || usb is UsbState.Opened) {
                            onApproveAndRun(pending)
                        } else {
                            onArmAndRun(pending)
                        }
                    },
                    enabled = primaryEnabled,
                    accent = primaryBg,
                    contentColor = primaryFg,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(primaryLabel, fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isRootMode && usb is UsbState.Opened) {
                        TextButton(
                            onClick = { onArmAndRun(pending) },
                            enabled = canArm,
                        ) {
                            Text("Arm Instead", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "Cancel",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

private fun formatStepPill(st: PlanStep): String {
    val name = st.part.ifBlank { st.op }
    val extra = when {
        st.size != "-" && st.size.isNotBlank() -> st.size
        st.op.isNotBlank() && st.op != name -> st.op
        st.slot != "-" && st.slot.isNotBlank() -> st.slot
        else -> st.gateClass
    }
    return "$name $extra".trim()
}

@Composable
private fun PlanBindingBlock(pending: PendingPlan) {
    val plan = pending.plan
    Mono(
        buildString {
            appendLine("chip         ${plan.chip}")
            appendLine("gate         ${plan.gate}")
            appendLine("plan-sha256  ${plan.planSha256}")
            appendLine("table-sha256 ${plan.tableSha256}")
            pending.frpPart?.let { appendLine("frp-part     $it") }
            if (plan.target.isNotBlank()) {
                appendLine()
                append(plan.target.replace(" ", "\n"))
            }
            if (plan.steps.isNotEmpty()) {
                appendLine()
                plan.steps.forEach { st ->
                    appendLine("#${st.index} ${st.op} -> ${st.part} [${st.gateClass}] slot=${st.slot} off=${st.offset} sz=${st.size}")
                    st.dataSha256?.let { appendLine("   data=${it.take(24)}…") }
                }
            }
        }.trimEnd(),
    )
}
