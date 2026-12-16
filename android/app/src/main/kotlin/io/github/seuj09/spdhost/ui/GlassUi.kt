package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Unified corner radius tokens used across every card, sheet, dialog, and control. */
object GlassRadius {
    val Card = 26.dp
    val Sheet = 28.dp
    val Dialog = 28.dp
    val Inner = 18.dp
    val Button = 14.dp
    val Dock = 30.dp
}

val GlassCardShape = RoundedCornerShape(GlassRadius.Card)
val GlassSheetShape = RoundedCornerShape(topStart = GlassRadius.Sheet, topEnd = GlassRadius.Sheet)
val GlassDialogShape = RoundedCornerShape(GlassRadius.Dialog)
val GlassInnerShape = RoundedCornerShape(GlassRadius.Inner)
val GlassButtonShape = RoundedCornerShape(GlassRadius.Button)

/**
 * Full-bleed AMOLED/themed backdrop. When [LocalLiquidGlass] is enabled, paints
 * subtle atmospheric emerald light pools (with hardware [Modifier.blur] on API 31+
 * and smooth radial gradients on API 24-30) behind translucent glass surfaces.
 */
@Composable
fun SpdhostBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val isDark = LocalIsDarkTheme.current
    val isAmoled = LocalIsAmoled.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (glass) {
            val primaryGlow = if (isAmoled) {
                Color(0xFF22C55E).copy(alpha = 0.14f)
            } else if (isDark) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            }
            val secondaryGlow = if (isAmoled) {
                Color(0xFF0EA5E9).copy(alpha = 0.08f)
            } else if (isDark) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.06f)
            }

            val orbMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur(84.dp)
            } else {
                Modifier
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 70.dp, y = (-60).dp)
                    .size(300.dp)
                    .then(orbMod)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(primaryGlow, primaryGlow.copy(alpha = 0.03f), Color.Transparent),
                        ),
                        CircleShape,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-80).dp, y = 70.dp)
                    .size(280.dp)
                    .then(orbMod)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(secondaryGlow, secondaryGlow.copy(alpha = 0.02f), Color.Transparent),
                        ),
                        CircleShape,
                    ),
            )
        }
        content()
    }
}

/**
 * Primary translucent liquid-glass card with vertical sheen and specular rim border.
 * Falls back cleanly to a solid rounded surface when the user disables Liquid Glass.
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

    val border = if (glass) {
        val topHighlight = when {
            accent != null -> accent.copy(alpha = if (isDark) 0.34f else 0.30f)
            isDark -> Color.White.copy(alpha = 0.16f)
            else -> Color.White.copy(alpha = 0.85f)
        }
        val midRim = when {
            accent != null -> accent.copy(alpha = 0.12f)
            isDark -> Color.White.copy(alpha = 0.06f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        }
        val bottomRim = if (isDark) Color.White.copy(alpha = 0.03f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        BorderStroke(1.dp, Brush.verticalGradient(listOf(topHighlight, midRim, bottomRim)))
    } else {
        val flatBorder = accent?.copy(alpha = 0.28f) ?: MaterialTheme.colorScheme.outlineVariant
        BorderStroke(1.dp, flatBorder)
    }

    val fillBrush = if (glass) {
        val top = when {
            accent != null && isDark -> accent.copy(alpha = 0.12f)
            accent != null -> accent.copy(alpha = 0.08f)
            isAmoled -> Color(0xFF161E19).copy(alpha = 0.62f)
            isDark -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f)
            else -> Color.White.copy(alpha = 0.82f)
        }
        val bottom = when {
            accent != null && isDark -> Color(0xFF0A0E0C).copy(alpha = 0.78f)
            accent != null -> Color.White.copy(alpha = 0.72f)
            isAmoled -> Color(0xFF080C0A).copy(alpha = 0.74f)
            isDark -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.78f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.76f)
        }
        Brush.verticalGradient(listOf(top, bottom))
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
        border = border,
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

/**
 * Subtle tinted glass callout banner that blends smoothly into AMOLED/Dark/Light
 * without harsh opaque colored slabs.
 */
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

    val border = if (glass) {
        BorderStroke(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = if (isDark) 0.36f else 0.32f),
                    accent.copy(alpha = if (isDark) 0.12f else 0.14f),
                )
            ),
        )
    } else {
        BorderStroke(1.dp, accent.copy(alpha = 0.26f))
    }

    val fillBrush = if (glass) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (isDark) 0.14f else 0.11f),
                accent.copy(alpha = if (isDark) 0.06f else 0.05f),
            )
        )
    } else {
        null
    }

    val baseColor = if (glass) {
        if (isDark) Color(0xFF0A0E0C).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.75f)
    } else {
        accent.copy(alpha = if (isDark) 0.11f else 0.09f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clip(shape).clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
        shape = shape,
        color = baseColor,
        border = border,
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
        accent != null -> accent.copy(alpha = if (isDark) 0.16f else 0.12f)
        glass && isDark -> Color.White.copy(alpha = 0.07f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val rim = when {
        accent != null -> accent.copy(alpha = if (glass) 0.34f else 0.25f)
        glass && isDark -> Color.White.copy(alpha = 0.13f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, rim),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

data class NavDockItem(val label: String, val icon: ImageVector)

/**
 * Floating liquid-glass bottom dock when [LocalLiquidGlass] is enabled, or a clean
 * flat rounded bottom bar when disabled.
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
            .padding(horizontal = 20.dp, vertical = 10.dp)
    } else {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    }

    val shape = if (glass) {
        RoundedCornerShape(GlassRadius.Dock)
    } else {
        RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    }

    val border = if (glass) {
        BorderStroke(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.90f),
                    if (isDark) Color.White.copy(alpha = 0.05f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                )
            ),
        )
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    val fillBrush = if (glass) {
        Brush.verticalGradient(
            if (isAmoled) {
                listOf(Color(0xFF151E19).copy(alpha = 0.84f), Color(0xFF070B09).copy(alpha = 0.92f))
            } else if (isDark) {
                listOf(
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
                )
            } else {
                listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.82f))
            }
        )
    } else {
        null
    }

    val solidColor = if (glass) {
        Color.Transparent
    } else if (isAmoled) {
        Color(0xFF090D0B)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        modifier = outerMod,
        shape = shape,
        color = solidColor,
        border = border,
        shadowElevation = if (glass) 10.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillBrush != null) Modifier.background(fillBrush) else Modifier)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val activeBg = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.13f)
                val activeBorder = MaterialTheme.colorScheme.primary.copy(alpha = if (glass) 0.32f else 0.22f)
                val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

                Surface(
                    shape = CircleShape,
                    color = if (selected) activeBg else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, activeBorder) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(interactionSource = interaction, indication = null) { onSelect(idx) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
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
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 6.dp),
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
    return when {
        isAmoled && glass -> Color(0xFF0C120F)
        isAmoled -> Color(0xFF0A0E0C)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
}

@Composable
fun glassDialogContainerColor(): Color {
    val isAmoled = LocalIsAmoled.current
    val glass = LocalLiquidGlass.current
    return when {
        isAmoled && glass -> Color(0xFF0D1310)
        isAmoled -> Color(0xFF0B0F0D)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
}
