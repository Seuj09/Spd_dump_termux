package io.github.seuj09.spdhost.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

/** Default corner radius constants retained for static callers; dynamic styling uses [LocalGlassShapes]. */
object GlassRadius {
    val Card = 26.dp
    val Bento = 24.dp
    val Sheet = 28.dp
    val Dialog = 26.dp
    val Inner = 18.dp
    val Button = 28.dp
    val IconTile = 16.dp
    val Dock = 32.dp
    val TopBar = 22.dp
}

val GlassCardShape = RoundedCornerShape(GlassRadius.Card)
val GlassBentoShape = RoundedCornerShape(GlassRadius.Bento)
val GlassSheetShape = RoundedCornerShape(topStart = GlassRadius.Sheet, topEnd = GlassRadius.Sheet)
val GlassDialogShape = RoundedCornerShape(GlassRadius.Dialog)
val GlassInnerShape = RoundedCornerShape(GlassRadius.Inner)
val GlassButtonShape = RoundedCornerShape(GlassRadius.Button)
val GlassIconTileShape = RoundedCornerShape(GlassRadius.IconTile)

@Composable
internal fun rememberGlassHaptic(): () -> Unit {
    val enabled = LocalHapticsEnabled.current
    val haptic = LocalHapticFeedback.current
    return remember(enabled, haptic) {
        {
            if (enabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }
}

/** Tactile scale on press; skipped cleanly when reduced/off motion is active. */
fun Modifier.glassPressScale(interactionSource: MutableInteractionSource, enabled: Boolean = true): Modifier = composed {
    val motion = LocalMotionConfig.current
    if (!motion.allowPressScale) return@composed this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = motion.pressSpringSpec(),
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Retained for call-site compatibility. Backdrop blur is retired in favor of
 * crisp solid tonal surfaces (Expressive) and hairline cards (Minimal Obsidian).
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.modalBlurBackdrop(active: Boolean): Modifier = this

/** Animated reveal/collapse for banners, search panels, and pickers. */
@Composable
fun GlassReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val motion = LocalMotionConfig.current
    if (!motion.isEnabled) {
        if (visible) {
            Box(modifier = modifier) { content() }
        }
        return
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.tweenSpec(180)) + expandVertically(motion.tweenSpec(220)),
        exit = fadeOut(motion.tweenSpec(150)) + shrinkVertically(motion.tweenSpec(180)),
    ) {
        content()
    }
}

/**
 * Crisp hairline border tuned for Expressive and Minimal Obsidian.
 * Replaces retired faux-glass specular gradients.
 */
@Composable
fun glassSpecularBorder(accent: Color? = null, strong: Boolean = false): BorderStroke {
    val exp = LocalExpressiveColors.current
    val style = LocalUiStyle.current
    val borderColor = when {
        accent != null -> accent.copy(alpha = if (strong) 0.55f else 0.36f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surfaceBorder
        else -> exp.surfaceBorder.copy(alpha = if (strong) 0.72f else 0.45f)
    }
    return BorderStroke(1.dp, borderColor)
}

/** Full-bleed crisp solid canvas backdrop with zero blur or ambient orbs. */
@Composable
fun SpdhostBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val exp = LocalExpressiveColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(exp.canvas),
        content = content,
    )
}

/** Compatibility alias for [SpdhostBackdrop]. */
@Composable
fun GlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = SpdhostBackdrop(modifier = modifier, content = content)

/** Airy unboxed top header: bold display title left, compact status/action pills right. */
@Composable
fun GlassTopBar(
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides cs.onBackground) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(modifier = Modifier.weight(1f)) { title() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = actions,
            )
        }
    }
}

/** Compatibility alias for [GlassTopBar]. */
@Composable
fun GlassTopAppBar(
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) = GlassTopBar(title = title, actions = actions, modifier = modifier)

