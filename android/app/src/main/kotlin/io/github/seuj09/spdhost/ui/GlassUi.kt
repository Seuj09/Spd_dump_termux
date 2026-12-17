package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Unified corner radius tokens used across every card, sheet, dialog, and control. */
object GlassRadius {
    val Card = 24.dp
    val Bento = 20.dp
    val Sheet = 28.dp
    val Dialog = 26.dp
    val Inner = 16.dp
    val Button = 14.dp
    val IconTile = 13.dp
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

/** Subtle spring tactile scale on press. */
fun Modifier.glassPressScale(interactionSource: MutableInteractionSource, enabled: Boolean = true): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Applies smooth live Android 12+ (API 31+) hardware backdrop blur to the
 * underlying app canvas whenever a modal dialog/sheet/welcome overlay is open
 * and [LocalLiquidGlass] is enabled.
 */
fun Modifier.modalBlurBackdrop(active: Boolean): Modifier = composed {
    val glass = LocalLiquidGlass.current
    val radius by animateDpAsState(
        targetValue = if (active && glass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 16.dp else 0.dp,
        animationSpec = tween(durationMillis = 220),
        label = "modalBlur",
    )
    if (radius > 0.dp) blur(radius) else this
}

/** Smooth animated reveal/collapse for banners, search panels, and pickers. */
@Composable
fun GlassReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) + expandVertically(tween(220)),
        exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
    ) {
        content()
    }
}

/**
 * 45-degree specular liquid-glass border that catches light at the top-left
 * corner and subtly bounces at the bottom-right, or returns a crisp flat
 * hairline border when Liquid Glass is toggled off.
 */
@Composable
fun glassSpecularBorder(accent: Color? = null, strong: Boolean = false): BorderStroke {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    if (!glass) {
        val flat = accent?.copy(alpha = if (strong) 0.44f else 0.28f) ?: MaterialTheme.colorScheme.outlineVariant
        return BorderStroke(1.dp, flat)
    }
    val topAlpha = if (strong) 0.42f else 0.28f
    val top = when {
        accent != null -> accent.copy(alpha = if (isDark) topAlpha + 0.14f else 0.42f)
        isDark -> Color.White.copy(alpha = topAlpha)
        else -> Color.White.copy(alpha = 0.92f)
    }
    val mid = when {
        accent != null -> accent.copy(alpha = 0.14f)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
    }
    val bounce = when {
        accent != null -> accent.copy(alpha = 0.22f)
        isDark -> Color.White.copy(alpha = 0.13f)
        else -> Color.White.copy(alpha = 0.72f)
    }
    return BorderStroke(
        width = 1.dp,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to top,
                0.45f to mid,
                0.78f to Color.Transparent.copy(alpha = if (isDark) 0.03f else 0.12f),
                1.0f to bounce,
            ),
            start = Offset.Zero,
            end = Offset(600f, 600f),
        ),
    )
}

/**
 * Full-bleed backdrop.
 * - Liquid Glass ON: layered deep obsidian/emerald ambient mesh so frosted glass
 *   cards, bars, chips, and dock refract real tonal contrast instead of flat grey.
 * - Liquid Glass OFF: pure solid theme background (`#000000` in AMOLED).
 */
@Composable
fun SpdhostBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    val baseBrush = if (glass) {
        when {
            isAmoled -> Brush.verticalGradient(
                listOf(
                    Color(0xFF040B08),
                    Color(0xFF06100C),
                    Color(0xFF04080C),
                    Color(0xFF020504),
                )
            )
            isDark -> Brush.verticalGradient(
                listOf(
                    Color(0xFF0C1511),
                    Color(0xFF0F1815),
                    Color(0xFF0B1218),
                )
            )
            else -> Brush.verticalGradient(
                listOf(
                    Color(0xFFF0F7F2),
                    Color(0xFFE9F2EE),
                    Color(0xFFEEF3FA),
                )
            )
        }
    } else {
        null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (baseBrush != null) Modifier.background(baseBrush)
                else Modifier.background(MaterialTheme.colorScheme.background)
            ),
    ) {
        if (glass) {
            val topGlow = when {
                isAmoled -> Color(0xFF22C55E).copy(alpha = 0.22f)
                isDark -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            }
            val midGlow = when {
                isAmoled -> Color(0xFF14B8A6).copy(alpha = 0.14f)
                isDark -> Color(0xFF2DD4BF).copy(alpha = 0.12f)
                else -> Color(0xFF14B8A6).copy(alpha = 0.08f)
            }
            val bottomGlow = when {
                isAmoled -> Color(0xFF38BDF8).copy(alpha = 0.16f)
                isDark -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                else -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f)
            }
            val orbBlur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(90.dp) else Modifier

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 80.dp, y = (-50).dp)
                    .size(340.dp)
                    .then(orbBlur)
                    .background(
                        Brush.radialGradient(listOf(topGlow, topGlow.copy(alpha = 0.05f), Color.Transparent)),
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
                        Brush.radialGradient(listOf(midGlow, midGlow.copy(alpha = 0.04f), Color.Transparent)),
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
                        Brush.radialGradient(listOf(bottomGlow, bottomGlow.copy(alpha = 0.04f), Color.Transparent)),
                        CircleShape,
                    ),
            )
        }
        content()
    }
}

