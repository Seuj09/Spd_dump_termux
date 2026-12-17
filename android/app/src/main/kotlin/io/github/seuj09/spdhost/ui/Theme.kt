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

enum class ThemeMode(val key: String, val label: String) {
    AMOLED("amoled", "AMOLED"),
    DARK("dark", "Dark"),
    LIGHT("light", "Light"),
    SYSTEM("system", "System");

    companion object {
        fun fromKey(raw: String?): ThemeMode =
            entries.firstOrNull { it.key == raw } ?: AMOLED
    }
}

/**
 * Semantic status palette tuned for Light, Dark, and true-black AMOLED themes so
 * no UI screen ever hardcodes light-only hex colors.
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
    val monoSurface: Color,
    val monoBorder: Color,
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
    monoSurface = Color(0xFFF1F5F2),
    monoBorder = Color(0xFFD2DDD5),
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
    monoSurface = Color(0xFF161D19),
    monoBorder = Color(0xFF2B3630),
)

private val AmoledSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF4ADE80),
    onSuccess = Color(0xFF002910),
    successContainer = Color(0xFF0A2614),
    onSuccessContainer = Color(0xFFBBF7D0),
    warning = Color(0xFFFBBF24),
    onWarning = Color(0xFF331D00),
    warningContainer = Color(0xFF281904),
    onWarningContainer = Color(0xFFFDE68A),
    info = Color(0xFF60A5FA),
    onInfo = Color(0xFF002447),
    infoContainer = Color(0xFF091D36),
    onInfoContainer = Color(0xFFBFDBFE),
    danger = Color(0xFFF87171),
    onDanger = Color(0xFF3D0609),
    dangerContainer = Color(0xFF2B0A0D),
    onDangerContainer = Color(0xFFFECACA),
    monoSurface = Color(0xFF050806),
    monoBorder = Color(0xFF1D2B22),
)

val LocalSpdhostColors = staticCompositionLocalOf { AmoledSemanticColors }
val LocalIsAmoled = staticCompositionLocalOf { true }
val LocalIsDarkTheme = staticCompositionLocalOf { true }
val LocalLiquidGlass = staticCompositionLocalOf { true }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF15803D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF052E16),
    secondary = Color(0xFF3F5E48),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E9DC),
    onSecondaryContainer = Color(0xFF112618),
    tertiary = Color(0xFF1D4ED8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDBEAFE),
    onTertiaryContainer = Color(0xFF0C2352),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFB91C1C),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF5C0A0A),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF002910),
    primaryContainer = Color(0xFF14421A),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFFB2CCB4),
    onSecondary = Color(0xFF1E3521),
    secondaryContainer = Color(0xFF2D4730),
    onSecondaryContainer = Color(0xFFD5E8D6),
    tertiary = Color(0xFF7DD3FC),
    onTertiary = Color(0xFF003258),
    tertiaryContainer = Color(0xFF0D3B66),
    onTertiaryContainer = Color(0xFFD1E8FF),
    onBackground = Color(0xFFF4F8F5),
    onSurface = Color(0xFFF4F8F5),
    onSurfaceVariant = Color(0xFFC2D0C6),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF5A1616),
    onErrorContainer = Color(0xFFFFCDD2),
)

/**
 * True-black AMOLED color scheme: `#000000` canvas, high-contrast crisp
 * typography (`#F8FAFC` / `#C4D4CA`), and vivid accessible emerald accents.
 */
private val AmoledScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF002910),
    primaryContainer = Color(0xFF0C2E19),
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = Color(0xFF86EFAC),
    onSecondary = Color(0xFF052E16),
    secondaryContainer = Color(0xFF12231A),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF002247),
    tertiaryContainer = Color(0xFF0B223D),
    onTertiaryContainer = Color(0xFFBFDBFE),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF141C18),
    onSurfaceVariant = Color(0xFFC4D4CA),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0F0D),
    surfaceContainer = Color(0xFF101714),
    surfaceContainerHigh = Color(0xFF17211C),
    surfaceContainerHighest = Color(0xFF1F2B25),
    outline = Color(0xFF3E5448),
    outlineVariant = Color(0xFF25362D),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0609),
    errorContainer = Color(0xFF2B0A0D),
    onErrorContainer = Color(0xFFFECACA),
)

private val SpdhostShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
)

private val SpdhostTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
)

@Composable
fun SpdhostTheme(
    mode: ThemeMode = ThemeMode.AMOLED,
    liquidGlass: Boolean = true,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val isAmoled = mode == ThemeMode.AMOLED
    val isDark = when (mode) {
        ThemeMode.AMOLED, ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }
    val scheme = when {
        isAmoled -> AmoledScheme
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (isDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        isDark -> DarkScheme
        else -> LightScheme
    }
    val semantics = when {
        isAmoled -> AmoledSemanticColors
        isDark -> DarkSemanticColors
        else -> LightSemanticColors
    }
    CompositionLocalProvider(
        LocalSpdhostColors provides semantics,
        LocalIsAmoled provides isAmoled,
        LocalIsDarkTheme provides isDark,
        LocalLiquidGlass provides liquidGlass,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = SpdhostTypography,
            shapes = SpdhostShapes,
            content = content,
        )
    }
}
