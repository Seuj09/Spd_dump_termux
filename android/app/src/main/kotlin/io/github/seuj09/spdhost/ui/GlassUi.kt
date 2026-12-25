package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
    val Card = 22.dp
    val Bento = 18.dp
    val Sheet = 26.dp
    val Dialog = 24.dp
    val Inner = 14.dp
    val Button = 14.dp
    val IconTile = 12.dp
    val Dock = 28.dp
    val TopBar = 20.dp
}

val GlassCardShape = RoundedCornerShape(GlassRadius.Card)
val GlassBentoShape = RoundedCornerShape(GlassRadius.Bento)
val GlassSheetShape = RoundedCornerShape(topStart = GlassRadius.Sheet, topEnd = GlassRadius.Sheet)
val GlassDialogShape = RoundedCornerShape(GlassRadius.Dialog)
val GlassInnerShape = RoundedCornerShape(GlassRadius.Inner)
val GlassButtonShape = RoundedCornerShape(GlassRadius.Button)
val GlassIconTileShape = RoundedCornerShape(GlassRadius.IconTile)

private data class GlassLevels(
    val enabled: Boolean,
    val fillScale: Float,
    val borderScale: Float,
    val orbScale: Float,
    val modalBlurDp: Dp,
    val orbBlurDp: Dp,
)

@Composable
private fun rememberGlassLevels(): GlassLevels {
    val liquidGlass = LocalLiquidGlass.current
    val intensity = LocalUiAppearance.current.glassIntensity
    return if (!liquidGlass || intensity == GlassIntensity.OFF) {
        GlassLevels(false, 0f, 0f, 0f, 0.dp, 0.dp)
    } else {
        when (intensity) {
            GlassIntensity.OFF -> GlassLevels(false, 0f, 0f, 0f, 0.dp, 0.dp)
            GlassIntensity.SUBTLE -> GlassLevels(true, 0.65f, 0.68f, 0.55f, 8.dp, 64.dp)
            GlassIntensity.BALANCED -> GlassLevels(true, 1.0f, 1.0f, 1.0f, 16.dp, 90.dp)
            GlassIntensity.FROSTED -> GlassLevels(true, 1.24f, 1.26f, 1.32f, 24.dp, 110.dp)
        }
    }
}

private fun Float.scaledAlpha(scale: Float): Float = (this * scale).coerceIn(0f, 1f)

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
 * Applies Android 12+ (API 31+) hardware backdrop blur to the underlying canvas
 * while a modal overlay is open and glass intensity is enabled.
 */
fun Modifier.modalBlurBackdrop(active: Boolean): Modifier = composed {
    val levels = rememberGlassLevels()
    val motion = LocalMotionConfig.current
    val target = if (active && levels.enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        levels.modalBlurDp
    } else {
        0.dp
    }
    val radius by animateDpAsState(
        targetValue = target,
        animationSpec = motion.tweenSpec(220),
        label = "modalBlur",
    )
    if (radius > 0.dp) blur(radius) else this
}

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
 * 45-degree specular border when glass is enabled, or a crisp flat hairline
 * border when glass is turned off.
 */
@Composable
fun glassSpecularBorder(accent: Color? = null, strong: Boolean = false): BorderStroke {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    if (!levels.enabled) {
        val flat = accent?.copy(alpha = if (strong) 0.44f else 0.28f) ?: MaterialTheme.colorScheme.outlineVariant
        return BorderStroke(1.dp, flat)
    }
    val bs = levels.borderScale
    val topAlpha = (if (strong) 0.40f else 0.26f).scaledAlpha(bs)
    val top = when {
        accent != null -> accent.copy(alpha = (if (isDark) topAlpha + 0.14f else 0.42f * bs).coerceIn(0f, 1f))
        isDark -> Color.White.copy(alpha = topAlpha)
        else -> Color.White.copy(alpha = 0.92f.scaledAlpha(bs))
    }
    val mid = when {
        accent != null -> accent.copy(alpha = 0.14f.scaledAlpha(bs))
        isDark -> Color.White.copy(alpha = 0.08f.scaledAlpha(bs))
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f.scaledAlpha(bs))
    }
    val lowHighlight = if (isDark) {
        Color.White.copy(alpha = 0.04f.scaledAlpha(bs))
    } else {
        Color.White.copy(alpha = 0.36f.scaledAlpha(bs))
    }
    val bounce = when {
        accent != null -> accent.copy(alpha = 0.22f.scaledAlpha(bs))
        isDark -> Color.White.copy(alpha = 0.13f.scaledAlpha(bs))
        else -> Color.White.copy(alpha = 0.72f.scaledAlpha(bs))
    }
    return BorderStroke(
        width = 1.dp,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to top,
                0.45f to mid,
                0.78f to lowHighlight,
                1.0f to bounce,
            ),
            start = Offset.Zero,
            end = Offset(600f, 600f),
        ),
    )
}

