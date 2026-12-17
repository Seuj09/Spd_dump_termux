package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val QuickHueSwatches = listOf(
    "#4ADE80",
    "#14B8A6",
    "#22D3EE",
    "#3B82F6",
    "#8B5CF6",
    "#EC4899",
    "#FB7185",
    "#F97316",
    "#FBBF24",
    "#E2E8F0",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppearanceStudioSheet(
    appearance: UiAppearance,
    onUpdate: (UiAppearance) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current

    var sectionIdx by rememberSaveable { mutableIntStateOf(0) }
    var hexText by rememberSaveable { mutableStateOf(appearance.customAccentHex) }
    var previewToggled by remember { mutableStateOf(true) }

    LaunchedEffect(appearance.customAccentHex) {
        if (UiAppearance.normalizeHex(hexText) != appearance.customAccentHex) {
            hexText = appearance.customAccentHex
        }
    }

    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = shapes.sheet,
        containerColor = glassSheetContainerColor(),
        contentColor = cs.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Appearance",
                        style = MaterialTheme.typography.titleLarge,
                        color = cs.onSurface,
                    )
                    val accentLabel = when (appearance.accentMode) {
                        AccentMode.PRESET -> appearance.accentPreset.label
                        AccentMode.CUSTOM_HEX -> appearance.customAccentHex
                        AccentMode.MATERIAL_YOU -> AccentMode.MATERIAL_YOU.label
                    }
                    Text(
                        text = "${appearance.canvas.label} · $accentLabel · ${appearance.glassIntensity.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close appearance studio",
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            // Sticky live mini-preview card
            LiveAppearancePreview(
                appearance = appearance,
                chipSelected = previewToggled,
                onToggleChip = { previewToggled = !previewToggled },
            )

            // Section selector
            GlassSegmentedControl(
                items = listOf("Theme", "Glass", "Motion"),
                selectedIndex = sectionIdx,
                onSelect = { sectionIdx = it },
            )

            // Active panel content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (sectionIdx) {
                    0 -> ThemePanel(
                        appearance = appearance,
                        dynamicSupported = dynamicSupported,
                        hexText = hexText,
                        onHexTextChange = { raw ->
                            val filtered = raw.take(7)
                            hexText = filtered
                            val normalized = UiAppearance.normalizeHex(filtered)
                            if (normalized != null) {
                                onUpdate(
                                    appearance.copy(
                                        accentMode = AccentMode.CUSTOM_HEX,
                                        customAccentHex = normalized,
                                    )
                                )
                            }
                        },
                        onDoneHex = { focusManager.clearFocus() },
                        onUpdate = onUpdate,
                    )
                    1 -> GlassPanel(
                        appearance = appearance,
                        onUpdate = onUpdate,
                    )
                    else -> MotionPanel(
                        appearance = appearance,
                        onUpdate = onUpdate,
                    )
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassOutlinedButton(
                    onClick = onReset,
                    enabled = appearance != UiAppearance.Default,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Reset defaults",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Done",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveAppearancePreview(
    appearance: UiAppearance,
    chipSelected: Boolean,
    onToggleChip: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    GlassCard(accent = cs.primary) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandLogo(size = 28.dp)
                Text(
                    text = "spdhost",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                PulsingStatusDot(color = cs.primary, pulsing = true)
            }
            GlassPill(accent = cs.primary) {
                Text(
                    text = "${appearance.cornerStyle.label} · ${appearance.density.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassButton(
                onClick = onToggleChip,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "Action",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            GlassOutlinedButton(
                onClick = onToggleChip,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "Secondary",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            GlassChip(
                selected = chipSelected,
                onClick = onToggleChip,
                label = appearance.motionPreset.label,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemePanel(
    appearance: UiAppearance,
    dynamicSupported: Boolean,
    hexText: String,
    onHexTextChange: (String) -> Unit,
    onDoneHex: () -> Unit,
    onUpdate: (UiAppearance) -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Canvas")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeCanvas.entries.forEach { canvas ->
                CanvasSwatchChip(
                    canvas = canvas,
                    selected = appearance.canvas == canvas,
                    onClick = { onUpdate(appearance.copy(canvas = canvas)) },
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Accent mode")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AccentMode.entries.forEach { mode ->
                val enabled = mode != AccentMode.MATERIAL_YOU || dynamicSupported
                GlassChip(
                    selected = appearance.accentMode == mode,
                    enabled = enabled,
                    onClick = { onUpdate(appearance.copy(accentMode = mode)) },
                    label = mode.label,
                )
            }
        }
        if (!dynamicSupported) {
            Text(
                text = "Wallpaper colors require Android 12 or newer.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }

    when (appearance.accentMode) {
        AccentMode.PRESET -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassSectionLabel("Preset swatches")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccentPreset.entries.forEach { preset ->
                        AccentSwatchChip(
                            label = preset.label,
                            color = UiAppearance.parseColor(preset.hex) ?: cs.primary,
                            selected = appearance.accentPreset == preset,
                            onClick = {
                                onUpdate(
                                    appearance.copy(
                                        accentMode = AccentMode.PRESET,
                                        accentPreset = preset,
                                    )
                                )
                            },
                        )
                    }
                }
            }
        }

        AccentMode.CUSTOM_HEX -> {
            val parsed = UiAppearance.parseColor(hexText)
            val isError = hexText.isNotBlank() && parsed == null
            val swatchColor = parsed ?: UiAppearance.parseColor(appearance.customAccentHex) ?: cs.primary

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassSectionLabel("Custom HEX")
                GlassTextField(
                    value = hexText,
                    onValueChange = onHexTextChange,
                    label = "Accent HEX",
                    placeholder = "#4ADE80",
                    isError = isError,
                    supportingText = if (isError) {
                        "Use #RRGGBB (example: #22D3EE)"
                    } else {
                        "Contrast adjusts automatically for light and dark canvases."
                    },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(1.dp, cs.outline, CircleShape),
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onDoneHex() }),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QuickHueSwatches.forEach { hex ->
                        val color = UiAppearance.parseColor(hex) ?: cs.primary
                        val selected = appearance.customAccentHex.equals(hex, ignoreCase = true)
                        QuickHueDot(
                            hex = hex,
                            color = color,
                            selected = selected,
                            onClick = {
                                onHexTextChange(hex)
                            },
                        )
                    }
                }
            }
        }

        AccentMode.MATERIAL_YOU -> {
            Text(
                text = if (dynamicSupported) {
                    "Uses your Android wallpaper accent on the selected canvas."
                } else {
                    "Wallpaper colors require Android 12 or newer."
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlassPanel(
    appearance: UiAppearance,
    onUpdate: (UiAppearance) -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Glass intensity")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassIntensity.entries.forEach { level ->
                GlassChip(
                    selected = appearance.glassIntensity == level,
                    onClick = { onUpdate(appearance.copy(glassIntensity = level)) },
                    label = level.label,
                )
            }
        }
        val description = when (appearance.glassIntensity) {
            GlassIntensity.OFF -> "Flat canvas with no blur or backdrop glow."
            GlassIntensity.SUBTLE -> "Light frost with low backdrop tint."
            GlassIntensity.BALANCED -> "Standard frosted surfaces and backdrop glow."
            GlassIntensity.FROSTED -> "Stronger frost and deeper modal blur."
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Corner style")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CornerStyle.entries.forEach { style ->
                GlassChip(
                    selected = appearance.cornerStyle == style,
                    onClick = { onUpdate(appearance.copy(cornerStyle = style)) },
                    label = style.label,
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Layout density")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            UiDensity.entries.forEach { density ->
                GlassChip(
                    selected = appearance.density == density,
                    onClick = { onUpdate(appearance.copy(density = density)) },
                    label = density.label,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionPanel(
    appearance: UiAppearance,
    onUpdate: (UiAppearance) -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Animation preset")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MotionPreset.entries.forEach { preset ->
                GlassChip(
                    selected = appearance.motionPreset == preset,
                    onClick = { onUpdate(appearance.copy(motionPreset = preset)) },
                    label = preset.label,
                )
            }
        }
        val motionNote = when (appearance.motionPreset) {
            MotionPreset.SNAPPY -> "Faster springs and shorter transitions."
            MotionPreset.SMOOTH -> "Balanced transitions and subtle press scale."
            MotionPreset.BOUNCY -> "Livelier spring curves on controls."
            MotionPreset.REDUCED -> "Shorter fades, no pulse or press scale, ripple on."
            MotionPreset.OFF -> "Instant transitions with ripple feedback."
        }
        Text(
            text = motionNote,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Speed")
        val speedEnabled = appearance.motionPreset != MotionPreset.OFF
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MotionSpeed.entries.forEach { speed ->
                GlassChip(
                    selected = appearance.motionSpeed == speed,
                    enabled = speedEnabled,
                    onClick = { onUpdate(appearance.copy(motionSpeed = speed)) },
                    label = speed.label,
                )
            }
        }
    }

    GlassSwitchRow(
        title = "Haptic feedback",
        subtitle = "Subtle tap feedback on buttons and toggles",
        checked = appearance.hapticsEnabled,
        onCheckedChange = { onUpdate(appearance.copy(hapticsEnabled = it)) },
    )
}

@Composable
private fun CanvasSwatchChip(
    canvas: ThemeCanvas,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shapes = LocalGlassShapes.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val isDark = LocalIsDarkTheme.current
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val bg = when {
        selected -> cs.primary.copy(alpha = 0.24f)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> cs.surfaceContainerHigh
    }
    val rim = if (selected) cs.primary.copy(alpha = 0.65f) else cs.outlineVariant
    val fg = if (selected && !isDark) cs.primary else cs.onSurface

    val swatchBrush = when (canvas) {
        ThemeCanvas.AMOLED -> Brush.linearGradient(listOf(Color(0xFF000000), Color(0xFF14181D)))
        ThemeCanvas.MIDNIGHT_NAVY -> Brush.linearGradient(listOf(Color(0xFF070D1A), Color(0xFF18243E)))
        ThemeCanvas.SLATE_DARK -> Brush.linearGradient(listOf(Color(0xFF111418), Color(0xFF2C333C)))
        ThemeCanvas.WARM_PAPER -> Brush.linearGradient(listOf(Color(0xFFF7F3EC), Color(0xFFE2DBCE)))
        ThemeCanvas.LIGHT -> Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E9E6)))
        ThemeCanvas.SYSTEM -> Brush.horizontalGradient(listOf(Color(0xFF111418), Color(0xFFF8FAF9)))
    }

    Surface(
        modifier = Modifier
            .glassPressScale(interaction)
            .clip(shapes.chipShape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = shapes.chipShape,
        color = bg,
        border = BorderStroke(1.dp, rim),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = density.chipHorizontalPadding,
                vertical = density.chipVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(swatchBrush)
                    .border(1.dp, cs.outline, CircleShape),
            )
            Text(
                text = canvas.label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun AccentSwatchChip(
    label: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shapes = LocalGlassShapes.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val isDark = LocalIsDarkTheme.current
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val bg = when {
        selected -> color.copy(alpha = if (isDark) 0.24f else 0.16f)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> cs.surfaceContainerHigh
    }
    val rim = if (selected) color.copy(alpha = 0.72f) else cs.outlineVariant
    val checkTint = UiAppearance.deriveOnColor(color)

    Surface(
        modifier = Modifier
            .glassPressScale(interaction)
            .clip(shapes.chipShape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = shapes.chipShape,
        color = bg,
        border = BorderStroke(1.dp, rim),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = density.chipHorizontalPadding,
                vertical = density.chipVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, cs.outline.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = checkTint,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            Text(
                text = label,
                color = cs.onSurface,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun QuickHueDot(
    hex: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalMotionConfig.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(30.dp)
            .glassPressScale(interaction)
            .clip(CircleShape)
            .background(color)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) cs.onSurface else cs.outline.copy(alpha = 0.55f),
                shape = CircleShape,
            )
            .semantics {
                this.selected = selected
                contentDescription = "Color $hex"
            }
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = UiAppearance.deriveOnColor(color),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}