/**
 * Floating frosted top bar when Liquid Glass is enabled, or a clean flat header
 * bar when disabled.
 */
@Composable
fun GlassTopBar(
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    val outerMod = if (glass) {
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

    val shape = if (glass) RoundedCornerShape(GlassRadius.TopBar) else RoundedCornerShape(0.dp)
    val fillBrush = if (glass) {
        Brush.verticalGradient(
            when {
                isAmoled -> listOf(Color(0xFF1A2922).copy(alpha = 0.66f), Color(0xFF0A120E).copy(alpha = 0.76f))
                isDark -> listOf(
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.80f),
                )
                else -> listOf(Color.White.copy(alpha = 0.82f), Color.White.copy(alpha = 0.68f))
            }
        )
    } else {
        null
    }

    Surface(
        modifier = outerMod,
        shape = shape,
        color = if (glass) Color.Transparent else MaterialTheme.colorScheme.background,
        border = if (glass) glassSpecularBorder(strong = true) else null,
        shadowElevation = if (glass) 8.dp else 0.dp,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                    .padding(horizontal = if (glass) 12.dp else 10.dp, vertical = 6.dp),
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

/**
 * Primary frosted liquid-glass card with 45-degree specular rim and layered top
 * highlight sheen. Falls back cleanly to a solid flat rounded card when disabled.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = GlassCardShape,
    accent: Color? = null,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    val fillBrush = if (glass) {
        val top = when {
            accent != null && isDark -> accent.copy(alpha = 0.16f)
            accent != null -> accent.copy(alpha = 0.11f)
            isAmoled -> Color(0xFF1F3027).copy(alpha = 0.46f)
            isDark -> Color.White.copy(alpha = 0.10f)
            else -> Color.White.copy(alpha = 0.84f)
        }
        val mid = when {
            accent != null && isDark -> Color(0xFF0C1410).copy(alpha = 0.62f)
            accent != null -> Color.White.copy(alpha = 0.72f)
            isAmoled -> Color(0xFF0B1310).copy(alpha = 0.58f)
            isDark -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.64f)
            else -> Color.White.copy(alpha = 0.66f)
        }
        val bottom = when {
            accent != null && isDark -> Color(0xFF0E1813).copy(alpha = 0.68f)
            accent != null -> Color.White.copy(alpha = 0.78f)
            isAmoled -> Color(0xFF101C16).copy(alpha = 0.62f)
            isDark -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.70f)
            else -> Color.White.copy(alpha = 0.74f)
        }
        Brush.verticalGradient(listOf(top, mid, bottom))
    } else {
        null
    }

    val solidColor = when {
        glass -> Color.Transparent
        accent != null -> accent.copy(alpha = if (isDark) 0.10f else 0.08f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = solidColor,
        border = glassSpecularBorder(accent = accent),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** Primary frosted action button with specular top highlight and spring press feedback. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    shape: Shape = GlassButtonShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val interaction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.42f

    val bgBrush = if (glass) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (enabled) 0.96f else 0.34f),
                accent.copy(alpha = if (enabled) 0.76f else 0.24f),
            )
        )
    } else {
        null
    }
    val border = if (glass) {
        BorderStroke(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (enabled) 0.44f else 0.12f),
                    accent.copy(alpha = if (enabled) 0.32f else 0.10f),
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
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        shape = shape,
        color = if (glass) Color.Transparent else accent.copy(alpha = if (enabled) 1f else 0.32f),
        border = border,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor.copy(alpha = alpha)) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 42.dp)
                    .then(if (bgBrush != null) Modifier.background(bgBrush) else Modifier)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Secondary frosted translucent button with specular rim and spring press feedback. */
@Composable
fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    shape: Shape = GlassButtonShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val interaction = remember { MutableInteractionSource() }
    val fgBase = accent ?: MaterialTheme.colorScheme.onSurface
    val fg = fgBase.copy(alpha = if (enabled) 1f else 0.50f)

    val fillBrush = if (glass) {
        val top = when {
            accent != null -> accent.copy(alpha = if (enabled) 0.20f else 0.08f)
            isDark -> Color.White.copy(alpha = if (enabled) 0.14f else 0.06f)
            else -> Color.White.copy(alpha = if (enabled) 0.86f else 0.52f)
        }
        val bottom = when {
            accent != null -> accent.copy(alpha = if (enabled) 0.09f else 0.03f)
            isDark -> Color.White.copy(alpha = if (enabled) 0.06f else 0.03f)
            else -> Color.White.copy(alpha = if (enabled) 0.64f else 0.36f)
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
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        shape = shape,
        color = if (glass) Color.Transparent else Color.Transparent,
        border = glassSpecularBorder(accent = if (enabled) accent else null),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Frosted pill filter/choice chip with animated selection color and spring press feedback. */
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
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val interaction = remember { MutableInteractionSource() }

    val targetBg = when {
        selected -> accent.copy(alpha = if (glass) 0.28f else 0.20f)
        glass && isDark -> Color.White.copy(alpha = 0.10f)
        glass -> Color.White.copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val targetRim = when {
        selected -> accent.copy(alpha = if (glass) 0.66f else 0.48f)
        glass && isDark -> Color.White.copy(alpha = 0.22f)
        glass -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val targetFg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.52f)
        selected -> if (isDark) Color(0xFFFFFFFF) else accent
        isDark -> Color(0xFFEAF2ED)
        else -> MaterialTheme.colorScheme.onSurface
    }

    val bg by animateColorAsState(targetBg, tween(160), label = "chipBg")
    val rim by animateColorAsState(targetRim, tween(160), label = "chipRim")
    val fg by animateColorAsState(targetFg, tween(160), label = "chipFg")

    Surface(
        modifier = modifier
            .glassPressScale(interaction, enabled)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, rim),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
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
            )
        }
    }
}

