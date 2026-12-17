package io.github.seuj09.spdhost.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
 * Semantic status palette tuned for dark and light canvases so screens never
 * hardcode theme-specific hex colors.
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
    monoSurface = Color(0xFFF1F5F4),
    monoBorder = Color(0xFFCBD5E1),
)

private val WarmPaperSemanticColors = LightSemanticColors.copy(
    monoSurface = Color(0xFFEFE9DF),
    monoBorder = Color(0xFFD4CBBF),
)

private val SlateDarkSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF4ADE80),
    onSuccess = Color(0xFF002910),
    successContainer = Color(0xFF10331D),
    onSuccessContainer = Color(0xFFC6F6D5),
    warning = Color(0xFFFBBF24),
    onWarning = Color(0xFF331D00),
    warningContainer = Color(0xFF3B2407),
    onWarningContainer = Color(0xFFFDE68A),
    info = Color(0xFF60A5FA),
    onInfo = Color(0xFF002447),
    infoContainer = Color(0xFF0F294A),
    onInfoContainer = Color(0xFFBFDBFE),
    danger = Color(0xFFF87171),
    onDanger = Color(0xFF3D0609),
    dangerContainer = Color(0xFF3F1317),
    onDangerContainer = Color(0xFFFECACA),
    monoSurface = Color(0xFF161A20),
    monoBorder = Color(0xFF2D3540),
)

private val MidnightNavySemanticColors = SlateDarkSemanticColors.copy(
    monoSurface = Color(0xFF091120),
    monoBorder = Color(0xFF22324F),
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
    monoSurface = Color(0xFF07090B),
    monoBorder = Color(0xFF1F262C),
)

val LocalSpdhostColors = staticCompositionLocalOf { AmoledSemanticColors }
val LocalIsAmoled = staticCompositionLocalOf { true }
val LocalIsDarkTheme = staticCompositionLocalOf { true }
val LocalLiquidGlass = staticCompositionLocalOf { true }

private val AmoledCanvasScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF050806),
    primaryContainer = Color(0xFF0F261A),
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = Color(0xFF86EFAC),
    onSecondary = Color(0xFF050806),
    secondaryContainer = Color(0xFF121C18),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF050806),
    tertiaryContainer = Color(0xFF0B223D),
    onTertiaryContainer = Color(0xFFBFDBFE),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF14181D),
    onSurfaceVariant = Color(0xFFB8C4CE),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0C0F),
    surfaceContainer = Color(0xFF101317),
    surfaceContainerHigh = Color(0xFF171B21),
    surfaceContainerHighest = Color(0xFF1F242C),
    outline = Color(0xFF434D59),
    outlineVariant = Color(0xFF242B33),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0609),
    errorContainer = Color(0xFF2B0A0D),
    onErrorContainer = Color(0xFFFECACA),
)

private val MidnightNavyCanvasScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF050806),
    primaryContainer = Color(0xFF102A28),
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = Color(0xFF93C5FD),
    onSecondary = Color(0xFF050806),
    secondaryContainer = Color(0xFF13223D),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF050806),
    tertiaryContainer = Color(0xFF0E2942),
    onTertiaryContainer = Color(0xFFBAE6FD),
    background = Color(0xFF070D1A),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF070D1A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF152038),
    onSurfaceVariant = Color(0xFFB5C4DB),
    surfaceContainerLowest = Color(0xFF050914),
    surfaceContainerLow = Color(0xFF0C1426),
    surfaceContainer = Color(0xFF111B31),
    surfaceContainerHigh = Color(0xFF18243E),
    surfaceContainerHighest = Color(0xFF202E4D),
    outline = Color(0xFF42567A),
    outlineVariant = Color(0xFF23324F),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0609),
    errorContainer = Color(0xFF36121A),
    onErrorContainer = Color(0xFFFECACA),
)

private val SlateDarkCanvasScheme = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF050806),
    primaryContainer = Color(0xFF163225),
    onPrimaryContainer = Color(0xFFC6F6D5),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF050806),
    secondaryContainer = Color(0xFF1F2630),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF050806),
    tertiaryContainer = Color(0xFF152B47),
    onTertiaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF111418),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111418),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E232A),
    onSurfaceVariant = Color(0xFFB6C0CC),
    surfaceContainerLowest = Color(0xFF0C0F12),
    surfaceContainerLow = Color(0xFF171B20),
    surfaceContainer = Color(0xFF1D2228),
    surfaceContainerHigh = Color(0xFF242A32),
    surfaceContainerHighest = Color(0xFF2C333C),
    outline = Color(0xFF4C5664),
    outlineVariant = Color(0xFF2D3540),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0609),
    errorContainer = Color(0xFF3F1317),
    onErrorContainer = Color(0xFFFECACA),
)

