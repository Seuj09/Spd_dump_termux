package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.engine.HexMode
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OptionsSheet(
    options: SessionOptions,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    onUpdate: ((SessionOptions) -> SessionOptions) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isAmoled = LocalIsAmoled.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var timeoutText by remember(options.timeoutMs) { mutableStateOf(options.timeoutMs.toString()) }
    val parsedTimeout = timeoutText.trim().toIntOrNull()
    val timeoutError = parsedTimeout == null ||
        parsedTimeout !in SessionOptions.MIN_TIMEOUT_MS..SessionOptions.MAX_TIMEOUT_MS

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (isAmoled) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Appearance & Session Options", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            // 0. Theme / AMOLED Appearance selector
            Text("Appearance (Theme)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(
                        selected = themeMode == m,
                        onClick = { onThemeChange(m) },
                        label = { Text(m.label) },
                    )
                }
            }
            Text(
                when (themeMode) {
                    ThemeMode.AMOLED -> "True #000000 black canvas with bordered dark cards for OLED displays."
                    ThemeMode.DARK -> "Standard Material 3 dark palette (Material You dynamic on Android 12+)."
                    ThemeMode.LIGHT -> "Bright Material 3 light palette."
                    ThemeMode.SYSTEM -> "Follows Android system Light/Dark mode."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider()

            Text(
                "Session options persist across runs. Defaults produce standard E2 command traces; adjust only if a specific phone hangs or times out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 1. Hex stub mode
            Text("No-Verify Stub (exec_addr)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HexMode.entries.forEach { mode ->
                    FilterChip(
                        selected = options.hexMode == mode,
                        onClick = { onUpdate { it.copy(hexMode = mode) } },
                        label = { Text(mode.label) },
                    )
                }
            }
            Text(
                options.hexMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider()

            // 2. Boolean toggles
            OptionToggleRow(
                title = "Single-download stub (exec_addr2)",
                subtitle = "Appends the stub to FDL1 in one transfer. Try if regular exec_addr fails.",
                checked = options.execAddr2,
                enabled = options.hexMode != HexMode.NONE,
                onCheckedChange = { v -> onUpdate { it.copy(execAddr2 = v) } },
            )
            OptionToggleRow(
                title = "Skip line-state setup (--no-line-state)",
                subtitle = "Skips CDC control line-state transfer; helps stubborn OTG hubs/bridges.",
                checked = options.noLineState,
                onCheckedChange = { v -> onUpdate { it.copy(noLineState = v) } },
            )
            OptionToggleRow(
                title = "Keep charging during session (keep_charge)",
                subtitle = "Enabled by default. Disable (keep_charge 0) only on phones that stall on FDL1 charge cmd.",
                checked = options.keepCharge,
                onCheckedChange = { v -> onUpdate { it.copy(keepCharge = v) } },
            )

            HorizontalDivider()

            // 3. Timeout
            Text("USB Timeout (--timeout ms)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SessionOptions.TIMEOUT_PRESETS.forEach { ms ->
                    FilterChip(
                        selected = options.timeoutMs == ms,
                        onClick = {
                            timeoutText = ms.toString()
                            onUpdate { it.copy(timeoutMs = ms) }
                        },
                        label = { Text(if (ms >= 1000 && ms % 1000 == 0) "${ms / 1000}s" else "${ms}ms") },
                    )
                }
            }
            OutlinedTextField(
                value = timeoutText,
                onValueChange = { raw ->
                    timeoutText = raw
                    raw.trim().toIntOrNull()?.takeIf {
                        it in SessionOptions.MIN_TIMEOUT_MS..SessionOptions.MAX_TIMEOUT_MS
                    }?.let { valid -> onUpdate { it.copy(timeoutMs = valid) } }
                },
                label = { Text("Custom timeout (100..600000 ms)") },
                singleLine = true,
                isError = timeoutError,
                supportingText = {
                    if (timeoutError) Text("Enter an integer between 100 and 600000 ms")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()

            // 4. Step size
            Text("Transfer Step Size (--step)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SessionOptions.STEP_PRESETS.forEach { bytes ->
                    val label = when (bytes) {
                        0 -> "Auto"
                        0xf800 -> "62 KiB (0xf800)"
                        else -> "${bytes / 1024} KiB"
                    }
                    FilterChip(
                        selected = options.stepBytes == bytes,
                        onClick = { onUpdate { it.copy(stepBytes = bytes) } },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider()

            // 5. Default ending
            Text("Default Post-Session Ending", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SessionArgs.Ending.entries.forEach { en ->
                    FilterChip(
                        selected = options.ending == en,
                        onClick = { onUpdate { it.copy(ending = en) } },
                        label = { Text(en.label) },
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    onReset()
                    timeoutText = SessionOptions.DEFAULT_TIMEOUT_MS.toString()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset All Options to Defaults")
            }
        }
    }
}

@Composable
private fun OptionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