/** Rounded frosted text input matching the glass system. */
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
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val container = when {
        glass && isDark -> Color.White.copy(alpha = 0.09f)
        glass -> Color.White.copy(alpha = 0.82f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val unfocusedBorder = when {
        glass && isDark -> Color.White.copy(alpha = 0.24f)
        else -> MaterialTheme.colorScheme.outline
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = singleLine,
        enabled = enabled,
        shape = GlassInnerShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container.copy(alpha = 0.5f),
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
            unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurface,
            focusedTrailingIconColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurface,
            cursorColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = unfocusedBorder,
            focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.86f),
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Subtle tinted glass callout banner that blends smoothly into AMOLED/Dark/Light. */
@Composable
fun GlassBanner(
    accent: Color,
    modifier: Modifier = Modifier,
    shape: Shape = GlassInnerShape,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current

    val fillBrush = if (glass) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (isDark) 0.18f else 0.13f),
                accent.copy(alpha = if (isDark) 0.07f else 0.05f),
            )
        )
    } else {
        null
    }

    val baseColor = if (glass) {
        if (isDark) Color(0xFF0A120E).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.78f)
    } else {
        accent.copy(alpha = if (isDark) 0.11f else 0.09f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
            ),
        shape = shape,
        color = baseColor,
        border = glassSpecularBorder(accent = accent),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            content = content,
        )
    }
}