/**
 * Primary surface container:
 * - Expressive: crisp solid tonal card (`24.dp`–`28.dp` corners, zero glare).
 * - Minimal Obsidian: crisp flat `#13181A` card with `1.dp` `#222A2D` border (`20.dp` corners).
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = LocalGlassShapes.current.card,
    accent: Color? = null,
    contentPadding: Dp = LocalUiDensity.current.cardPadding,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val density = LocalUiDensity.current
    val cs = MaterialTheme.colorScheme

    val containerColor = when {
        style == UiStyle.MINIMAL_OBSIDIAN && accent != null ->
            lerp(exp.surface, accent, if (isDark) 0.08f else 0.06f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surface
        accent != null -> lerp(exp.surface, accent, if (isDark) 0.14f else 0.10f)
        else -> exp.surface
    }
    val border = when {
        style == UiStyle.MINIMAL_OBSIDIAN ->
            BorderStroke(1.dp, accent?.copy(alpha = 0.42f) ?: exp.surfaceBorder)
        accent != null -> BorderStroke(1.dp, accent.copy(alpha = 0.28f))
        else -> null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = cs.onSurface,
        border = border,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(density.cardSpacing),
            content = content,
        )
    }
}

/** Primary pill action button with crisp solid fill and guaranteed readable contrast. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = UiAppearance.deriveOnColor(accent),
    shape: Shape = LocalGlassShapes.current.button,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = LocalUiDensity.current.buttonHorizontalPadding,
        vertical = LocalUiDensity.current.buttonVerticalPadding,
    ),
    content: @Composable RowScope.() -> Unit,
) {
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val interaction = remember { MutableInteractionSource() }
    val bgColor = if (enabled) accent else accent.copy(alpha = 0.32f)
    val fgColor = if (enabled) contentColor else contentColor.copy(alpha = 0.55f)

    Surface(
        modifier = modifier
            .glassPressScale(interaction, enabled)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = shape,
        color = bgColor,
        contentColor = fgColor,
    ) {
        CompositionLocalProvider(LocalContentColor provides fgColor) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = density.buttonMinHeight)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Secondary pill button: soft tonal container in Expressive, hairline-bordered in Minimal Obsidian. */
@Composable
fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    shape: Shape = LocalGlassShapes.current.button,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = (LocalUiDensity.current.buttonHorizontalPadding - 2.dp).coerceAtLeast(12.dp),
        vertical = (LocalUiDensity.current.buttonVerticalPadding - 1.dp).coerceAtLeast(8.dp),
    ),
    content: @Composable RowScope.() -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val bg = when {
        style == UiStyle.MINIMAL_OBSIDIAN ->
            if (accent != null) lerp(exp.surface, accent, if (isDark) 0.12f else 0.08f) else exp.surface
        accent != null -> lerp(cs.surfaceContainerHigh, accent, if (isDark) 0.18f else 0.12f)
        else -> cs.surfaceContainerHigh
    }
    val borderColor = when {
        !enabled -> exp.surfaceBorder.copy(alpha = 0.45f)
        accent != null -> accent.copy(alpha = if (style == UiStyle.MINIMAL_OBSIDIAN) 0.50f else 0.35f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surfaceBorder
        else -> cs.outlineVariant.copy(alpha = 0.65f)
    }
    val fgBase = accent ?: cs.onSurface
    val fg = fgBase.copy(alpha = if (enabled) 1f else 0.48f)

    Surface(
        modifier = modifier
            .glassPressScale(interaction, enabled)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = shape,
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, borderColor),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = (density.buttonMinHeight - 2.dp).coerceAtLeast(38.dp))
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Pill choice/filter chip with crisp active contrast across both styles. */
@Composable
fun GlassChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    leadingIcon: ImageVector? = null,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val targetBg = when {
        style == UiStyle.MINIMAL_OBSIDIAN && selected ->
            accent.copy(alpha = if (isDark) 0.18f else 0.14f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surface
        selected -> accent
        else -> exp.surface
    }
    val targetRim = when {
        style == UiStyle.MINIMAL_OBSIDIAN && selected -> accent.copy(alpha = 0.56f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surfaceBorder
        selected -> Color.Transparent
        else -> exp.surfaceBorder.copy(alpha = 0.50f)
    }
    val targetFg = when {
        !enabled -> cs.onSurfaceVariant.copy(alpha = 0.48f)
        style == UiStyle.MINIMAL_OBSIDIAN && selected -> accent
        style == UiStyle.MINIMAL_OBSIDIAN -> cs.onSurfaceVariant
        selected -> UiAppearance.deriveOnColor(accent)
        else -> cs.onSurface
    }

    val colorSpec = motion.tweenSpec<Color>(160)
    val bg by animateColorAsState(targetBg, colorSpec, label = "chipBg")
    val rim by animateColorAsState(targetRim, colorSpec, label = "chipRim")
    val fg by animateColorAsState(targetFg, colorSpec, label = "chipFg")

    Surface(
        modifier = modifier
            .glassPressScale(interaction, enabled)
            .clip(shapes.chipShape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                enabled = enabled,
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
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            }
            Text(
                text = label,
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Pill/rounded text input tuned for Expressive and Minimal Obsidian. */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme
    val fieldShape = if (style == UiStyle.EXPRESSIVE && singleLine) {
        RoundedCornerShape(24.dp)
    } else {
        shapes.inner
    }
    val container = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        cs.surfaceContainerLow
    } else {
        exp.surface
    }
    val unfocusedBorder = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        exp.surfaceBorder
    } else {
        cs.outlineVariant
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        enabled = enabled,
        shape = fieldShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = cs.onSurface,
            unfocusedTextColor = cs.onSurface,
            disabledTextColor = cs.onSurface.copy(alpha = 0.55f),
            errorTextColor = cs.onSurface,
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container.copy(alpha = 0.55f),
            errorContainerColor = container,
            focusedLabelColor = cs.primary,
            unfocusedLabelColor = cs.onSurfaceVariant,
            errorLabelColor = cs.error,
            focusedPlaceholderColor = cs.onSurfaceVariant,
            unfocusedPlaceholderColor = cs.onSurfaceVariant,
            focusedLeadingIconColor = cs.primary,
            unfocusedLeadingIconColor = cs.onSurface,
            errorLeadingIconColor = cs.error,
            focusedTrailingIconColor = cs.onSurface,
            unfocusedTrailingIconColor = cs.onSurface,
            errorTrailingIconColor = cs.error,
            focusedSupportingTextColor = cs.onSurfaceVariant,
            unfocusedSupportingTextColor = cs.onSurfaceVariant,
            errorSupportingTextColor = cs.error,
            cursorColor = cs.primary,
            errorCursorColor = cs.error,
            unfocusedBorderColor = unfocusedBorder,
            focusedBorderColor = cs.primary,
            errorBorderColor = cs.error,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Tinted callout banner with solid tonal background and guaranteed readable contrast. */
@Composable
fun GlassBanner(
    accent: Color,
    modifier: Modifier = Modifier,
    shape: Shape = LocalGlassShapes.current.inner,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme

    val bg = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        lerp(exp.surface, accent, if (isDark) 0.11f else 0.08f)
    } else {
        lerp(exp.surface, accent, if (isDark) 0.18f else 0.14f)
    }
    val border = BorderStroke(
        width = 1.dp,
        color = accent.copy(alpha = if (style == UiStyle.MINIMAL_OBSIDIAN) 0.45f else 0.30f),
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(shape)
                        .clickable(role = Role.Button) {
                            haptic()
                            onClick()
                        }
                } else {
                    Modifier
                }
            ),
        shape = shape,
        color = bg,
        contentColor = cs.onSurface,
        border = border,
    ) {
        CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.bannerHorizontalPadding,
                        vertical = density.bannerVerticalPadding,
                    ),
                content = content,
            )
        }
    }
}