/**
 * Full-bleed canvas backdrop.
 * - Glass enabled: subtle canvas tonal depth plus accent-tinted ambient orbs.
 * - Glass off: flat solid canvas background with zero blur or orbs.
 */
@Composable
fun SpdhostBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current
    val cs = MaterialTheme.colorScheme

    val baseBrush = if (levels.enabled) {
        val tintMix = (if (isAmoled) 0.05f else if (isDark) 0.08f else 0.06f).scaledAlpha(levels.orbScale)
        val topStop = lerp(cs.background, cs.primary, tintMix)
        val midStop = lerp(cs.background, cs.surfaceContainerLow, if (isAmoled) 0.30f else 0.65f)
        val bottomStop = lerp(cs.background, cs.tertiary, tintMix * 0.85f)
        Brush.verticalGradient(listOf(topStop, midStop, bottomStop))
    } else {
        null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (baseBrush != null) Modifier.background(baseBrush)
                else Modifier.background(cs.background)
            ),
    ) {
        if (levels.enabled) {
            val os = levels.orbScale
            val topGlow = cs.primary.copy(alpha = (if (isDark) 0.19f else 0.12f).scaledAlpha(os))
            val midGlow = cs.secondary.copy(alpha = (if (isDark) 0.12f else 0.08f).scaledAlpha(os))
            val bottomGlow = cs.tertiary.copy(alpha = (if (isDark) 0.15f else 0.10f).scaledAlpha(os))
            val orbBlur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(levels.orbBlurDp) else Modifier

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 80.dp, y = (-50).dp)
                    .size(340.dp)
                    .then(orbBlur)
                    .background(
                        Brush.radialGradient(listOf(topGlow, topGlow.copy(alpha = topGlow.alpha * 0.25f), Color.Transparent)),
                        CircleShape,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = (-110).dp, y = (-20).dp)
                    .size(320.dp)
                    .then(orbBlur)
                    .background(
                        Brush.radialGradient(listOf(midGlow, midGlow.copy(alpha = midGlow.alpha * 0.25f), Color.Transparent)),
                        CircleShape,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 60.dp, y = 80.dp)
                    .size(320.dp)
                    .then(orbBlur)
                    .background(
                        Brush.radialGradient(listOf(bottomGlow, bottomGlow.copy(alpha = bottomGlow.alpha * 0.25f), Color.Transparent)),
                        CircleShape,
                    ),
            )
        }
        content()
    }
}

/** Floating frosted top bar when glass is enabled, or flat header bar when off. */
@Composable
fun GlassTopBar(
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme

    val outerMod = if (levels.enabled) {
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    } else {
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 2.dp)
    }

    val shape = if (levels.enabled) shapes.topBar else RoundedCornerShape(0.dp)
    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            if (isDark) {
                listOf(
                    cs.surfaceContainerHigh.copy(alpha = 0.68f.scaledAlpha(fs)),
                    cs.surfaceContainerLow.copy(alpha = 0.78f.scaledAlpha(fs)),
                )
            } else {
                listOf(
                    cs.surfaceContainerLowest.copy(alpha = 0.84f.scaledAlpha(fs)),
                    cs.surfaceContainerLowest.copy(alpha = 0.68f.scaledAlpha(fs)),
                )
            }
        )
    } else {
        null
    }

    Surface(
        modifier = outerMod,
        shape = shape,
        color = if (levels.enabled) Color.Transparent else cs.background,
        border = if (levels.enabled) glassSpecularBorder(strong = true) else null,
        shadowElevation = if (levels.enabled) 8.dp else 0.dp,
    ) {
        CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                    .padding(horizontal = if (levels.enabled) 12.dp else 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(modifier = Modifier.weight(1f)) { title() }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    content = actions,
                )
            }
        }
    }
}

