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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.seuj09.spdhost.R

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

val DisplayFontFamily: FontFamily = FontFamily(
    Font(R.font.display_bold, FontWeight.Bold),
    Font(R.font.display_extrabold, FontWeight.ExtraBold),
)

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

/**
 * Curated tonal and structural palette for Material 3 Expressive (Dark/Light/AMOLED/Dynamic)
 * and Minimal Obsidian styles.
 */
@Immutable
data class SpdhostExpressiveColors(
    val canvas: Color,
    val surface: Color,
    val surfaceBorder: Color,
    val hero: Color,
    val onHero: Color,
    val heroOrb: Color,
    val heroPrimaryPill: Color,
    val onHeroPrimaryPill: Color,
    val heroSecondaryPill: Color,
    val onHeroSecondaryPill: Color,
    val bentoRead: Color,
    val onBentoRead: Color,
    val bentoPing: Color,
    val onBentoPing: Color,
    val bentoSmoke: Color,
    val onBentoSmoke: Color,
    val bentoUid: Color,
    val onBentoUid: Color,
    val storageHero: Color,
    val onStorageHero: Color,
    val dangerHero: Color,
    val onDangerHero: Color,
    val navContainer: Color,
    val navActivePill: Color,
    val navActiveText: Color,
    val navInactiveText: Color,
    val emerald: Color,
    val amber: Color,
    val crimson: Color,
)

private val ExpressiveDarkPalette = SpdhostExpressiveColors(
    canvas = Color(0xFF0D110E),
    surface = Color(0xFF161B17),
    surfaceBorder = Color(0xFF262E27),
    hero = Color(0xFF2E530B),
    onHero = Color(0xFFC6F378),
    heroOrb = Color(0xFF53752E),
    heroPrimaryPill = Color(0xFFC6F378),
    onHeroPrimaryPill = Color(0xFF122003),
    heroSecondaryPill = Color(0xFF3D6814),
    onHeroSecondaryPill = Color(0xFFDCF8A4),
    bentoRead = Color(0xFF692D1E),
    onBentoRead = Color(0xFFFFDCD2),
    bentoPing = Color(0xFF184569),
    onBentoPing = Color(0xFFD1E9FF),
    bentoSmoke = Color(0xFF43247E),
    onBentoSmoke = Color(0xFFE7DCFF),
    bentoUid = Color(0xFF5A420A),
    onBentoUid = Color(0xFFFFE8A3),
    storageHero = Color(0xFF4B278F),
    onStorageHero = Color(0xFFF0E8FF),
    dangerHero = Color(0xFF7E1E16),
    onDangerHero = Color(0xFFFFE5E2),
    navContainer = Color(0xFF161B17),
    navActivePill = Color(0xFF355E0E),
    navActiveText = Color(0xFFC6F378),
    navInactiveText = Color(0xFF9EA89D),
    emerald = Color(0xFF3CE582),
    amber = Color(0xFFF5B731),
    crimson = Color(0xFFF85149),
)

private val ExpressiveLightPalette = SpdhostExpressiveColors(
    canvas = Color(0xFFF7F9F4),
    surface = Color(0xFFECEFE8),
    surfaceBorder = Color(0xFFD2D8CC),
    hero = Color(0xFFB6F462),
    onHero = Color(0xFF111E04),
    heroOrb = Color(0xFFC7F782),
    heroPrimaryPill = Color(0xFF141F06),
    onHeroPrimaryPill = Color(0xFFFFFFFF),
    heroSecondaryPill = Color(0xFF9EE048),
    onHeroSecondaryPill = Color(0xFF111E04),
    bentoRead = Color(0xFFFDD8CD),
    onBentoRead = Color(0xFF3B130A),
    bentoPing = Color(0xFFCFE6FF),
    onBentoPing = Color(0xFF08243E),
    bentoSmoke = Color(0xFFE3D7FF),
    onBentoSmoke = Color(0xFF220E4E),
    bentoUid = Color(0xFFFFE699),
    onBentoUid = Color(0xFF332200),
    storageHero = Color(0xFFE4D7FF),
    onStorageHero = Color(0xFF250D54),
    dangerHero = Color(0xFFFFDAD6),
    onDangerHero = Color(0xFF410002),
    navContainer = Color(0xFFECEFE8),
    navActivePill = Color(0xFFB6F462),
    navActiveText = Color(0xFF111E04),
    navInactiveText = Color(0xFF4B5546),
    emerald = Color(0xFF16803C),
    amber = Color(0xFFB45309),
    crimson = Color(0xFFB91C1C),
)