private val WarmPaperCanvasScheme = lightColorScheme(
    primary = Color(0xFF15803D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF052E16),
    secondary = Color(0xFF57534E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7E0D5),
    onSecondaryContainer = Color(0xFF292524),
    tertiary = Color(0xFF1D4ED8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDBEAFE),
    onTertiaryContainer = Color(0xFF0C2352),
    background = Color(0xFFF7F3EC),
    onBackground = Color(0xFF1C1917),
    surface = Color(0xFFF7F3EC),
    onSurface = Color(0xFF1C1917),
    surfaceVariant = Color(0xFFEBE4D8),
    onSurfaceVariant = Color(0xFF57534E),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFF1ECE3),
    surfaceContainer = Color(0xFFEAE4D9),
    surfaceContainerHigh = Color(0xFFE2DBCE),
    surfaceContainerHighest = Color(0xFFD9D1C2),
    outline = Color(0xFF78716C),
    outlineVariant = Color(0xFFD4CBBF),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF5C0A0A),
)

private val LightCanvasScheme = lightColorScheme(
    primary = Color(0xFF15803D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF052E16),
    secondary = Color(0xFF475569),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color(0xFF0F172A),
    tertiary = Color(0xFF1D4ED8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDBEAFE),
    onTertiaryContainer = Color(0xFF0C2352),
    background = Color(0xFFF8FAF9),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF8FAF9),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE7EFEA),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F4),
    surfaceContainer = Color(0xFFEAEFED),
    surfaceContainerHigh = Color(0xFFE2E9E6),
    surfaceContainerHighest = Color(0xFFD8E2DE),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF5C0A0A),
)

private val SpdhostTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 25.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.45).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.35).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.15).sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.5.sp,
        letterSpacing = 0.05.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.05.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.5.sp,
        letterSpacing = 0.35.sp,
    ),
)

private fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + 0.05f) / (lo + 0.05f)
}

/**
 * Ensures the chosen accent maintains readable contrast against the active
 * canvas background without washing out vivid dark-mode presets.
 */
private fun tuneAccentForCanvas(seed: Color, isDark: Boolean, canvasBg: Color): Color {
    val minContrast = 4.2f
    if (contrastRatio(seed, canvasBg) >= minContrast) return seed
    val target = if (isDark) Color.White else Color(0xFF0A0F14)
    var adjusted = seed
    for (step in 1..14) {
        adjusted = lerp(seed, target, step * 0.06f)
        if (contrastRatio(adjusted, canvasBg) >= minContrast) return adjusted
    }
    return adjusted
}

private fun applyAccentSeed(base: ColorScheme, seed: Color, isDark: Boolean): ColorScheme {
    val primary = tuneAccentForCanvas(seed, isDark, base.background)
    val onPrimary = UiAppearance.deriveOnColor(primary)
    val primaryContainer = if (isDark) {
        lerp(base.surfaceContainerLow, primary, 0.22f)
    } else {
        lerp(base.surfaceContainerLowest, primary, 0.16f)
    }
    val rawOnContainer = if (isDark) {
        lerp(primary, Color.White, 0.65f)
    } else {
        lerp(primary, Color(0xFF050806), 0.55f)
    }
    val onPrimaryContainer = if (contrastRatio(rawOnContainer, primaryContainer) >= 4.5f) {
        rawOnContainer
    } else {
        UiAppearance.deriveOnColor(primaryContainer)
    }

    val secondary = if (isDark) {
        lerp(primary, base.onSurface, 0.30f)
    } else {
        lerp(primary, base.onSurfaceVariant, 0.42f)
    }
    val onSecondary = UiAppearance.deriveOnColor(secondary)
    val secondaryContainer = if (isDark) {
        lerp(base.surfaceContainer, primary, 0.14f)
    } else {
        lerp(base.surfaceContainerLow, primary, 0.10f)
    }
    val onSecondaryContainer = UiAppearance.deriveOnColor(secondaryContainer)

    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
    )
}