/** Primary frosted card with specular border, or solid flat card when glass is off. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = LocalGlassShapes.current.card,
    accent: Color? = null,
    contentPadding: Dp = LocalUiDensity.current.cardPadding,
    content: @Composable ColumnScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val density = LocalUiDensity.current
    val cs = MaterialTheme.colorScheme

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        val top = when {
            accent != null && isDark -> lerp(cs.surfaceContainerHigh, accent, 0.24f).copy(alpha = 0.62f.scaledAlpha(fs))
            accent != null -> lerp(cs.surfaceContainerLowest, accent, 0.12f).copy(alpha = 0.84f.scaledAlpha(fs))
            isDark -> cs.surfaceContainerHigh.copy(alpha = 0.56f.scaledAlpha(fs))
            else -> cs.surfaceContainerLowest.copy(alpha = 0.84f.scaledAlpha(fs))
        }
        val mid = when {
            isDark -> cs.surfaceContainerLow.copy(alpha = 0.64f.scaledAlpha(fs))
            else -> cs.surfaceContainerLowest.copy(alpha = 0.70f.scaledAlpha(fs))
        }
        val bottom = when {
            isDark -> cs.surfaceContainer.copy(alpha = 0.70f.scaledAlpha(fs))
            else -> cs.surfaceContainerLow.copy(alpha = 0.78f.scaledAlpha(fs))
        }
        Brush.verticalGradient(listOf(top, mid, bottom))
    } else {
        null
    }

    val solidColor = when {
        levels.enabled -> Color.Transparent
        accent != null -> lerp(cs.surfaceContainerLow, accent, if (isDark) 0.11f else 0.08f)
        else -> cs.surfaceContainerLow
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = solidColor,
        contentColor = cs.onSurface,
        border = glassSpecularBorder(accent = accent),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(density.cardSpacing),
            content = content,
        )
    }
}

/** Primary action button with specular top highlight and motion-aware feedback. */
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
    val levels = rememberGlassLevels()
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val interaction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.45f

    val bgBrush = if (levels.enabled) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (enabled) 0.96f else 0.34f),
                accent.copy(alpha = if (enabled) 0.78f else 0.24f),
            )
        )
    } else {
        null
    }
    val border = if (levels.enabled) {
        BorderStroke(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = (if (enabled) 0.42f else 0.12f).scaledAlpha(levels.borderScale)),
                    accent.copy(alpha = (if (enabled) 0.32f else 0.10f).scaledAlpha(levels.borderScale)),
                )
            ),
        )
    } else {
        null
    }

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
        color = if (levels.enabled) Color.Transparent else accent.copy(alpha = if (enabled) 1f else 0.32f),
        border = border,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor.copy(alpha = alpha)) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = density.buttonMinHeight)
                    .then(if (bgBrush != null) Modifier.background(bgBrush) else Modifier)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Secondary translucent button with specular rim and motion-aware feedback. */