private val MinimalObsidianDarkPalette = SpdhostExpressiveColors(
    canvas = Color(0xFF0B0F10),
    surface = Color(0xFF13181A),
    surfaceBorder = Color(0xFF222A2D),
    hero = Color(0xFF13181A),
    onHero = Color(0xFFEEF3F5),
    heroOrb = Color(0xFF1B2326),
    heroPrimaryPill = Color(0xFF3CE582),
    onHeroPrimaryPill = Color(0xFF061A0E),
    heroSecondaryPill = Color(0xFF1A2225),
    onHeroSecondaryPill = Color(0xFFD6E0E4),
    bentoRead = Color(0xFF13181A),
    onBentoRead = Color(0xFFEEF3F5),
    bentoPing = Color(0xFF13181A),
    onBentoPing = Color(0xFFEEF3F5),
    bentoSmoke = Color(0xFF13181A),
    onBentoSmoke = Color(0xFFEEF3F5),
    bentoUid = Color(0xFF13181A),
    onBentoUid = Color(0xFFEEF3F5),
    storageHero = Color(0xFF13181A),
    onStorageHero = Color(0xFFEEF3F5),
    dangerHero = Color(0xFF241615),
    onDangerHero = Color(0xFFFFDAD6),
    navContainer = Color(0xFF111618),
    navActivePill = Color(0xFF172A21),
    navActiveText = Color(0xFF3CE582),
    navInactiveText = Color(0xFF839198),
    emerald = Color(0xFF3CE582),
    amber = Color(0xFFF5B731),
    crimson = Color(0xFFF85149),
)

private val MinimalObsidianLightPalette = SpdhostExpressiveColors(
    canvas = Color(0xFFF4F6F7),
    surface = Color(0xFFFFFFFF),
    surfaceBorder = Color(0xFFD4DDE1),
    hero = Color(0xFFFFFFFF),
    onHero = Color(0xFF0F171A),
    heroOrb = Color(0xFFE7EEF0),
    heroPrimaryPill = Color(0xFF16803C),
    onHeroPrimaryPill = Color(0xFFFFFFFF),
    heroSecondaryPill = Color(0xFFEAF0F2),
    onHeroSecondaryPill = Color(0xFF0F171A),
    bentoRead = Color(0xFFFFFFFF),
    onBentoRead = Color(0xFF0F171A),
    bentoPing = Color(0xFFFFFFFF),
    onBentoPing = Color(0xFF0F171A),
    bentoSmoke = Color(0xFFFFFFFF),
    onBentoSmoke = Color(0xFF0F171A),
    bentoUid = Color(0xFFFFFFFF),
    onBentoUid = Color(0xFF0F171A),
    storageHero = Color(0xFFFFFFFF),
    onStorageHero = Color(0xFF0F171A),
    dangerHero = Color(0xFFFEECEB),
    onDangerHero = Color(0xFF5C0A0A),
    navContainer = Color(0xFFE8EEF0),
    navActivePill = Color(0xFFD6F5E3),
    navActiveText = Color(0xFF0A4D22),
    navInactiveText = Color(0xFF526168),
    emerald = Color(0xFF16803C),
    amber = Color(0xFFB45309),
    crimson = Color(0xFFDC2626),
)

