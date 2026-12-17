package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.engine.HexMode
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OptionsSheet(
    options: SessionOptions,
    onUpdate: ((SessionOptions) -> SessionOptions) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shapes = LocalGlassShapes.current
    val focusManager = LocalFocusManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var timeoutText by rememberSaveable { mutableStateOf(options.timeoutMs.toString()) }
    val parsedTimeout = timeoutText.trim().toIntOrNull()
    val timeoutError = parsedTimeout == null ||
        parsedTimeout !in SessionOptions.MIN_TIMEOUT_MS..SessionOptions.MAX_TIMEOUT_MS

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = shapes.sheet,
        containerColor = glassSheetContainerColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Session Options", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            Text(
                "Persisted across runs. Leave defaults unless a device stalls or times out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 1. Hex stub mode
            Text("No-Verify Stub (exec_addr)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HexMode.entries.forEach { mode ->
                    GlassChip(
                        selected = options.hexMode == mode,
                        onClick = { onUpdate { it.copy(hexMode = mode) } },
                        label = mode.label,
                    )
                }
            }
            Text(
                options.hexMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            // 2. Boolean toggles
            GlassSwitchRow(
                title = "Single-download stub (exec_addr2)",
                subtitle = "Appends the stub to FDL1 in one transfer. Try if regular exec_addr fails.",
                checked = options.execAddr2,
                enabled = options.hexMode != HexMode.NONE,
                onCheckedChange = { v -> onUpdate { it.copy(execAddr2 = v) } },
            )
            GlassSwitchRow(
                title = "Skip line-state setup (--no-line-state)",
                subtitle = "Skips CDC control line-state transfer; helps stubborn OTG hubs.",
                checked = options.noLineState,
                onCheckedChange = { v -> onUpdate { it.copy(noLineState = v) } },
            )
            GlassSwitchRow(
                title = "Keep charging during session (keep_charge)",
                subtitle = "Disable (keep_charge 0) only on phones that stall on the FDL1 charge command.",
                checked = options.keepCharge,
                onCheckedChange = { v -> onUpdate { it.copy(keepCharge = v) } },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            // 3. Timeout
            Text("USB Timeout (--timeout ms)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SessionOptions.TIMEOUT_PRESETS.forEach { ms ->
                    GlassChip(
                        selected = options.timeoutMs == ms,
                        onClick = {
                            timeoutText = ms.toString()
                            onUpdate { it.copy(timeoutMs = ms) }
                        },
                        label = if (ms >= 1000 && ms % 1000 == 0) "${ms / 1000}s" else "${ms}ms",
                    )
                }
            }
            GlassTextField(
                value = timeoutText,
                onValueChange = { raw ->
                    timeoutText = raw
                    raw.trim().toIntOrNull()?.takeIf {
                        it in SessionOptions.MIN_TIMEOUT_MS..SessionOptions.MAX_TIMEOUT_MS
                    }?.let { valid -> onUpdate { it.copy(timeoutMs = valid) } }
                },
                label = "Custom timeout (100..600000 ms)",
                placeholder = SessionOptions.DEFAULT_TIMEOUT_MS.toString(),
                singleLine = true,
                isError = timeoutError,
                supportingText = if (timeoutError) "Enter an integer between 100 and 600000 ms" else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            // 4. Step size
            Text("Transfer Step Size (--step)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SessionOptions.STEP_PRESETS.forEach { bytes ->
                    val label = when (bytes) {
                        0 -> "Auto"
                        0xf800 -> "62 KiB (0xf800)"
                        else -> "${bytes / 1024} KiB"
                    }
                    GlassChip(
                        selected = options.stepBytes == bytes,
                        onClick = { onUpdate { it.copy(stepBytes = bytes) } },
                        label = label,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            // 5. Default ending
            Text("Default Post-Session Ending", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SessionArgs.Ending.entries.forEach { en ->
                    GlassChip(
                        selected = options.ending == en,
                        onClick = { onUpdate { it.copy(ending = en) } },
                        label = en.label,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            GlassOutlinedButton(
                onClick = {
                    onReset()
                    timeoutText = SessionOptions.DEFAULT_TIMEOUT_MS.toString()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset Session Options")
            }
        }
    }
}