@Composable
fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    shape: Shape = LocalGlassShapes.current.button,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = (LocalUiDensity.current.buttonHorizontalPadding - 2.dp).coerceAtLeast(10.dp),
        vertical = (LocalUiDensity.current.buttonVerticalPadding - 1.dp).coerceAtLeast(7.dp),
    ),
    content: @Composable RowScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val fgBase = accent ?: cs.onSurface
    val fg = fgBase.copy(alpha = if (enabled) 1f else 0.50f)

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        val top = when {
            accent != null -> accent.copy(alpha = (if (enabled) 0.20f else 0.08f).scaledAlpha(fs))
            isDark -> Color.White.copy(alpha = (if (enabled) 0.12f else 0.05f).scaledAlpha(fs))
            else -> cs.surfaceContainerLowest.copy(alpha = (if (enabled) 0.86f else 0.52f).scaledAlpha(fs))
        }
        val bottom = when {
            accent != null -> accent.copy(alpha = (if (enabled) 0.09f else 0.03f).scaledAlpha(fs))
            isDark -> Color.White.copy(alpha = (if (enabled) 0.05f else 0.02f).scaledAlpha(fs))
            else -> cs.surfaceContainerLowest.copy(alpha = (if (enabled) 0.64f else 0.36f).scaledAlpha(fs))
        }
        Brush.verticalGradient(listOf(top, bottom))
    } else {
        null
    }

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
        color = Color.Transparent,
        border = glassSpecularBorder(accent = if (enabled) accent else null),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = (density.buttonMinHeight - 2.dp).coerceAtLeast(36.dp))
                    .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Choice/filter chip with animated selection colors and motion-aware feedback. */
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
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val targetBg = when {
        selected -> accent.copy(alpha = if (levels.enabled) 0.26f.scaledAlpha(levels.fillScale) else 0.20f)
        levels.enabled && isDark -> Color.White.copy(alpha = 0.09f.scaledAlpha(levels.fillScale))
        levels.enabled -> cs.surfaceContainerLowest.copy(alpha = 0.78f.scaledAlpha(levels.fillScale))
        else -> cs.surfaceContainerHigh
    }
    val targetRim = when {
        selected -> accent.copy(alpha = if (levels.enabled) 0.66f.scaledAlpha(levels.borderScale) else 0.48f)
        levels.enabled && isDark -> Color.White.copy(alpha = 0.20f.scaledAlpha(levels.borderScale))
        levels.enabled -> cs.outlineVariant.copy(alpha = 0.72f)
        else -> cs.outlineVariant
    }
    val targetFg = when {
        !enabled -> cs.onSurfaceVariant.copy(alpha = 0.52f)
        selected -> if (isDark) cs.onSurface else accent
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
        border = BorderStroke(1.dp, rim),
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
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Rounded text input matching the active canvas, glass, and shape tokens. */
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
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme
    val container = when {
        levels.enabled && isDark -> Color.White.copy(alpha = 0.08f.scaledAlpha(levels.fillScale))
        levels.enabled -> cs.surfaceContainerLowest.copy(alpha = 0.84f.scaledAlpha(levels.fillScale))
        else -> cs.surfaceContainerHigh
    }
    val unfocusedBorder = when {
        levels.enabled && isDark -> Color.White.copy(alpha = 0.22f.scaledAlpha(levels.borderScale))
        else -> cs.outline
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
        shape = shapes.inner,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = cs.onSurface,
            unfocusedTextColor = cs.onSurface,
            disabledTextColor = cs.onSurface.copy(alpha = 0.6f),
            errorTextColor = cs.onSurface,
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container.copy(alpha = 0.5f),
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
            focusedBorderColor = cs.primary.copy(alpha = 0.86f),
            errorBorderColor = cs.error,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Tinted callout banner adapting to every canvas and glass level. */
@Composable
fun GlassBanner(
    accent: Color,
    modifier: Modifier = Modifier,
    shape: Shape = LocalGlassShapes.current.inner,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = (if (isDark) 0.17f else 0.12f).scaledAlpha(fs)),
                accent.copy(alpha = (if (isDark) 0.06f else 0.04f).scaledAlpha(fs)),
            )
        )
    } else {
        null
    }

    val baseColor = if (levels.enabled) {
        if (isDark) {
            cs.surfaceContainerLow.copy(alpha = 0.62f.scaledAlpha(levels.fillScale))
        } else {
            cs.surfaceContainerLowest.copy(alpha = 0.80f.scaledAlpha(levels.fillScale))
        }
    } else {
        lerp(cs.surfaceContainerLow, accent, if (isDark) 0.11f else 0.09f)
    }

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
        color = baseColor,
        contentColor = cs.onSurface,
        border = glassSpecularBorder(accent = accent),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(
                    horizontal = density.bannerHorizontalPadding,
                    vertical = density.bannerVerticalPadding,
                ),
            content = content,
        )
    }
}