/** Compact frosted pill badge used for status indicators and subtle tags. */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val bg = when {
        accent != null -> accent.copy(alpha = if (isDark) 0.22f else 0.15f)
        glass && isDark -> Color.White.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val rim = when {
        accent != null -> accent.copy(alpha = if (glass) 0.50f else 0.30f)
        glass && isDark -> Color.White.copy(alpha = 0.24f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, rim),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/** Frosted modal overlay container used by Welcome, Changelog, and custom dialogs. */
@Composable
fun GlassModalCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    val fillBrush = if (glass) {
        Brush.verticalGradient(
            when {
                isAmoled -> listOf(Color(0xFF1A2821).copy(alpha = 0.86f), Color(0xFF0A110E).copy(alpha = 0.92f))
                isDark -> listOf(
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.95f),
                )
                else -> listOf(Color.White.copy(alpha = 0.94f), Color(0xFFF3F8F5).copy(alpha = 0.92f))
            }
        )
    } else {
        null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = GlassDialogShape,
        color = if (glass) Color.Transparent else glassDialogContainerColor(),
        border = glassSpecularBorder(accent = accent, strong = true),
        shadowElevation = if (glass) 16.dp else 4.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * Rounded-square tinted glass icon tile (`13.dp` radius) with accent fill
 * (18% dark / 13% light), luminous 1.dp accent rim, and centered crisp icon.
 */
@Composable
fun GlassIconTile(
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current

    val fillColor = accent.copy(alpha = if (isDark) 0.18f else 0.13f)
    val rimBorder = if (glass) {
        BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = if (isDark) 0.54f else 0.42f),
                    accent.copy(alpha = if (isDark) 0.22f else 0.18f),
                )
            ),
        )
    } else {
        BorderStroke(1.dp, accent.copy(alpha = if (isDark) 0.36f else 0.28f))
    }
    val topSheen = if (glass) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (isDark) 0.11f else 0.34f),
                Color.Transparent,
            )
        )
    } else {
        null
    }

    Surface(
        modifier = modifier.size(size),
        shape = GlassIconTileShape,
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

/**
 * Tappable `20.dp` rounded Bento frosted action tile with specular rim, spring
 * press feedback, top icon tile + optional status badge pill, bold title,
 * muted subtitle, and a crisp `0.50f` alpha disabled state.
 */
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
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current
    val interaction = remember { MutableInteractionSource() }
    val shape = GlassBentoShape

    val fillBrush = if (glass) {
        val top = when {
            enabled && isDark -> accent.copy(alpha = 0.16f)
            enabled -> accent.copy(alpha = 0.11f)
            isDark -> Color.White.copy(alpha = 0.05f)
            else -> Color.White.copy(alpha = 0.72f)
        }
        val mid = when {
            isAmoled -> Color(0xFF0B1310).copy(alpha = 0.64f)
            isDark -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.70f)
            else -> Color.White.copy(alpha = 0.76f)
        }
        val bottom = when {
            isAmoled -> Color(0xFF101C16).copy(alpha = 0.72f)
            isDark -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.76f)
            else -> Color.White.copy(alpha = 0.86f)
        }
        Brush.verticalGradient(listOf(top, mid, bottom))
    } else {
        null
    }

    val solidColor = when {
        glass -> Color.Transparent
        enabled -> accent.copy(alpha = if (isDark) 0.08f else 0.06f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .glassPressScale(interaction, enabled)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        shape = shape,
        color = solidColor,
        border = glassSpecularBorder(accent = if (enabled) accent else null),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 108.dp)
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(14.dp)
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
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full-width pill-shaped frosted segmented control with an animated glowing
 * capsule thumb and crisp single-line high-contrast labels.
 */
@Composable
fun GlassSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)

    val trackBrush = if (glass) {
        Brush.verticalGradient(
            when {
                isAmoled -> listOf(
                    Color(0xFF0C1511).copy(alpha = 0.82f),
                    Color(0xFF14211B).copy(alpha = 0.72f),
                )
                isDark -> listOf(
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.84f),
                    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.74f),
                )
                else -> listOf(
                    Color(0xFFE3ECE6).copy(alpha = 0.88f),
                    Color.White.copy(alpha = 0.80f),
                )
            }
        )
    } else {
        null
    }

    val trackSolid = when {
        glass -> Color.Transparent
        isAmoled -> Color(0xFF0A0F0D)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val thumbBrush = if (glass) {
        Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.34f else 0.22f),
                MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.11f),
            )
        )
    } else {
        null
    }

    val thumbBorder = BorderStroke(
        width = 1.dp,
        brush = if (glass) {
            Brush.verticalGradient(
                listOf(
                    MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.78f else 0.56f),
                    MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.26f else 0.22f),
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.46f),
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.46f),
                )
            )
        },
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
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
                animationSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioNoBouncy,
                ),
                label = "segmentedThumbOffset",
            )

            Surface(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(segmentWidth)
                    .fillMaxHeight(),
                shape = CircleShape,
                color = if (glass) {
                    Color.Transparent
                } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.22f else 0.16f)
                },
                border = thumbBorder,
                shadowElevation = if (glass) 4.dp else 0.dp,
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
                        isSelected && isDark -> Color(0xFFFFFFFF)
                        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                        isDark -> Color(0xFFC8D7CE)
                        else -> Color(0xFF334155)
                    }
                    val fg by animateColorAsState(
                        targetValue = targetFg,
                        animationSpec = tween(180),
                        label = "segmentedFg",
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            }
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onSelect(idx) },
                            )
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = fg,
                            style = MaterialTheme.typography.labelLarge,
                            fontSize = 13.sp,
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
 * Crisp circular status indicator dot with a subtle breathing halo via
 * [rememberInfiniteTransition] when [pulsing] is true.
 */