/** Compact badge pill for status indicators and short metadata tags. */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme

    val bg = when {
        accent != null -> accent.copy(alpha = if (isDark) 0.20f else 0.15f)
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surface
        else -> cs.surfaceContainerHigh
    }
    val border = when {
        style == UiStyle.MINIMAL_OBSIDIAN ->
            BorderStroke(1.dp, accent?.copy(alpha = 0.42f) ?: exp.surfaceBorder)
        accent != null -> BorderStroke(1.dp, accent.copy(alpha = 0.28f))
        else -> null
    }
    val fg = when {
        accent != null && isDark -> lerp(accent, Color.White, 0.22f)
        accent != null -> accent
        else -> cs.onSurface
    }

    Surface(
        modifier = modifier,
        shape = shapes.chipShape,
        color = bg,
        contentColor = fg,
        border = border,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Box(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
                content = content,
            )
        }
    }
}

/** Modal card container used by dialogs and full-screen overlays. */
@Composable
fun GlassModalCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val cs = MaterialTheme.colorScheme

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shapes.dialog,
        color = glassDialogContainerColor(),
        contentColor = cs.onSurface,
        border = if (style == UiStyle.MINIMAL_OBSIDIAN || accent != null) {
            BorderStroke(1.dp, accent?.copy(alpha = 0.45f) ?: exp.surfaceBorder)
        } else {
            null
        },
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding + 4.dp),
            verticalArrangement = Arrangement.spacedBy(density.cardSpacing + 2.dp),
            content = content,
        )
    }
}

/** Reusable modal dialog shell with keyboard-aware `imePadding()` and centered card. */
@Composable
fun GlassModalDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassModalCard(
                modifier = modifier.widthIn(max = 460.dp),
                accent = accent,
                content = content,
            )
        }
    }
}