/** Compact badge pill used for status indicators and short tags. */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val cs = MaterialTheme.colorScheme
    val bg = when {
        accent != null -> accent.copy(alpha = if (isDark) 0.22f else 0.14f)
        levels.enabled && isDark -> Color.White.copy(alpha = 0.11f.scaledAlpha(levels.fillScale))
        else -> cs.surfaceContainerHigh
    }
    val rim = when {
        accent != null -> accent.copy(alpha = if (levels.enabled) 0.50f.scaledAlpha(levels.borderScale) else 0.30f)
        levels.enabled && isDark -> Color.White.copy(alpha = 0.22f.scaledAlpha(levels.borderScale))
        else -> cs.outlineVariant
    }
    Surface(
        modifier = modifier,
        shape = shapes.chipShape,
        color = bg,
        contentColor = cs.onSurface,
        border = BorderStroke(1.dp, rim),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/** Modal card container used by dialogs and full-screen overlays. */
@Composable
fun GlassModalCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val cs = MaterialTheme.colorScheme

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            if (isDark) {
                listOf(
                    cs.surfaceContainerHigh.copy(alpha = 0.88f.scaledAlpha(fs)),
                    cs.surfaceContainerLow.copy(alpha = 0.94f.scaledAlpha(fs)),
                )
            } else {
                listOf(
                    cs.surfaceContainerLowest.copy(alpha = 0.95f.scaledAlpha(fs)),
                    cs.surfaceContainerLow.copy(alpha = 0.92f.scaledAlpha(fs)),
                )
            }
        )
    } else {
        null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shapes.dialog,
        color = if (levels.enabled) Color.Transparent else glassDialogContainerColor(),
        contentColor = cs.onSurface,
        border = glassSpecularBorder(accent = accent, strong = true),
        shadowElevation = if (levels.enabled) 16.dp else 4.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(density.cardPadding + 4.dp),
            verticalArrangement = Arrangement.spacedBy(density.cardSpacing + 2.dp),
            content = content,
        )
    }
}

/** Reusable modal dialog shell with keyboard-aware `imePadding()` and centered glass card. */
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

/** Rounded-square tinted icon tile with accent rim and centered icon. */
@Composable
fun GlassIconTile(
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val shapes = LocalGlassShapes.current

    val fillColor = accent.copy(alpha = if (isDark) 0.18f else 0.13f)
    val rimBorder = if (levels.enabled) {
        BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = (if (isDark) 0.54f else 0.42f).scaledAlpha(levels.borderScale)),
                    accent.copy(alpha = (if (isDark) 0.22f else 0.18f).scaledAlpha(levels.borderScale)),
                )
            ),
        )
    } else {
        BorderStroke(1.dp, accent.copy(alpha = if (isDark) 0.36f else 0.28f))
    }
    val topSheen = if (levels.enabled) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = (if (isDark) 0.11f else 0.34f).scaledAlpha(levels.fillScale)),
                Color.Transparent,
            )
        )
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
            modifier = Modifier
                .fillMaxSize()
                .then(if (topSheen != null) Modifier.background(topSheen) else Modifier),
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

/** Tappable Bento action tile with icon tile, optional status badge, title, and subtitle. */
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
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val density = LocalUiDensity.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val shape = shapes.bento

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        val top = when {
            enabled && isDark -> lerp(cs.surfaceContainerHigh, accent, 0.22f).copy(alpha = 0.62f.scaledAlpha(fs))
            enabled -> lerp(cs.surfaceContainerLowest, accent, 0.12f).copy(alpha = 0.86f.scaledAlpha(fs))
            isDark -> Color.White.copy(alpha = 0.05f.scaledAlpha(fs))
            else -> cs.surfaceContainerLowest.copy(alpha = 0.72f.scaledAlpha(fs))
        }
        val mid = if (isDark) {
            cs.surfaceContainerLow.copy(alpha = 0.68f.scaledAlpha(fs))
        } else {
            cs.surfaceContainerLowest.copy(alpha = 0.76f.scaledAlpha(fs))
        }
        val bottom = if (isDark) {
            cs.surfaceContainer.copy(alpha = 0.76f.scaledAlpha(fs))
        } else {
            cs.surfaceContainerLow.copy(alpha = 0.84f.scaledAlpha(fs))
        }
        Brush.verticalGradient(listOf(top, mid, bottom))
    } else {
        null
    }

    val solidColor = when {
        levels.enabled -> Color.Transparent
        enabled -> lerp(cs.surfaceContainerLow, accent, if (isDark) 0.08f else 0.06f)
        else -> cs.surfaceContainerLow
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
        color = solidColor,
        border = glassSpecularBorder(accent = if (enabled) accent else null),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = density.tileMinHeight)
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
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

