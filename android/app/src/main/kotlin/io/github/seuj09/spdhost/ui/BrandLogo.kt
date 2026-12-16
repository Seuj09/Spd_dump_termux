package io.github.seuj09.spdhost.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.seuj09.spdhost.R

/**
 * In-app brand emblem matching the adaptive launcher icon (obsidian PCB badge
 * with emerald border and geometric SoC + flash bolt vector).
 */
@Composable
fun BrandLogo(
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    showGlow: Boolean = false,
) {
    val corner = (size * 0.26f).coerceAtLeast(8.dp)
    val borderColor = if (showGlow) Color(0xFF4ADE80).copy(alpha = 0.65f) else Color(0xFF285E3D)
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(corner),
        color = Color(0xFF060E09),
        border = BorderStroke(if (showGlow) 1.5.dp else 1.dp, borderColor),
        shadowElevation = if (showGlow) 8.dp else 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF153F27), Color(0xFF07110B)),
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = "spdhost logo",
                modifier = Modifier
                    .fillMaxSize()
                    .padding((size * 0.02f).coerceAtLeast(1.dp)),
            )
        }
    }
}