@Composable
fun PulsingStatusDot(
    color: Color,
    pulsing: Boolean = false,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    val containerSize = size + 6.dp
    Box(
        modifier = modifier.size(containerSize),
        contentAlignment = Alignment.Center,
    ) {
        if (pulsing) {
            val transition = rememberInfiniteTransition(label = "pulsingStatusDot")
            val haloScale by transition.animateFloat(
                initialValue = 1.0f,
                targetValue = 1.85f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dotHaloScale",
            )
            val haloAlpha by transition.animateFloat(
                initialValue = 0.52f,
                targetValue = 0.10f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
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

/** Tracked uppercase micro-label for grouping Bento sections and panels. */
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

data class NavDockItem(val label: String, val icon: ImageVector)

/**
 * Detached Dribbble-style floating island liquid-glass dock (`32.dp` radius,
 * luminous top specular rim, gradient active capsule) when [LocalLiquidGlass]
 * is enabled, or a crisp flat rounded bottom bar on pure `#000000` AMOLED when
 * disabled.
 */
@Composable
fun GlassFloatingNavBar(
    items: List<NavDockItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    val outerMod = if (glass) {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    } else {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    }

    val shape = if (glass) {
        RoundedCornerShape(GlassRadius.Dock)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    }

    val fillBrush = if (glass) {
        Brush.verticalGradient(
            when {
                isAmoled -> listOf(
                    Color(0xFF1F3128).copy(alpha = 0.78f),
                    Color(0xFF0C1511).copy(alpha = 0.88f),
                    Color(0xFF080E0B).copy(alpha = 0.92f),
                )
                isDark -> listOf(
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f),
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                )
                else -> listOf(
                    Color.White.copy(alpha = 0.90f),
                    Color(0xFFF3F8F5).copy(alpha = 0.82f),
                )
            }
        )
    } else {
        null
    }

    val dockBorder = if (glass) {
        BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to if (isDark) Color.White.copy(alpha = 0.46f) else Color.White.copy(alpha = 0.96f),
                    0.35f to if (isDark) Color.White.copy(alpha = 0.14f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                    0.80f to if (isDark) Color.White.copy(alpha = 0.05f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    1.0f to if (isDark) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.80f),
                ),
            ),
        )
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    val solidColor = when {
        glass -> Color.Transparent
        isAmoled -> Color(0xFF080C0A)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        modifier = outerMod,
        shape = shape,
        color = solidColor,
        border = dockBorder,
        shadowElevation = if (glass) 16.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(horizontal = 7.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val activeProgress by animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0f,
                    animationSpec = tween(200),
                    label = "dockActiveProgress",
                )
                val activeCapsuleBrush = if (glass && activeProgress > 0.01f) {
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = (if (isDark) 0.34f else 0.22f) * activeProgress),
                            MaterialTheme.colorScheme.primary.copy(alpha = (if (isDark) 0.16f else 0.10f) * activeProgress),
                        )
                    )
                } else {
                    null
                }
                val activeSolidBg by animateColorAsState(
                    targetValue = if (!glass && isSelected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.15f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = tween(180),
                    label = "dockSolidBg",
                )
                val activeBorder = if (isSelected) {
                    BorderStroke(
                        width = 1.dp,
                        brush = if (glass) {
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.76f else 0.54f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.26f else 0.20f),
                                )
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                                )
                            )
                        },
                    )
                } else {
                    null
                }

                val activeFg = if (isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimaryContainer
                val inactiveFg = if (isDark) Color(0xFFDDE7E1) else Color(0xFF1E293B)
                val fg by animateColorAsState(
                    targetValue = if (isSelected) activeFg else inactiveFg,
                    animationSpec = tween(180),
                    label = "dockFg",
                )

                Surface(
                    shape = CircleShape,
                    color = activeSolidBg,
                    border = activeBorder,
                    modifier = Modifier
                        .weight(1f)
                        .glassPressScale(interaction)
                        .clip(CircleShape)
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                        }
                        .clickable(interactionSource = interaction, indication = null) { onSelect(idx) },
                ) {
                    Row(
                        modifier = Modifier
                            .then(if (activeCapsuleBrush != null) Modifier.background(activeCapsuleBrush) else Modifier)
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = fg,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun glassSheetContainerColor(): Color {
    val isAmoled = LocalIsAmoled.current
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    return when {
        isAmoled && glass -> Color(0xFF0E1713)
        isAmoled -> Color(0xFF090D0B)
        glass && isDark -> Color(0xFF141E1A)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
}

@Composable
fun glassDialogContainerColor(): Color {
    val isAmoled = LocalIsAmoled.current
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    return when {
        isAmoled && glass -> Color(0xFF101915)
        isAmoled -> Color(0xFF0A0F0D)
        glass && isDark -> Color(0xFF16211D)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
}