private val ExpressiveLightSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF2D5A07),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFDDF7B8),
    onSuccessContainer = Color(0xFF111E04),
    warning = Color(0xFFB45309),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE699),
    onWarningContainer = Color(0xFF332200),
    info = Color(0xFF155FA0),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFCFE6FF),
    onInfoContainer = Color(0xFF08243E),
    danger = Color(0xFFB91C1C),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFFDAD6),
    onDangerContainer = Color(0xFF410002),
    monoSurface = Color(0xFFE6EAE1),
    monoBorder = Color(0xFFC8D0C1),
)

private val ExpressiveDarkSemanticColors = SpdhostSemanticColors(
    success = Color(0xFFC6F378),
    onSuccess = Color(0xFF122003),
    successContainer = Color(0xFF2E530B),
    onSuccessContainer = Color(0xFFC6F378),
    warning = Color(0xFFF5B731),
    onWarning = Color(0xFF2F1D00),
    warningContainer = Color(0xFF4B3708),
    onWarningContainer = Color(0xFFFFE8A3),
    info = Color(0xFF7CC0FF),
    onInfo = Color(0xFF06233C),
    infoContainer = Color(0xFF184569),
    onInfoContainer = Color(0xFFD1E9FF),
    danger = Color(0xFFF87171),
    onDanger = Color(0xFF3D0609),
    dangerContainer = Color(0xFF6B1A13),
    onDangerContainer = Color(0xFFFFE5E2),
    monoSurface = Color(0xFF121713),
    monoBorder = Color(0xFF262E27),
)

private val ObsidianDarkSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF3CE582),
    onSuccess = Color(0xFF061A0E),
    successContainer = Color(0xFF142A1E),
    onSuccessContainer = Color(0xFFB7F7D0),
    warning = Color(0xFFF5B731),
    onWarning = Color(0xFF2E1B00),
    warningContainer = Color(0xFF2D220A),
    onWarningContainer = Color(0xFFFDE68A),
    info = Color(0xFF60A5FA),
    onInfo = Color(0xFF041D38),
    infoContainer = Color(0xFF10233A),
    onInfoContainer = Color(0xFFCAE1FF),
    danger = Color(0xFFF85149),
    onDanger = Color(0xFF380607),
    dangerContainer = Color(0xFF321314),
    onDangerContainer = Color(0xFFFFDAD6),
    monoSurface = Color(0xFF0E1315),
    monoBorder = Color(0xFF222A2D),
)

private val ObsidianLightSemanticColors = SpdhostSemanticColors(
    success = Color(0xFF16803C),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD6F5E3),
    onSuccessContainer = Color(0xFF083B1A),
    warning = Color(0xFFB45309),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF5C2800),
    info = Color(0xFF1565C0),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFD6E6FB),
    onInfoContainer = Color(0xFF0A3061),
    danger = Color(0xFFDC2626),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFEE2E2),
    onDangerContainer = Color(0xFF5C0A0A),
    monoSurface = Color(0xFFECEFF1),
    monoBorder = Color(0xFFD2DBE0),
)

val LocalSpdhostColors = staticCompositionLocalOf { ExpressiveDarkSemanticColors }
val LocalExpressiveColors = staticCompositionLocalOf { ExpressiveDarkPalette }
val LocalUiStyle = staticCompositionLocalOf { UiStyle.EXPRESSIVE }
val LocalIsAmoled = staticCompositionLocalOf { false }
val LocalIsDarkTheme = staticCompositionLocalOf { true }
val LocalLiquidGlass = staticCompositionLocalOf { false }

