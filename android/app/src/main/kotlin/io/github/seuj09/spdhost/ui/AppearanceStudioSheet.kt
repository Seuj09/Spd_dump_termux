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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val QuickHueSwatches = listOf(
    "#C6F378",
    "#3CE582",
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
                    Text(
                        text = appearance.summaryText(),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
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

            // Live mini-preview reflecting active style & palette
            LiveAppearancePreview(appearance = appearance)

            // 3 streamlined sections
            GlassSegmentedControl(
                items = listOf("Style & Theme", "Color", "Motion"),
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
                    0 -> StyleAndThemePanel(
                        appearance = appearance,
                        onUpdate = onUpdate,
                    )
                    1 -> ColorPanel(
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
                    else -> MotionAndDensityPanel(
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
                        text = "Reset",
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
private fun LiveAppearancePreview(appearance: UiAppearance) {
    val exp = LocalExpressiveColors.current
    val cs = MaterialTheme.colorScheme
    val isObsidian = appearance.uiStyle == UiStyle.MINIMAL_OBSIDIAN

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (isObsidian) 18.dp else 22.dp),
        color = exp.canvas,
        border = BorderStroke(1.dp, exp.surfaceBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isObsidian) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = exp.surface,
                    border = BorderStroke(1.dp, exp.surfaceBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Waiting for BROM",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface,
                            )
                            Text(
                                text = "1782:4d00 · standby",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = exp.navActivePill,
                        ) {
                            Text(
                                text = "Obsidian",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = exp.navActiveText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = exp.hero,
                    contentColor = exp.onHero,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Waiting for BROM",
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                color = exp.onHero,
                            )
                            Text(
                                text = "Expressive tonal palette",
                                style = MaterialTheme.typography.labelSmall,
                                color = exp.onHero.copy(alpha = 0.80f),
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = exp.heroPrimaryPill,
                            contentColor = exp.onHeroPrimaryPill,
                        ) {
                            Text(
                                text = "Arm",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = exp.onHeroPrimaryPill,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            // Mini tonal swatch strip / dock bar preview
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isObsidian) {
                    listOf(exp.bentoRead, exp.bentoPing, exp.bentoSmoke, exp.bentoUid).forEach { swatch ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(10.dp)
                                .clip(CircleShape)
                                .background(swatch),
                        )
                    }
                } else {
                    listOf(exp.emerald, exp.amber, exp.crimson).forEach { swatch ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(swatch.copy(alpha = 0.85f)),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleAndThemePanel(
    appearance: UiAppearance,
    onUpdate: (UiAppearance) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val normalizedCanvas = appearance.canvas.normalizedForUi()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Visual style")
        GlassSegmentedControl(
            items = UiStyle.entries.map { it.label },
            selectedIndex = appearance.uiStyle.ordinal,
            onSelect = { idx ->
                onUpdate(appearance.copy(uiStyle = UiStyle.entries[idx]))
            },
        )
        Text(
            text = when (appearance.uiStyle) {
                UiStyle.EXPRESSIVE -> "Material 3 Expressive with bold display headers, tonal hero cards, and asymmetric bento actions."
                UiStyle.MINIMAL_OBSIDIAN -> "Precision dark workspace with hairline borders, status ring, and compact monospace metadata."
            },
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionLabel("Theme")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeCanvas.uiChoices.forEach { canvas ->
                CanvasSwatchChip(
                    canvas = canvas,
                    selected = normalizedCanvas == canvas,
                    onClick = { onUpdate(appearance.copy(canvas = canvas)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPanel(
    appearance: UiAppearance,
    dynamicSupported: Boolean,
    hexText: String,
    onHexTextChange: (String) -> Unit,
    onDoneHex: () -> Unit,
    onUpdate: (UiAppearance) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isMaterialYou = appearance.accentMode == AccentMode.MATERIAL_YOU && dynamicSupported

    GlassSwitchRow(
        title = "Material You (Android 12+)",
        subtitle = if (dynamicSupported) {
            "Adapt tonal hero, bento, and navigation colors from your wallpaper."
        } else {
            "Requires Android 12 or newer."
        },
        checked = isMaterialYou,
        enabled = dynamicSupported,
        onCheckedChange = { enabled ->
            onUpdate(
                appearance.copy(
                    accentMode = if (enabled) AccentMode.MATERIAL_YOU else AccentMode.PRESET,
                )
            )
        },
    )

    if (!isMaterialYou) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSectionLabel("Color source")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassChip(
                    selected = appearance.accentMode == AccentMode.PRESET,
                    onClick = { onUpdate(appearance.copy(accentMode = AccentMode.PRESET)) },
                    label = "Curated & Presets",
                )
                GlassChip(
                    selected = appearance.accentMode == AccentMode.CUSTOM_HEX,
                    onClick = { onUpdate(appearance.copy(accentMode = AccentMode.CUSTOM_HEX)) },
                    label = "Custom HEX",
                )
            }
        }

        when (appearance.accentMode) {
            AccentMode.PRESET, AccentMode.MATERIAL_YOU -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSectionLabel("Palette")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AccentPreset.entries.forEach { preset ->
                            val label = if (preset == AccentPreset.LIME) {
                                if (appearance.uiStyle == UiStyle.MINIMAL_OBSIDIAN) "Obsidian Default" else "Expressive Default"
                            } else {
                                preset.label
                            }
                            val swatchHex = if (preset == AccentPreset.LIME && appearance.uiStyle == UiStyle.MINIMAL_OBSIDIAN) {
                                "#3CE582"
                            } else {
                                preset.hex
                            }
                            AccentSwatchChip(
                                label = label,
                                color = UiAppearance.parseColor(swatchHex) ?: cs.primary,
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
                        placeholder = "#C6F378",
                        isError = isError,
                        supportingText = if (isError) {
                            "Use #RRGGBB (example: #3CE582)"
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
                                onClick = { onHexTextChange(hex) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionAndDensityPanel(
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
    val exp = LocalExpressiveColors.current
    val style = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val bg = when {
        style == UiStyle.MINIMAL_OBSIDIAN && selected -> exp.navActivePill
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surface
        selected -> cs.primary
        else -> exp.surface
    }
    val rim = when {
        style == UiStyle.MINIMAL_OBSIDIAN && selected -> exp.navActiveText.copy(alpha = 0.55f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surfaceBorder
        selected -> Color.Transparent
        else -> exp.surfaceBorder.copy(alpha = 0.55f)
    }
    val fg = when {
        style == UiStyle.MINIMAL_OBSIDIAN && selected -> exp.navActiveText
        style == UiStyle.MINIMAL_OBSIDIAN -> cs.onSurface
        selected -> UiAppearance.deriveOnColor(cs.primary)
        else -> cs.onSurface
    }

    val swatchBrush = when (canvas.normalizedForUi()) {
        ThemeCanvas.AMOLED -> Brush.linearGradient(listOf(Color(0xFF000000), Color(0xFF141814)))
        ThemeCanvas.SLATE_DARK -> Brush.linearGradient(listOf(Color(0xFF0D110E), Color(0xFF2E530B)))
        ThemeCanvas.LIGHT -> Brush.linearGradient(listOf(Color(0xFFF7F9F4), Color(0xFFB6F462)))
        else -> Brush.horizontalGradient(listOf(Color(0xFF0D110E), Color(0xFFF7F9F4)))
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
        contentColor = fg,
        border = if (rim.alpha > 0.01f) BorderStroke(1.dp, rim) else null,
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
                text = canvas.normalizedForUi().label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
    val exp = LocalExpressiveColors.current
    val style = LocalUiStyle.current
    val shapes = LocalGlassShapes.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val isDark = LocalIsDarkTheme.current
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val bg = when {
        selected -> color.copy(alpha = if (isDark) 0.24f else 0.18f)
        else -> exp.surface
    }
    val rim = when {
        selected -> color.copy(alpha = 0.72f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surfaceBorder
        else -> exp.surfaceBorder.copy(alpha = 0.55f)
    }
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
        contentColor = cs.onSurface,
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
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