/** Full-width segmented control with animated selection thumb and single-line labels. */
@Composable
fun GlassSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)

    val trackBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            if (isDark) {
                listOf(
                    cs.surfaceContainerLow.copy(alpha = 0.84f.scaledAlpha(fs)),
                    cs.surfaceContainer.copy(alpha = 0.74f.scaledAlpha(fs)),
                )
            } else {
                listOf(
                    cs.surfaceContainerHigh.copy(alpha = 0.88f.scaledAlpha(fs)),
                    cs.surfaceContainerLowest.copy(alpha = 0.82f.scaledAlpha(fs)),
                )
            }
        )
    } else {
        null
    }

    val trackSolid = if (levels.enabled) Color.Transparent else cs.surfaceContainerHigh

    val thumbBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            listOf(
                cs.primary.copy(alpha = (if (isDark) 0.34f else 0.22f).scaledAlpha(fs)),
                cs.primary.copy(alpha = (if (isDark) 0.16f else 0.11f).scaledAlpha(fs)),
            )
        )
    } else {
        null
    }

    val thumbBorder = if (levels.enabled) {
        BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    cs.primary.copy(alpha = (if (isDark) 0.76f else 0.56f).scaledAlpha(levels.borderScale)),
                    cs.primary.copy(alpha = (if (isDark) 0.26f else 0.22f).scaledAlpha(levels.borderScale)),
                )
            ),
        )
    } else {
        BorderStroke(1.dp, cs.primary.copy(alpha = 0.46f))
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shapes.chipShape,
        color = trackSolid,
        border = glassSpecularBorder(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (trackBrush != null) Modifier.background(trackBrush) else Modifier)
                .padding(4.dp)
                .height(38.dp),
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
                shape = shapes.chipShape,
                color = if (levels.enabled) {
                    Color.Transparent
                } else {
                    cs.primary.copy(alpha = if (isDark) 0.22f else 0.16f)
                },
                border = thumbBorder,
                shadowElevation = if (levels.enabled) 4.dp else 0.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (thumbBrush != null) Modifier.background(thumbBrush) else Modifier),
                )
            }

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { idx, label ->
                    val isSelected = idx == safeIndex
                    val interaction = remember { MutableInteractionSource() }
                    val targetFg = when {
                        isSelected && isDark -> cs.onSurface
                        isSelected -> cs.onPrimaryContainer
                        else -> cs.onSurfaceVariant
                    }
                    val fg by animateColorAsState(
                        targetValue = targetFg,
                        animationSpec = motion.tweenSpec(180),
                        label = "segmentedFg",
                    )

                    val segHorizontalPad = if (items.size >= 3) 4.dp else 8.dp
                    val segFontSize = if (items.size >= 3) 12.5.sp else 13.sp

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shapes.chipShape)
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
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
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
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.8.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

data class NavDockItem(
    val label: String,
    val icon: ImageVector,
    val badge: Boolean = false,
)

/**
 * Floating island navigation dock when glass is enabled, or flat docked bar
 * when glass is off. Uses stacked icon + compact label layout so 4 tabs fit
 * cleanly on narrow 360dp displays without truncation.
 */