private val ExpressiveDarkScheme = darkColorScheme(
    primary = Color(0xFFC6F378),
    onPrimary = Color(0xFF122003),
    primaryContainer = Color(0xFF2E530B),
    onPrimaryContainer = Color(0xFFC6F378),
    secondary = Color(0xFF9ED45A),
    onSecondary = Color(0xFF122003),
    secondaryContainer = Color(0xFF223415),
    onSecondaryContainer = Color(0xFFDCF8A4),
    tertiary = Color(0xFFB8A0FF),
    onTertiary = Color(0xFF200C4E),
    tertiaryContainer = Color(0xFF4B278F),
    onTertiaryContainer = Color(0xFFF0E8FF),
    background = Color(0xFF0D110E),
    onBackground = Color(0xFFF1F5EE),
    surface = Color(0xFF0D110E),
    onSurface = Color(0xFFF1F5EE),
    surfaceVariant = Color(0xFF1D231E),
    onSurfaceVariant = Color(0xFFA7B2A5),
    surfaceContainerLowest = Color(0xFF090C0A),
    surfaceContainerLow = Color(0xFF121713),
    surfaceContainer = Color(0xFF161B17),
    surfaceContainerHigh = Color(0xFF1E241F),
    surfaceContainerHighest = Color(0xFF272E28),
    outline = Color(0xFF455044),
    outlineVariant = Color(0xFF262E27),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0609),
    errorContainer = Color(0xFF7E1E16),
    onErrorContainer = Color(0xFFFFE5E2),
)

private val ExpressiveAmoledScheme = ExpressiveDarkScheme.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0C100D),
    surfaceContainer = Color(0xFF131814),
    surfaceContainerHigh = Color(0xFF1B211C),
    surfaceContainerHighest = Color(0xFF232A24),
)

private val ExpressiveLightScheme = lightColorScheme(
    primary = Color(0xFF2D5A07),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB6F462),
    onPrimaryContainer = Color(0xFF111E04),
    secondary = Color(0xFF475C34),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7CE),
    onSecondaryContainer = Color(0xFF111E04),
    tertiary = Color(0xFF4B278F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE4D7FF),
    onTertiaryContainer = Color(0xFF250D54),
    background = Color(0xFFF7F9F4),
    onBackground = Color(0xFF111E04),
    surface = Color(0xFFF7F9F4),
    onSurface = Color(0xFF111E04),
    surfaceVariant = Color(0xFFE4E8DF),
    onSurfaceVariant = Color(0xFF4B5644),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F3EC),
    surfaceContainer = Color(0xFFECEFE8),
    surfaceContainerHigh = Color(0xFFE3E7DF),
    surfaceContainerHighest = Color(0xFFD9DED5),
    outline = Color(0xFF727D6B),
    outlineVariant = Color(0xFFD0D6CA),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val ObsidianDarkScheme = darkColorScheme(
    primary = Color(0xFF3CE582),
    onPrimary = Color(0xFF061A0E),
    primaryContainer = Color(0xFF172A21),
    onPrimaryContainer = Color(0xFF3CE582),
    secondary = Color(0xFF8CA19A),
    onSecondary = Color(0xFF061A0E),
    secondaryContainer = Color(0xFF1A2124),
    onSecondaryContainer = Color(0xFFDCE5E8),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF041D38),
    tertiaryContainer = Color(0xFF12243A),
    onTertiaryContainer = Color(0xFFCAE1FF),
    background = Color(0xFF0B0F10),
    onBackground = Color(0xFFEEF3F5),
    surface = Color(0xFF0B0F10),
    onSurface = Color(0xFFEEF3F5),
    surfaceVariant = Color(0xFF1A2124),
    onSurfaceVariant = Color(0xFF8D9BA1),
    surfaceContainerLowest = Color(0xFF070A0B),
    surfaceContainerLow = Color(0xFF101517),
    surfaceContainer = Color(0xFF13181A),
    surfaceContainerHigh = Color(0xFF1A2124),
    surfaceContainerHighest = Color(0xFF222A2D),
    outline = Color(0xFF3B464B),
    outlineVariant = Color(0xFF222A2D),
    error = Color(0xFFF85149),
    onError = Color(0xFF380607),
    errorContainer = Color(0xFF321314),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val ObsidianAmoledScheme = ObsidianDarkScheme.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0D1113),
    surfaceContainer = Color(0xFF13181A),
)

