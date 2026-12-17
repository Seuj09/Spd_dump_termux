package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * In-app brand emblem (geometric SoC chip + flash bolt) dynamically colored
 * from the active canvas surface and accent tokens.
 */
@Composable
fun BrandLogo(
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    showGlow: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val isDark = LocalIsDarkTheme.current
    val corner = (size * 0.26f).coerceAtLeast(8.dp)

    val accent = cs.primary
    val outerBg = if (isDark) cs.surfaceContainerLowest else cs.surfaceContainerHigh
    val innerGlow = lerp(outerBg, accent, if (isDark) 0.24f else 0.18f)
    val dieColor = if (isDark) lerp(cs.background, accent, 0.06f) else cs.surfaceContainerLowest
    val boltColor = cs.onSurface
    val boltHighlight = lerp(boltColor, accent, 0.45f)
    val borderColor = if (showGlow) accent.copy(alpha = 0.72f) else accent.copy(alpha = 0.44f)

    Surface(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "spdhost logo" },
        shape = RoundedCornerShape(corner),
        color = outerBg,
        border = BorderStroke(if (showGlow) 1.5.dp else 1.dp, borderColor),
        shadowElevation = if (showGlow) 8.dp else 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.radialGradient(colors = listOf(innerGlow, outerBg))),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding((size * 0.14f).coerceAtLeast(3.dp)),
            ) {
                val w = this.size.width
                val h = this.size.height
                val u = minOf(w, h) / 60f
                val ox = (w - 60f * u) / 2f
                val oy = (h - 60f * u) / 2f

                fun px(x: Float) = ox + x * u
                fun py(y: Float) = oy + y * u

                // IC pins (3 per side)
                val pinPositions = floatArrayOf(17.5f, 28.5f, 39.5f)
                for (p in pinPositions) {
                    drawRect(accent, Offset(px(p), py(1f)), Size(3f * u, 7f * u))
                    drawRect(accent, Offset(px(p), py(52f)), Size(3f * u, 7f * u))
                    drawRect(accent, Offset(px(1f), py(p)), Size(7f * u, 3f * u))
                    drawRect(accent, Offset(px(52f), py(p)), Size(7f * u, 3f * u))
                }

                // Outer SoC package bezel
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(px(8f), py(8f)),
                    size = Size(44f * u, 44f * u),
                    cornerRadius = CornerRadius(7f * u, 7f * u),
                )

                // Inner silicon die core
                drawRoundRect(
                    color = dieColor,
                    topLeft = Offset(px(11f), py(11f)),
                    size = Size(38f * u, 38f * u),
                    cornerRadius = CornerRadius(5f * u, 5f * u),
                )

                // Pin-1 orientation marker
                drawCircle(
                    color = accent,
                    radius = 2.1f * u,
                    center = Offset(px(17.5f), py(17.5f)),
                )

                // Flash bolt
                val bolt = Path().apply {
                    moveTo(px(32.5f), py(16f))
                    lineTo(px(20.5f), py(32f))
                    lineTo(px(28.7f), py(32f))
                    lineTo(px(26.8f), py(44f))
                    lineTo(px(39.5f), py(28f))
                    lineTo(px(31.3f), py(28f))
                    close()
                }
                drawPath(path = bolt, color = boltColor)

                val edge = Path().apply {
                    moveTo(px(32.5f), py(16f))
                    lineTo(px(30.2f), py(28f))
                    lineTo(px(39.5f), py(28f))
                    lineTo(px(26.8f), py(44f))
                    lineTo(px(30.8f), py(31.5f))
                    lineTo(px(26.3f), py(31.5f))
                    close()
                }
                drawPath(path = edge, color = boltHighlight)
            }
        }
    }
}
