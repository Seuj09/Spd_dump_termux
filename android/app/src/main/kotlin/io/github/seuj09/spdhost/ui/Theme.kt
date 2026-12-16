package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Semantic status palette tuned for both Light and Dark themes so no UI screen
 * ever hardcodes light-only hex colors.
 */
@Immutable
data class SpdhostSemanticColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
)

private val LightSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF1B5E20),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD7F0D9),
    onSuccessContainer = Color(0xFF0A3810),
    warning = Color(0xFFB45309),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF5C2800),
    info = Color(0xFF1565C0),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFD6E6FB),
    onInfoContainer = Color(0xFF0A3061),
    danger = Color(0xFFB91C1C),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFEE2E2),
    onDangerContainer = Color(0xFF5C0A0A),
)

private val DarkSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF81C784),
    onSuccess = Color(0xFF00390F),
    successContainer = Color(0xFF14421A),
    onSuccessContainer = Color(0xFFC8E6C9),
    warning = Color(0xFFFFB74D),
    onWarning = Color(0xFF452300),
    warningContainer = Color(0xFF4E2A00),
    onWarningContainer = Color(0xFFFFE0B2),
    info = Color(0xFF90CAF9),
    onInfo = Color(0xFF003258),
    infoContainer = Color(0xFF0D3B66),
    onInfoContainer = Color(0xFFD1E8FF),
    danger = Color(0xFFEF9A9A),
    onDanger = Color(0xFF5F0A0A),
    dangerContainer = Color(0xFF5A1616),
    onDangerContainer = Color(0xFFFFCDD2),
)

val LocalSpdhostColors = staticCompositionLocalOf { LightSemanticColors }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1B5E20),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC8E6C9),
    onPrimaryContainer = Color(0xFF072B0B),
    secondary = Color(0xFF435E46),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5E8D6),
    onSecondaryContainer = Color(0xFF132917),
    tertiary = Color(0xFF1565C0),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6E6FB),
    onTertiaryContainer = Color(0xFF0A3061),
    error = Color(0xFFB91C1C),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF5C0A0A),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF81C784),
    onPrimary = Color(0xFF00390F),
    primaryContainer = Color(0xFF14421A),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFFB2CCB4),
    onSecondary = Color(0xFF1E3521),
    secondaryContainer = Color(0xFF2D4730),
    onSecondaryContainer = Color(0xFFD5E8D6),
    tertiary = Color(0xFF90CAF9),
    onTertiary = Color(0xFF003258),
    tertiaryContainer = Color(0xFF0D3B66),
    onTertiaryContainer = Color(0xFFD1E8FF),
    error = Color(0xFFEF9A9A),
    errorContainer = Color(0xFF5A1616),
    onErrorContainer = Color(0xFFFFCDD2),
)

private val SpdhostShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
)

private val SpdhostTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
)

@Composable
fun SpdhostTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkScheme
        else -> LightScheme
    }
    val semantics = if (dark) DarkSemanticColors else LightSemanticColors
    CompositionLocalProvider(LocalSpdhostColors provides semantics) {
        MaterialTheme(
            colorScheme = scheme,
            typography = SpdhostTypography,
            shapes = SpdhostShapes,
            content = content,
        )
    }
}