private val ObsidianLightScheme = lightColorScheme(
    primary = Color(0xFF16803C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6F5E3),
    onPrimaryContainer = Color(0xFF083B1A),
    secondary = Color(0xFF4C5E66),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4EAEF),
    onSecondaryContainer = Color(0xFF0F171A),
    tertiary = Color(0xFF1565C0),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6E6FB),
    onTertiaryContainer = Color(0xFF0A3061),
    background = Color(0xFFF4F6F7),
    onBackground = Color(0xFF0F171A),
    surface = Color(0xFFF4F6F7),
    onSurface = Color(0xFF0F171A),
    surfaceVariant = Color(0xFFE4E9EC),
    onSurfaceVariant = Color(0xFF526168),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFECEFF1),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE3E8EB),
    surfaceContainerHighest = Color(0xFFD4DDE1),
    outline = Color(0xFF728189),
    outlineVariant = Color(0xFFD4DDE1),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF5C0A0A),
)

private val SpdhostTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 36.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.6).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
    ),
    displaySmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 30.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 25.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.15).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.5.sp,
        letterSpacing = 0.05.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.05.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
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

private fun ensureReadableOn(preferred: Color, container: Color): Color =
    if (contrastRatio(preferred, container) >= 4.5f) preferred else UiAppearance.deriveOnColor(container)

private fun tuneAccentForCanvas(seed: Color, isDark: Boolean, canvasBg: Color): Color {
    val minContrast = 4.5f
    if (contrastRatio(seed, canvasBg) >= minContrast) return seed
    val target = if (isDark) Color.White else Color(0xFF0D1408)
    var adjusted = seed
    for (step in 1..15) {
        adjusted = lerp(seed, target, step * 0.06f)
        if (contrastRatio(adjusted, canvasBg) >= minContrast) return adjusted
    }
    return adjusted
}