/** Accessible full-width switch row with optional subtitle and haptic feedback. */
@Composable
fun GlassSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptic = rememberGlassHaptic()
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shapes.inner)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { next ->
                    haptic()
                    onCheckedChange(next)
                },
            )
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.5f),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = cs.onPrimary,
                checkedTrackColor = cs.primary,
                uncheckedThumbColor = cs.onSurfaceVariant,
                uncheckedTrackColor = cs.surfaceContainerHighest,
                uncheckedBorderColor = cs.outlineVariant,
            ),
        )
    }
}

/** Rounded-square tinted icon tile with solid tonal fill and centered icon. */
@Composable
fun GlassIconTile(
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val shapes = LocalGlassShapes.current

    val fillColor = accent.copy(alpha = if (isDark) 0.18f else 0.14f)
    val rimBorder = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, accent.copy(alpha = 0.34f))
    } else {
        null
    }

    Surface(
        modifier = modifier.size(size),
        shape = shapes.iconTile,
        color = fillColor,
        border = rimBorder,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Expressive / Minimal Obsidian bento action card.
 * - `tall = true`: prominent asymmetric bento card (top circular icon badge + bottom display title).
 * - `tall = false` with `trailingTag != null`: full-width horizontal pill card (`Chip UID` + `read only`).
 * - `tall = false` without `trailingTag`: compact tonal pill or flat text-only Obsidian card.
 */
@Composable
fun BentoActionCard(
    title: String,
    subtitle: String? = null,
    containerColor: Color,
    contentColor: Color,
    icon: ImageVector? = null,
    trailingTag: String? = null,
    tall: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val interaction = remember { MutableInteractionSource() }

    val cardShape = if (style == UiStyle.EXPRESSIVE && !tall && subtitle == null && icon == null) {
        RoundedCornerShape(26.dp)
    } else {
        shapes.bento
    }
    val border = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, exp.surfaceBorder)
    } else {
        null
    }
    val contentAlpha = if (enabled) 1f else 0.48f

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .glassPressScale(interaction, enabled)
            .clip(cardShape)
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = cardShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            if (tall) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = if (density.tileMinHeight < 96.dp) 138.dp else 156.dp)
                        .padding(density.tilePadding + 2.dp)
                        .graphicsLayer { alpha = contentAlpha },
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (icon != null) {
                            Surface(
                                modifier = Modifier.size(44.dp),
                                shape = CircleShape,
                                color = contentColor,
                                contentColor = containerColor,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = containerColor,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                        if (!trailingTag.isNullOrBlank()) {
                            Text(
                                text = trailingTag,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = contentColor.copy(alpha = 0.78f),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            color = contentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = contentColor.copy(alpha = 0.75f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else if (!trailingTag.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 64.dp)
                        .padding(horizontal = density.tilePadding + 4.dp, vertical = density.tilePadding)
                        .graphicsLayer { alpha = contentAlpha },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = contentColor.copy(alpha = 0.74f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Text(
                        text = trailingTag,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = contentColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = if (subtitle != null) 84.dp else 72.dp)
                        .padding(horizontal = density.tilePadding + 2.dp, vertical = density.tilePadding)
                        .graphicsLayer { alpha = contentAlpha },
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = title,
                            style = if (style == UiStyle.EXPRESSIVE) {
                                MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = DisplayFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                )
                            } else {
                                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            },
                            color = contentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = contentColor.copy(alpha = 0.70f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 4-stage BROM boot pipeline stepper (`BROM`, `FDL1`, `FDL2`, `READY`).
 * `activeStage`: 0 = BROM, 1 = FDL1, 2 = FDL2, 3 = READY, <0 = idle.
 */
@Composable
fun BromPipelineStepper(
    activeStage: Int,
    isError: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotionConfig.current
    val sem = LocalSpdhostColors.current
    val stages = remember { listOf("BROM", "FDL1", "FDL2", "READY") }
    val clamped = activeStage.coerceIn(-1, stages.lastIndex)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        stages.forEachIndexed { idx, label ->
            val reached = idx <= clamped
            val errored = isError && idx == clamped.coerceAtLeast(0)
            val targetBar = when {
                errored -> sem.danger
                reached -> activeColor
                else -> inactiveColor
            }
            val barColor by animateColorAsState(
                targetValue = targetBar,
                animationSpec = motion.tweenSpec(200),
                label = "bromStageBar$idx",
            )
            val textColor = when {
                errored -> sem.danger
                reached -> labelColor
                else -> labelColor.copy(alpha = 0.62f)
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape)
                        .background(barColor),
                )
                Text(
                    text = label,
                    color = textColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (reached) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = 0.5.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Centered Minimal Obsidian circular status ring with downward BROM arrow.
 * - Standby: crisp 90° top-right accent arc.
 * - Busy: smooth rotating sweep arc (respects reduced/off motion).
 * - Active/Connected: full accent ring.
 */
@Composable
fun MinimalStatusRing(
    active: Boolean,
    busy: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val cs = MaterialTheme.colorScheme
    val trackColor = if (isDark) Color(0xFF253035) else Color(0xFFD5DDE0)
    val arrowColor = if (active) accent else cs.onSurface

    val sweepStart = if (busy && motion.allowPulse) {
        val transition = rememberInfiniteTransition(label = "minimalStatusRing")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = motion.durationMs(1250).coerceAtLeast(450),
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ringRotation",
        )
        angle - 90f
    } else {
        -90f
    }

    val sweepAngle = when {
        busy -> 115f
        active -> 360f
        else -> 90f
    }

    Box(
        modifier = modifier.size(112.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ringStroke = 5.dp.toPx()
            val inset = ringStroke / 2f
            val arcSize = Size(size.width - ringStroke, size.height - ringStroke)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = ringStroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = accent,
                startAngle = sweepStart,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = ringStroke, cap = StrokeCap.Round),
            )

            // Crisp centered downward arrow matching the Minimal Obsidian concept.
            val cx = size.width / 2f
            val cy = size.height / 2f
            val arrowStroke = 3.2.dp.toPx()
            val stemTop = cy - size.height * 0.19f
            val stemBottom = cy + size.height * 0.17f
            val wing = size.width * 0.145f

            drawLine(
                color = arrowColor,
                start = Offset(cx, stemTop),
                end = Offset(cx, stemBottom),
                strokeWidth = arrowStroke,
                cap = StrokeCap.Round,
            )
            val chevron = Path().apply {
                moveTo(cx - wing, stemBottom - wing * 0.85f)
                lineTo(cx, stemBottom)
                lineTo(cx + wing, stemBottom - wing * 0.85f)
            }
            drawPath(
                path = chevron,
                color = arrowColor,
                style = Stroke(
                    width = arrowStroke,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/** Tappable Bento action tile retained for backward compatibility across existing tabs/sheets. */
@Composable
fun BentoActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    badge: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val shape = shapes.bento

    val containerColor = when {
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.surface
        enabled -> lerp(exp.surface, accent, if (isDark) 0.12f else 0.08f)
        else -> exp.surface
    }
    val border = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, if (enabled) exp.surfaceBorder else exp.surfaceBorder.copy(alpha = 0.55f))
    } else {
        null
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .glassPressScale(interaction, enabled)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = if (motion.allowPressScale) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic()
                    onClick()
                },
            ),
        shape = shape,
        color = containerColor,
        contentColor = cs.onSurface,
        border = border,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = density.tileMinHeight)
                .padding(density.tilePadding)
                .graphicsLayer { alpha = if (enabled) 1f else 0.50f },
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                GlassIconTile(
                    icon = icon,
                    accent = accent,
                    size = 38.dp,
                    iconSize = 20.dp,
                )
                if (!badge.isNullOrBlank()) {
                    GlassPill(accent = accent) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Full-width pill segmented control with animated selection thumb and single-line labels. */
@Composable
fun GlassSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val isDark = LocalIsDarkTheme.current
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)

    val trackColor = exp.surface
    val trackBorder = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, exp.surfaceBorder)
    } else {
        null
    }

    val thumbColor = when {
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.navActivePill
        isDark -> Color(0xFFECEFE8)
        else -> Color(0xFF141F06)
    }
    val thumbBorder = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, exp.navActiveText.copy(alpha = 0.32f))
    } else {
        null
    }
    val selectedFg = when {
        style == UiStyle.MINIMAL_OBSIDIAN -> exp.navActiveText
        isDark -> Color(0xFF111E04)
        else -> Color(0xFFFFFFFF)
    }
    val unselectedFg = cs.onSurfaceVariant

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = trackColor,
        border = trackBorder,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .height(40.dp),
        ) {
            val segmentWidth = maxWidth / items.size
            val thumbOffset by animateDpAsState(
                targetValue = segmentWidth * safeIndex,
                animationSpec = motion.springSpec(),
                label = "segmentedThumbOffset",
            )

            Surface(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(segmentWidth)
                    .fillMaxHeight(),
                shape = CircleShape,
                color = thumbColor,
                border = thumbBorder,
            ) {}

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { idx, label ->
                    val isSelected = idx == safeIndex
                    val interaction = remember { MutableInteractionSource() }
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) selectedFg else unselectedFg,
                        animationSpec = motion.tweenSpec(180),
                        label = "segmentedFg",
                    )

                    val segHorizontalPad = if (items.size >= 3) 4.dp else 8.dp
                    val segFontSize = if (items.size >= 3) 12.5.sp else 13.5.sp

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .semantics { selected = isSelected }
                            .clickable(
                                interactionSource = interaction,
                                indication = if (motion.allowPressScale) null else LocalIndication.current,
                                role = Role.Tab,
                                onClick = {
                                    if (!isSelected) haptic()
                                    onSelect(idx)
                                },
                            )
                            .padding(horizontal = segHorizontalPad),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = fg,
                            style = MaterialTheme.typography.labelLarge,
                            fontSize = segFontSize,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Circular status indicator dot with a subtle breathing halo when [pulsing] is
 * true and motion is not reduced or disabled.
 */
@Composable
fun PulsingStatusDot(
    color: Color,
    pulsing: Boolean = false,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotionConfig.current
    val containerSize = size + 6.dp
    Box(
        modifier = modifier.size(containerSize),
        contentAlignment = Alignment.Center,
    ) {
        if (pulsing && motion.allowPulse) {
            val cycleMs = motion.durationMs(1100).coerceAtLeast(300)
            val transition = rememberInfiniteTransition(label = "pulsingStatusDot")
            val haloScale by transition.animateFloat(
                initialValue = 1.0f,
                targetValue = 1.85f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = cycleMs, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dotHaloScale",
            )
            val haloAlpha by transition.animateFloat(
                initialValue = 0.52f,
                targetValue = 0.10f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = cycleMs, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dotHaloAlpha",
            )
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = haloScale
                        scaleY = haloScale
                        alpha = haloAlpha
                    }
                    .background(color, CircleShape),
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .background(color, CircleShape),
        )
    }
}

