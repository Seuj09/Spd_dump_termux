package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import io.github.seuj09.spdhost.engine.KickMode
import io.github.seuj09.spdhost.engine.ReconnectStage
import io.github.seuj09.spdhost.engine.SessionArgs
import io.github.seuj09.spdhost.engine.SessionOptions
import io.github.seuj09.spdhost.engine.TransportMode

private val ROOT_WAIT_PRESETS = listOf(15, 30, 60, 120)
private val RAWDATA_PRESETS = listOf(0 to "Off", 1 to "Mode 1", 2 to "Mode 2")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OptionsSheet(
    options: SessionOptions,
    onUpdate: ((SessionOptions) -> SessionOptions) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onRootSelected: () -> Unit = {},
    onShizukuSelected: () -> Unit = {},
) {
    val sem = LocalSpdhostColors.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val dividerColor = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        exp.surfaceBorder
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val focusManager = LocalFocusManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var timeoutText by rememberSaveable { mutableStateOf(options.timeoutMs.toString()) }
    val parsedTimeout = timeoutText.trim().toIntOrNull()
    val timeoutError = parsedTimeout == null ||
        parsedTimeout !in SessionOptions.MIN_TIMEOUT_MS..SessionOptions.MAX_TIMEOUT_MS
    var kickToText by rememberSaveable { mutableStateOf(options.kickToMode.toString()) }
    val parsedKickTo = kickToText.trim().toIntOrNull()
    val kickToError = parsedKickTo == null || parsedKickTo !in 0..127

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = shapes.sheet,
        containerColor = glassSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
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
                Text(
                    text = "Session Options",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                GlassOutlinedButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }

            Text(
                "Persisted across runs. Leave defaults unless a device stalls or times out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 1. USB Transport
            GlassSectionLabel("USB Transport")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TransportMode.entries.forEach { mode ->
                    GlassChip(
                        selected = options.transportMode == mode,
                        onClick = {
                            if (options.transportMode != mode) {
                                onUpdate { it.copy(transportMode = mode) }
                                when (mode) {
                                    TransportMode.ROOT_DIRECT -> onRootSelected()
                                    TransportMode.SHIZUKU -> onShizukuSelected()
                                    TransportMode.NO_ROOT -> Unit
                                }
                            }
                        },
                        label = mode.label,
                    )
                }
            }
            Text(
                options.transportMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (options.transportMode == TransportMode.ROOT_DIRECT) {
                Text(
                    "Root Wait Timeout (--wait)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ROOT_WAIT_PRESETS.forEach { sec ->
                        GlassChip(
                            selected = options.rootWaitSec == sec,
                            onClick = { onUpdate { it.copy(rootWaitSec = sec) } },
                            label = "${sec}s",
                        )
                    }
                }
            }

            HorizontalDivider(color = dividerColor)

            // 2. Connection Recovery
            GlassSectionLabel("Connection Recovery")
            Text("Diag Auto-Kick", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KickMode.entries.forEach { mode ->
                    GlassChip(
                        selected = options.kickMode == mode,
                        onClick = { onUpdate { it.copy(kickMode = mode) } },
                        label = mode.label,
                    )
                }
            }
            Text(
                options.kickMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (options.kickMode == KickMode.BOOTMODE) {
                GlassTextField(
                    value = kickToText,
                    onValueChange = { raw ->
                        kickToText = raw
                        raw.trim().toIntOrNull()?.takeIf { it in 0..127 }?.let { valid ->
                            onUpdate { it.copy(kickToMode = valid) }
                        }
                    },
                    label = "Bootmode value (--kickto 0..127)",
                    placeholder = "2",
                    singleLine = true,
                    isError = kickToError,
                    supportingText = if (kickToError) "Enter an integer between 0 and 127" else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                )
            }
            if (options.kickMode != KickMode.OFF) {
                when (options.transportMode) {
                    TransportMode.NO_ROOT -> {
                        GlassBanner(accent = sem.info) {
                            Text(
                                "No-Root note: re-enumeration (4d03 -> 4d00) requires tapping Allow on the second Android USB prompt. Shizuku and Root USB switch without prompts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    TransportMode.SHIZUKU -> {
                        GlassBanner(accent = sem.info) {
                            Text(
                                "Shizuku note: when Shizuku is running and authorized, the 4d03 -> 4d00 reconnect USB prompt is auto-granted with zero popups (falls back to Android prompt if stopped).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    TransportMode.ROOT_DIRECT -> Unit
                }
            }

            Text("Reconnect Stage (--stage)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ReconnectStage.entries.forEach { st ->
                    GlassChip(
                        selected = options.reconnectStage == st,
                        onClick = { onUpdate { it.copy(reconnectStage = st) } },
                        label = st.label,
                    )
                }
            }

            HorizontalDivider(color = dividerColor)

            // 3. Fast Flash (Opt-in)
            GlassSectionLabel("Fast Flash (Opt-in)")
            Text("Rawdata Write", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RAWDATA_PRESETS.forEach { (mode, label) ->
                    GlassChip(
                        selected = options.rawdataMode == mode,
                        onClick = { onUpdate { it.copy(rawdataMode = mode) } },
                        label = label,
                    )
                }
            }
            Text(
                "Requires FDL2 rawdata support; turn off if writes stall.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = dividerColor)

            // 4. Hex stub mode
            GlassSectionLabel("Loader & Stubs")
            Text("No-Verify Stub (exec_addr)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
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

            HorizontalDivider(color = dividerColor)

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

            HorizontalDivider(color = dividerColor)

            // 3. Timeout
            GlassSectionLabel("Transfer & Timing")
            Text("USB Timeout (--timeout ms)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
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

            HorizontalDivider(color = dividerColor)

            // 4. Step size
            Text("Transfer Step Size (--step)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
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

            HorizontalDivider(color = dividerColor)

            // 5. Default read-only ending (strictly Reset / Power Off)
            GlassSectionLabel("Post-Session Ending")
            Text(
                "Default Post-Session Ending (Read-Only)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SessionArgs.Ending.entries.filterNot { it.writeOnly }.forEach { en ->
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
                    kickToText = "2"
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset Session Options")
            }
        }
    }
}