private fun applyAccentSeed(base: ColorScheme, seed: Color, isDark: Boolean): ColorScheme {
    val primary = tuneAccentForCanvas(seed, isDark, base.background)
    val onPrimary = UiAppearance.deriveOnColor(primary)
    val primaryContainer = if (isDark) {
        lerp(base.surfaceContainerLow, primary, 0.28f)
    } else {
        lerp(base.surfaceContainerLowest, primary, 0.24f)
    }
    val rawOnContainer = if (isDark) {
        lerp(primary, Color.White, 0.58f)
    } else {
        lerp(primary, Color(0xFF0A1006), 0.62f)
    }
    val onPrimaryContainer = ensureReadableOn(rawOnContainer, primaryContainer)

    val secondary = if (isDark) {
        lerp(primary, base.onSurface, 0.28f)
    } else {
        lerp(primary, base.onSurfaceVariant, 0.42f)
    }
    val onSecondary = UiAppearance.deriveOnColor(secondary)
    val secondaryContainer = if (isDark) {
        lerp(base.surfaceContainer, primary, 0.16f)
    } else {
        lerp(base.surfaceContainerLow, primary, 0.12f)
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

private fun deriveExpressiveFromSeed(
    base: SpdhostExpressiveColors,
    seed: Color,
    isDark: Boolean,
    isObsidian: Boolean,
): SpdhostExpressiveColors {
    val accent = tuneAccentForCanvas(seed, isDark, base.canvas)
    if (isObsidian) {
        val pill = if (isDark) lerp(base.navContainer, accent, 0.18f) else lerp(base.navContainer, accent, 0.24f)
        val navText = ensureReadableOn(accent, pill)
        return base.copy(
            heroPrimaryPill = accent,
            onHeroPrimaryPill = UiAppearance.deriveOnColor(accent),
            navActivePill = pill,
            navActiveText = navText,
            emerald = accent,
        )
    }
    val heroBg = if (isDark) {
        lerp(Color(0xFF0E120F), accent, 0.34f)
    } else {
        lerp(Color(0xFFF7F9F4), accent, 0.56f)
    }
    val onHero = ensureReadableOn(
        if (isDark) lerp(accent, Color.White, 0.45f) else lerp(accent, Color(0xFF0A1006), 0.72f),
        heroBg,
    )
    val heroPrimaryPill = if (isDark) lerp(accent, Color.White, 0.18f) else Color(0xFF141F06)
    val onHeroPrimaryPill = UiAppearance.deriveOnColor(heroPrimaryPill)
    val heroSecondaryPill = if (isDark) lerp(heroBg, accent, 0.24f) else lerp(heroBg, Color(0xFF0E1508), 0.12f)
    val onHeroSecondaryPill = ensureReadableOn(onHero, heroSecondaryPill)
    val navActivePill = if (isDark) lerp(base.navContainer, accent, 0.30f) else heroBg
    val navActiveText = ensureReadableOn(onHero, navActivePill)
    return base.copy(
        hero = heroBg,
        onHero = onHero,
        heroOrb = lerp(heroBg, onHero, 0.18f),
        heroPrimaryPill = heroPrimaryPill,
        onHeroPrimaryPill = onHeroPrimaryPill,
        heroSecondaryPill = heroSecondaryPill,
        onHeroSecondaryPill = onHeroSecondaryPill,
        navActivePill = navActivePill,
        navActiveText = navActiveText,
    )
}

private fun deriveExpressiveFromDynamic(
    base: SpdhostExpressiveColors,
    dynamic: ColorScheme,
    isDark: Boolean,
    isObsidian: Boolean,
): SpdhostExpressiveColors {
    if (isObsidian) {
        val accent = tuneAccentForCanvas(dynamic.primary, isDark, base.canvas)
        val pill = if (isDark) lerp(base.navContainer, accent, 0.20f) else dynamic.primaryContainer
        val pillText = ensureReadableOn(if (isDark) accent else dynamic.onPrimaryContainer, pill)
        return base.copy(
            heroPrimaryPill = accent,
            onHeroPrimaryPill = UiAppearance.deriveOnColor(accent),
            navActivePill = pill,
            navActiveText = pillText,
            emerald = accent,
        )
    }
    val hero = dynamic.primaryContainer
    val onHero = ensureReadableOn(dynamic.onPrimaryContainer, hero)
    val heroPrimaryPill = if (isDark) dynamic.primary else dynamic.onPrimaryContainer
    val onHeroPrimaryPill = UiAppearance.deriveOnColor(heroPrimaryPill)
    val heroSecondaryPill = if (isDark) {
        lerp(dynamic.primaryContainer, dynamic.primary, 0.26f)
    } else {
        lerp(dynamic.primaryContainer, dynamic.primary, 0.18f)
    }
    val onHeroSecondaryPill = ensureReadableOn(onHero, heroSecondaryPill)
    val storageHero = dynamic.tertiaryContainer
    val onStorageHero = ensureReadableOn(dynamic.onTertiaryContainer, storageHero)
    val bentoPing = dynamic.secondaryContainer
    val onBentoPing = ensureReadableOn(dynamic.onSecondaryContainer, bentoPing)
    val bentoSmoke = dynamic.tertiaryContainer
    val onBentoSmoke = ensureReadableOn(dynamic.onTertiaryContainer, bentoSmoke)
    val navActivePill = dynamic.primaryContainer
    val navActiveText = ensureReadableOn(dynamic.onPrimaryContainer, navActivePill)
    return base.copy(
        hero = hero,
        onHero = onHero,
        heroOrb = lerp(hero, onHero, 0.16f),
        heroPrimaryPill = heroPrimaryPill,
        onHeroPrimaryPill = onHeroPrimaryPill,
        heroSecondaryPill = heroSecondaryPill,
        onHeroSecondaryPill = onHeroSecondaryPill,
        bentoPing = bentoPing,
        onBentoPing = onBentoPing,
        bentoSmoke = bentoSmoke,
        onBentoSmoke = onBentoSmoke,
        storageHero = storageHero,
        onStorageHero = onStorageHero,
        navActivePill = navActivePill,
        navActiveText = navActiveText,
    )
}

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
        appearance.canvas.normalizedForUi()
    }
    val isAmoled = resolvedCanvas == ThemeCanvas.AMOLED
    val isDark = appearance.resolvedIsDark(systemDark)
    val isObsidian = appearance.uiStyle == UiStyle.MINIMAL_OBSIDIAN

    val baseScheme = when {
        isObsidian && isAmoled -> ObsidianAmoledScheme
        isObsidian && isDark -> ObsidianDarkScheme
        isObsidian -> ObsidianLightScheme
        isAmoled -> ExpressiveAmoledScheme
        isDark -> ExpressiveDarkScheme
        else -> ExpressiveLightScheme
    }

    val baseExpressive = when {
        isObsidian && isDark -> MinimalObsidianDarkPalette.let {
            if (isAmoled) it.copy(canvas = Color(0xFF000000)) else it
        }
        isObsidian -> MinimalObsidianLightPalette
        isDark -> ExpressiveDarkPalette.let {
            if (isAmoled) it.copy(canvas = Color(0xFF000000)) else it
        }
        else -> ExpressiveLightPalette
    }

    val useCuratedDefault = appearance.accentMode == AccentMode.PRESET &&
        ((!isObsidian && appearance.accentPreset == AccentPreset.LIME) ||
            (isObsidian && (appearance.accentPreset == AccentPreset.LIME || appearance.accentPreset == AccentPreset.EMERALD)))

    val dynamicScheme = if (
        appearance.accentMode == AccentMode.MATERIAL_YOU &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        if (isDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else {
        null
    }

    val colorScheme = when {
        dynamicScheme != null -> applyDynamicAccents(baseScheme, dynamicScheme)
        useCuratedDefault -> baseScheme
        else -> {
            val seed = when (appearance.accentMode) {
                AccentMode.CUSTOM_HEX ->
                    UiAppearance.parseColor(appearance.customAccentHex)
                        ?: UiAppearance.parseColor(appearance.accentPreset.hex)
                        ?: baseScheme.primary
                AccentMode.PRESET, AccentMode.MATERIAL_YOU ->
                    UiAppearance.parseColor(appearance.accentPreset.hex)
                        ?: baseScheme.primary
            }
            remember(baseScheme, seed, isDark) {
                applyAccentSeed(baseScheme, seed, isDark)
            }
        }
    }

    val expressiveColors = when {
        dynamicScheme != null -> deriveExpressiveFromDynamic(baseExpressive, dynamicScheme, isDark, isObsidian)
        useCuratedDefault -> baseExpressive
        else -> {
            val seed = when (appearance.accentMode) {
                AccentMode.CUSTOM_HEX ->
                    UiAppearance.parseColor(appearance.customAccentHex)
                        ?: UiAppearance.parseColor(appearance.accentPreset.hex)
                        ?: baseScheme.primary
                AccentMode.PRESET, AccentMode.MATERIAL_YOU ->
                    UiAppearance.parseColor(appearance.accentPreset.hex)
                        ?: baseScheme.primary
            }
            remember(baseExpressive, seed, isDark, isObsidian) {
                deriveExpressiveFromSeed(baseExpressive, seed, isDark, isObsidian)
            }
        }
    }

    val semantics = when {
        isObsidian && isDark -> ObsidianDarkSemanticColors
        isObsidian -> ObsidianLightSemanticColors
        isDark -> ExpressiveDarkSemanticColors
        else -> ExpressiveLightSemanticColors
    }

    val motionConfig = remember(appearance.motionPreset, appearance.motionSpeed) {
        SpdhostMotionConfig(appearance.motionPreset, appearance.motionSpeed)
    }
    val glassShapes = remember(appearance.cornerStyle, appearance.uiStyle) {
        SpdhostGlassShapes.from(appearance.cornerStyle, appearance.uiStyle)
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
        LocalExpressiveColors provides expressiveColors,
        LocalUiStyle provides appearance.uiStyle,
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
    liquidGlass: Boolean = false,
    content: @Composable () -> Unit,
) {
    SpdhostTheme(
        appearance = UiAppearance.fromLegacy(themeMode, liquidGlass),
        content = content,
    )
}