private fun applyDynamicAccents(base: ColorScheme, dynamic: ColorScheme): ColorScheme =
    base.copy(
        primary = dynamic.primary,
        onPrimary = dynamic.onPrimary,
        primaryContainer = dynamic.primaryContainer,
        onPrimaryContainer = dynamic.onPrimaryContainer,
        secondary = dynamic.secondary,
        onSecondary = dynamic.onSecondary,
        secondaryContainer = dynamic.secondaryContainer,
        onSecondaryContainer = dynamic.onSecondaryContainer,
        tertiary = dynamic.tertiary,
        onTertiary = dynamic.onTertiary,
        tertiaryContainer = dynamic.tertiaryContainer,
        onTertiaryContainer = dynamic.onTertiaryContainer,
    )

@Composable
fun SpdhostTheme(
    appearance: UiAppearance = UiAppearance.Default,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val resolvedCanvas = if (appearance.canvas == ThemeCanvas.SYSTEM) {
        if (systemDark) ThemeCanvas.SLATE_DARK else ThemeCanvas.LIGHT
    } else {
        appearance.canvas
    }
    val isAmoled = resolvedCanvas == ThemeCanvas.AMOLED
    val isDark = appearance.resolvedIsDark(systemDark)

    val baseScheme = when (resolvedCanvas) {
        ThemeCanvas.AMOLED -> AmoledCanvasScheme
        ThemeCanvas.MIDNIGHT_NAVY -> MidnightNavyCanvasScheme
        ThemeCanvas.SLATE_DARK -> SlateDarkCanvasScheme
        ThemeCanvas.WARM_PAPER -> WarmPaperCanvasScheme
        ThemeCanvas.LIGHT -> LightCanvasScheme
        ThemeCanvas.SYSTEM -> if (isDark) SlateDarkCanvasScheme else LightCanvasScheme
    }

    val colorScheme = if (
        appearance.accentMode == AccentMode.MATERIAL_YOU &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        val dynamic = if (isDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        applyDynamicAccents(baseScheme, dynamic)
    } else {
        val seed = when (appearance.accentMode) {
            AccentMode.CUSTOM_HEX ->
                UiAppearance.parseColor(appearance.customAccentHex)
                    ?: UiAppearance.parseColor(appearance.accentPreset.hex)
                    ?: Color(0xFF4ADE80)
            AccentMode.PRESET, AccentMode.MATERIAL_YOU ->
                UiAppearance.parseColor(appearance.accentPreset.hex)
                    ?: Color(0xFF4ADE80)
        }
        remember(baseScheme, seed, isDark) {
            applyAccentSeed(baseScheme, seed, isDark)
        }
    }

    val semantics = when (resolvedCanvas) {
        ThemeCanvas.AMOLED -> AmoledSemanticColors
        ThemeCanvas.MIDNIGHT_NAVY -> MidnightNavySemanticColors
        ThemeCanvas.SLATE_DARK -> SlateDarkSemanticColors
        ThemeCanvas.WARM_PAPER -> WarmPaperSemanticColors
        ThemeCanvas.LIGHT -> LightSemanticColors
        ThemeCanvas.SYSTEM -> if (isDark) SlateDarkSemanticColors else LightSemanticColors
    }

    val motionConfig = remember(appearance.motionPreset, appearance.motionSpeed) {
        SpdhostMotionConfig(appearance.motionPreset, appearance.motionSpeed)
    }
    val glassShapes = remember(appearance.cornerStyle) {
        SpdhostGlassShapes.from(appearance.cornerStyle)
    }
    val densityMetrics = remember(appearance.density) {
        SpdhostDensityMetrics.from(appearance.density)
    }
    val m3Shapes = remember(glassShapes) {
        Shapes(
            small = glassShapes.button,
            medium = glassShapes.bento,
            large = glassShapes.card,
        )
    }

    CompositionLocalProvider(
        LocalSpdhostColors provides semantics,
        LocalIsAmoled provides isAmoled,
        LocalIsDarkTheme provides isDark,
        LocalLiquidGlass provides appearance.isGlassEnabled,
        LocalUiAppearance provides appearance,
        LocalMotionConfig provides motionConfig,
        LocalGlassShapes provides glassShapes,
        LocalUiDensity provides densityMetrics,
        LocalHapticsEnabled provides appearance.hapticsEnabled,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SpdhostTypography,
            shapes = m3Shapes,
            content = content,
        )
    }
}

@Composable
fun SpdhostTheme(
    themeMode: ThemeMode,
    liquidGlass: Boolean = true,
    content: @Composable () -> Unit,
) {
    SpdhostTheme(
        appearance = UiAppearance.fromLegacy(themeMode, liquidGlass),
        content = content,
    )
}