@Composable
fun GlassFloatingNavBar(
    items: List<NavDockItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val levels = rememberGlassLevels()
    val isDark = LocalIsDarkTheme.current
    val motion = LocalMotionConfig.current
    val shapes = LocalGlassShapes.current
    val haptic = rememberGlassHaptic()
    val cs = MaterialTheme.colorScheme

    val outerMod = if (levels.enabled) {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    } else {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    }

    val shape = if (levels.enabled) {
        shapes.dock
    } else {
        RoundedCornerShape(topStart = shapes.bentoRadius, topEnd = shapes.bentoRadius)
    }

    val fillBrush = if (levels.enabled) {
        val fs = levels.fillScale
        Brush.verticalGradient(
            if (isDark) {
                listOf(
                    cs.surfaceContainerHigh.copy(alpha = 0.82f.scaledAlpha(fs)),
                    cs.surfaceContainerLow.copy(alpha = 0.90f.scaledAlpha(fs)),
                )
            } else {
                listOf(
                    cs.surfaceContainerLowest.copy(alpha = 0.92f.scaledAlpha(fs)),
                    cs.surfaceContainerLow.copy(alpha = 0.86f.scaledAlpha(fs)),
                )
            }
        )
    } else {
        null
    }

    val dockBorder = if (levels.enabled) {
        val bs = levels.borderScale
        BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.White.copy(alpha = (if (isDark) 0.42f else 0.96f).scaledAlpha(bs)),
                    0.35f to if (isDark) {
                        Color.White.copy(alpha = 0.13f.scaledAlpha(bs))
                    } else {
                        cs.outlineVariant.copy(alpha = 0.42f.scaledAlpha(bs))
                    },
                    0.80f to if (isDark) {
                        Color.White.copy(alpha = 0.05f.scaledAlpha(bs))
                    } else {
                        cs.outlineVariant.copy(alpha = 0.25f.scaledAlpha(bs))
                    },
                    1.0f to if (isDark) {
                        cs.primary.copy(alpha = 0.24f.scaledAlpha(bs))
                    } else {
                        Color.White.copy(alpha = 0.80f.scaledAlpha(bs))
                    },
                ),
            ),
        )
    } else {
        BorderStroke(1.dp, cs.outlineVariant)
    }

    val solidColor = if (levels.enabled) Color.Transparent else cs.surfaceContainer

    Surface(
        modifier = outerMod,
        shape = shape,
        color = solidColor,
        border = dockBorder,
        shadowElevation = if (levels.enabled) 14.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val activeProgress by animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0f,
                    animationSpec = motion.tweenSpec(200),
                    label = "dockActiveProgress",
                )
                val activeCapsuleBrush = if (levels.enabled && activeProgress > 0.01f) {
                    val fs = levels.fillScale
                    Brush.verticalGradient(
                        listOf(
                            cs.primary.copy(alpha = ((if (isDark) 0.32f else 0.20f) * activeProgress).scaledAlpha(fs)),
                            cs.primary.copy(alpha = ((if (isDark) 0.14f else 0.09f) * activeProgress).scaledAlpha(fs)),
                        )
                    )
                } else {
                    null
                }
                val activeSolidBg by animateColorAsState(
                    targetValue = if (!levels.enabled && isSelected) {
                        cs.primary.copy(alpha = if (isDark) 0.20f else 0.15f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = motion.tweenSpec(180),
                    label = "dockSolidBg",
                )
                val activeBorder = if (isSelected) {
                    if (levels.enabled) {
                        BorderStroke(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    cs.primary.copy(alpha = (if (isDark) 0.72f else 0.52f).scaledAlpha(levels.borderScale)),
                                    cs.primary.copy(alpha = (if (isDark) 0.24f else 0.18f).scaledAlpha(levels.borderScale)),
                                )
                            ),
                        )
                    } else {
                        BorderStroke(1.dp, cs.primary.copy(alpha = 0.38f))
                    }
                } else {
                    null
                }

                val activeFg = if (isDark) cs.primary else cs.onPrimaryContainer
                val inactiveFg = cs.onSurfaceVariant
                val fg by animateColorAsState(
                    targetValue = if (isSelected) activeFg else inactiveFg,
                    animationSpec = motion.tweenSpec(180),
                    label = "dockFg",
                )

                val itemShape = shapes.bento

                Surface(
                    shape = itemShape,
                    color = activeSolidBg,
                    border = activeBorder,
                    modifier = Modifier
                        .weight(1f)
                        .glassPressScale(interaction)
                        .clip(itemShape)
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
                    Column(
                        modifier = Modifier
                            .then(if (activeCapsuleBrush != null) Modifier.background(activeCapsuleBrush) else Modifier)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = fg,
                                modifier = Modifier.size(20.dp),
                            )
                            if (item.badge) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = 3.dp, y = (-2).dp)
                                        .size(8.dp)
                                        .background(cs.primary, CircleShape)
                                        .border(1.dp, cs.surface, CircleShape),
                                )
                            }
                        }
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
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

@Composable
fun glassSheetContainerColor(): Color {
    val cs = MaterialTheme.colorScheme
    val levels = rememberGlassLevels()
    return if (levels.enabled) cs.surfaceContainer else cs.surfaceContainerLow
}

@Composable
fun glassDialogContainerColor(): Color {
    val cs = MaterialTheme.colorScheme
    val levels = rememberGlassLevels()
    return if (levels.enabled) cs.surfaceContainerHigh else cs.surfaceContainer
}