/** Tracked uppercase section label for grouping cards and settings. */
@Composable
fun GlassSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(Locale.ROOT),
        modifier = modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

data class NavDockItem(
    val label: String,
    val icon: ImageVector? = null,
    val badge: Boolean = false,
)

/**
 * Floating text-only pill bottom navigation bar (`Device | Flash | Dumps | Settings`).
 * Styled per active [UiStyle]: solid olive/lime pill in Expressive, subtle emerald
 * pill with hairline dock border in Minimal Obsidian.
 */
@Composable
fun GlassFloatingNavBar(
    items: List<NavDockItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val motion = LocalMotionConfig.current
    val haptic = rememberGlassHaptic()

    val dockBorder = if (style == UiStyle.MINIMAL_OBSIDIAN) {
        BorderStroke(1.dp, exp.surfaceBorder)
    } else {
        null
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = CircleShape,
        color = exp.navContainer,
        border = dockBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val activeBg by animateColorAsState(
                    targetValue = if (isSelected) exp.navActivePill else Color.Transparent,
                    animationSpec = motion.tweenSpec(180),
                    label = "dockActiveBg$idx",
                )
                val fg by animateColorAsState(
                    targetValue = if (isSelected) exp.navActiveText else exp.navInactiveText,
                    animationSpec = motion.tweenSpec(180),
                    label = "dockFg$idx",
                )

                Surface(
                    shape = CircleShape,
                    color = activeBg,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .glassPressScale(interaction)
                        .clip(CircleShape)
                        .semantics { selected = isSelected }
                        .clickable(
                            interactionSource = interaction,
                            indication = if (motion.allowPressScale) null else LocalIndication.current,
                            role = Role.Tab,
                            onClick = {
                                if (!isSelected) haptic()
                                onSelect(idx)
                            },
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.badge) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(exp.navActiveText, CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun glassSheetContainerColor(): Color {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val cs = MaterialTheme.colorScheme
    return if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surface else cs.surfaceContainerLow
}

@Composable
fun glassDialogContainerColor(): Color {
    val style = LocalUiStyle.current
    val exp = LocalExpressiveColors.current
    val cs = MaterialTheme.colorScheme
    return if (style == UiStyle.MINIMAL_OBSIDIAN) exp.surface else cs.surfaceContainer
}
