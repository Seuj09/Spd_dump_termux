package io.github.seuj09.spdhost.ui

import android.content.SharedPreferences
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

enum class ThemeCanvas(val key: String, val label: String) {
    AMOLED("amoled", "AMOLED"),
    MIDNIGHT_NAVY("midnight", "Midnight"),
    SLATE_DARK("slate", "Slate"),
    WARM_PAPER("paper", "Paper"),
    LIGHT("light", "Light"),
    SYSTEM("system", "System");

    companion object {
        fun fromKey(raw: String?): ThemeCanvas =
            entries.firstOrNull { it.key == raw } ?: AMOLED
    }
}

enum class AccentMode(val key: String, val label: String) {
    PRESET("preset", "Presets"),
    CUSTOM_HEX("hex", "Custom"),
    MATERIAL_YOU("dynamic", "Wallpaper");

    companion object {
        fun fromKey(raw: String?): AccentMode =
            entries.firstOrNull { it.key == raw } ?: PRESET
    }
}

enum class AccentPreset(val key: String, val label: String, val hex: String) {
    EMERALD("emerald", "Emerald", "#4ADE80"),
    CYAN("cyan", "Cyan", "#22D3EE"),
    COBALT("cobalt", "Cobalt", "#60A5FA"),
    VIOLET("violet", "Violet", "#A78BFA"),
    AMBER("amber", "Amber", "#FBBF24"),
    ROSE("rose", "Rose", "#FB7185"),
    MONOCHROME("mono", "Mono", "#E2E8F0");

    companion object {
        fun fromKey(raw: String?): AccentPreset =
            entries.firstOrNull { it.key == raw } ?: EMERALD
    }
}

enum class MotionPreset(val key: String, val label: String) {
    SNAPPY("snappy", "Snappy"),
    SMOOTH("smooth", "Smooth"),
    BOUNCY("bouncy", "Bouncy"),
    REDUCED("reduced", "Reduced"),
    OFF("off", "Off");

    companion object {
        fun fromKey(raw: String?): MotionPreset =
            entries.firstOrNull { it.key == raw } ?: SMOOTH
    }
}

enum class MotionSpeed(val key: String, val label: String, val scale: Float) {
    FAST("fast", "0.75x", 0.75f),
    NORMAL("normal", "1.0x", 1.0f),
    SLOW("slow", "1.35x", 1.35f);

    companion object {
        fun fromKey(raw: String?): MotionSpeed =
            entries.firstOrNull { it.key == raw } ?: NORMAL
    }
}

enum class GlassIntensity(val key: String, val label: String) {
    OFF("off", "Off"),
    SUBTLE("subtle", "Subtle"),
    BALANCED("balanced", "Balanced"),
    FROSTED("frosted", "Frosted");

    companion object {
        fun fromKey(raw: String?): GlassIntensity =
            entries.firstOrNull { it.key == raw } ?: BALANCED
    }
}

enum class CornerStyle(val key: String, val label: String) {
    SHARP("sharp", "Sharp"),
    BALANCED("balanced", "Balanced"),
    PILL("pill", "Pill");

    companion object {
        fun fromKey(raw: String?): CornerStyle =
            entries.firstOrNull { it.key == raw } ?: BALANCED
    }
}

enum class UiDensity(val key: String, val label: String) {
    COMPACT("compact", "Compact"),
    COMFORTABLE("comfortable", "Comfortable");

    companion object {
        fun fromKey(raw: String?): UiDensity =
            entries.firstOrNull { it.key == raw } ?: COMFORTABLE
    }
}

@Immutable
data class UiAppearance(
    val canvas: ThemeCanvas = ThemeCanvas.AMOLED,
    val accentMode: AccentMode = AccentMode.PRESET,
    val accentPreset: AccentPreset = AccentPreset.EMERALD,
    val customAccentHex: String = "#4ADE80",
    val motionPreset: MotionPreset = MotionPreset.SMOOTH,
    val motionSpeed: MotionSpeed = MotionSpeed.NORMAL,
    val glassIntensity: GlassIntensity = GlassIntensity.BALANCED,
    val cornerStyle: CornerStyle = CornerStyle.BALANCED,
    val density: UiDensity = UiDensity.COMFORTABLE,
    val hapticsEnabled: Boolean = true,
) {
    val isGlassEnabled: Boolean
        get() = glassIntensity != GlassIntensity.OFF

    fun resolvedIsDark(systemDark: Boolean): Boolean = when (canvas) {
        ThemeCanvas.AMOLED, ThemeCanvas.MIDNIGHT_NAVY, ThemeCanvas.SLATE_DARK -> true
        ThemeCanvas.WARM_PAPER, ThemeCanvas.LIGHT -> false
        ThemeCanvas.SYSTEM -> systemDark
    }

    fun toLegacyThemeMode(): ThemeMode = when (canvas) {
        ThemeCanvas.AMOLED -> ThemeMode.AMOLED
        ThemeCanvas.MIDNIGHT_NAVY, ThemeCanvas.SLATE_DARK -> ThemeMode.DARK
        ThemeCanvas.WARM_PAPER, ThemeCanvas.LIGHT -> ThemeMode.LIGHT
        ThemeCanvas.SYSTEM -> ThemeMode.SYSTEM
    }

    companion object {
        val Default = UiAppearance()

        private const val KEY_LEGACY_THEME_MODE = "ui_theme_mode"
        private const val KEY_LEGACY_LIQUID_GLASS = "ui_liquid_glass"
        private const val KEY_CANVAS = "ui_canvas"
        private const val KEY_ACCENT_MODE = "ui_accent_mode"
        private const val KEY_ACCENT_PRESET = "ui_accent_preset"
        private const val KEY_CUSTOM_ACCENT_HEX = "ui_custom_accent_hex"
        private const val KEY_MOTION_PRESET = "ui_motion_preset"
        private const val KEY_MOTION_SPEED = "ui_motion_speed"
        private const val KEY_GLASS_INTENSITY = "ui_glass_intensity"
        private const val KEY_CORNER_STYLE = "ui_corner_style"
        private const val KEY_DENSITY = "ui_density"
        private const val KEY_HAPTICS = "ui_haptics"

        private val DARK_ON_COLOR = Color(0xFF050806)

        fun normalizeHex(raw: String): String? {
            val cleaned = raw.trim().removePrefix("#").uppercase(Locale.ROOT)
            if (cleaned.length != 6) return null
            if (cleaned.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
            return "#$cleaned"
        }

        fun parseColor(hex: String): Color? {
            val normalized = normalizeHex(hex) ?: return null
            val rgb = normalized.substring(1).toLongOrNull(16) ?: return null
            return Color(0xFF000000L or rgb)
        }

        fun deriveOnColor(bg: Color): Color {
            val lum = bg.luminance()
            val whiteContrast = 1.05f / (lum + 0.05f)
            val darkContrast = (lum + 0.05f) / (DARK_ON_COLOR.luminance() + 0.05f)
            return if (darkContrast >= whiteContrast) DARK_ON_COLOR else Color.White
        }

        fun fromLegacy(mode: ThemeMode, liquidGlass: Boolean = true): UiAppearance {
            val canvas = when (mode) {
                ThemeMode.AMOLED -> ThemeCanvas.AMOLED
                ThemeMode.DARK -> ThemeCanvas.SLATE_DARK
                ThemeMode.LIGHT -> ThemeCanvas.LIGHT
                ThemeMode.SYSTEM -> ThemeCanvas.SYSTEM
            }
            return Default.copy(
                canvas = canvas,
                glassIntensity = if (liquidGlass) GlassIntensity.BALANCED else GlassIntensity.OFF,
            )
        }

        fun loadFrom(prefs: SharedPreferences): UiAppearance {
            val canvasRaw = prefs.getString(KEY_CANVAS, null)
            val canvas = if (canvasRaw != null) {
                ThemeCanvas.fromKey(canvasRaw)
            } else {
                when (ThemeMode.fromKey(prefs.getString(KEY_LEGACY_THEME_MODE, null))) {
                    ThemeMode.AMOLED -> ThemeCanvas.AMOLED
                    ThemeMode.DARK -> ThemeCanvas.SLATE_DARK
                    ThemeMode.LIGHT -> ThemeCanvas.LIGHT
                    ThemeMode.SYSTEM -> ThemeCanvas.SYSTEM
                }
            }

            val glassRaw = prefs.getString(KEY_GLASS_INTENSITY, null)
            val glassIntensity = if (glassRaw != null) {
                GlassIntensity.fromKey(glassRaw)
            } else if (prefs.contains(KEY_LEGACY_LIQUID_GLASS) && !prefs.getBoolean(KEY_LEGACY_LIQUID_GLASS, true)) {
                GlassIntensity.OFF
            } else {
                GlassIntensity.BALANCED
            }

            val accentMode = AccentMode.fromKey(prefs.getString(KEY_ACCENT_MODE, null))
            val accentPreset = AccentPreset.fromKey(prefs.getString(KEY_ACCENT_PRESET, null))
            val customHex = prefs.getString(KEY_CUSTOM_ACCENT_HEX, null)
                ?.let { normalizeHex(it) }
                ?: Default.customAccentHex
            val motionPreset = MotionPreset.fromKey(prefs.getString(KEY_MOTION_PRESET, null))
            val motionSpeed = MotionSpeed.fromKey(prefs.getString(KEY_MOTION_SPEED, null))
            val cornerStyle = CornerStyle.fromKey(prefs.getString(KEY_CORNER_STYLE, null))
            val density = UiDensity.fromKey(prefs.getString(KEY_DENSITY, null))
            val hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, Default.hapticsEnabled)

            return UiAppearance(
                canvas = canvas,
                accentMode = accentMode,
                accentPreset = accentPreset,
                customAccentHex = customHex,
                motionPreset = motionPreset,
                motionSpeed = motionSpeed,
                glassIntensity = glassIntensity,
                cornerStyle = cornerStyle,
                density = density,
                hapticsEnabled = hapticsEnabled,
            )
        }

        fun saveTo(prefs: SharedPreferences, value: UiAppearance) {
            val safeHex = normalizeHex(value.customAccentHex) ?: Default.customAccentHex
            prefs.edit()
                .putString(KEY_CANVAS, value.canvas.key)
                .putString(KEY_ACCENT_MODE, value.accentMode.key)
                .putString(KEY_ACCENT_PRESET, value.accentPreset.key)
                .putString(KEY_CUSTOM_ACCENT_HEX, safeHex)
                .putString(KEY_MOTION_PRESET, value.motionPreset.key)
                .putString(KEY_MOTION_SPEED, value.motionSpeed.key)
                .putString(KEY_GLASS_INTENSITY, value.glassIntensity.key)
                .putString(KEY_CORNER_STYLE, value.cornerStyle.key)
                .putString(KEY_DENSITY, value.density.key)
                .putBoolean(KEY_HAPTICS, value.hapticsEnabled)
                .putString(KEY_LEGACY_THEME_MODE, value.toLegacyThemeMode().key)
                .putBoolean(KEY_LEGACY_LIQUID_GLASS, value.isGlassEnabled)
                .apply()
        }
    }
}

@Immutable
data class SpdhostMotionConfig(
    val preset: MotionPreset = MotionPreset.SMOOTH,
    val speed: MotionSpeed = MotionSpeed.NORMAL,
) {
    val isEnabled: Boolean get() = preset != MotionPreset.OFF
    val isReduced: Boolean get() = preset == MotionPreset.REDUCED || preset == MotionPreset.OFF
    val allowPressScale: Boolean get() = !isReduced
    val allowPulse: Boolean get() = !isReduced

    fun durationMs(baseMs: Int): Int {
        if (!isEnabled) return 0
        val presetFactor = when (preset) {
            MotionPreset.SNAPPY -> 0.72f
            MotionPreset.SMOOTH -> 1.0f
            MotionPreset.BOUNCY -> 1.10f
            MotionPreset.REDUCED -> 0.55f
            MotionPreset.OFF -> 0f
        }
        return (baseMs * presetFactor * speed.scale).roundToInt().coerceAtLeast(1)
    }

    fun <T> tweenSpec(
        baseMs: Int = 200,
        easing: Easing = FastOutSlowInEasing,
    ): FiniteAnimationSpec<T> =
        if (!isEnabled) snap() else tween(durationMillis = durationMs(baseMs), easing = easing)

    fun <T> springSpec(visibilityThreshold: T? = null): FiniteAnimationSpec<T> {
        if (!isEnabled) return snap()
        if (preset == MotionPreset.REDUCED) {
            return tween(durationMillis = durationMs(140), easing = FastOutSlowInEasing)
        }
        val baseStiffness = when (preset) {
            MotionPreset.SNAPPY -> Spring.StiffnessMedium
            MotionPreset.SMOOTH -> Spring.StiffnessMediumLow
            MotionPreset.BOUNCY -> Spring.StiffnessLow
            else -> Spring.StiffnessMediumLow
        }
        val adjustedStiffness = (baseStiffness / (speed.scale * speed.scale)).coerceIn(120f, 1600f)
        val damping = if (preset == MotionPreset.BOUNCY) {
            Spring.DampingRatioMediumBouncy
        } else {
            Spring.DampingRatioNoBouncy
        }
        return spring(
            dampingRatio = damping,
            stiffness = adjustedStiffness,
            visibilityThreshold = visibilityThreshold,
        )
    }

    fun pressSpringSpec(): FiniteAnimationSpec<Float> {
        if (!allowPressScale) return snap()
        val baseStiffness = when (preset) {
            MotionPreset.SNAPPY -> Spring.StiffnessHigh
            MotionPreset.SMOOTH -> Spring.StiffnessMediumLow
            MotionPreset.BOUNCY -> Spring.StiffnessMediumLow
            else -> Spring.StiffnessMedium
        }
        val damping = if (preset == MotionPreset.BOUNCY) {
            Spring.DampingRatioLowBouncy
        } else {
            Spring.DampingRatioNoBouncy
        }
        return spring(
            dampingRatio = damping,
            stiffness = (baseStiffness / (speed.scale * speed.scale)).coerceIn(200f, 2000f),
        )
    }
}

@Immutable
data class SpdhostGlassShapes(
    val cardRadius: Dp,
    val bentoRadius: Dp,
    val sheetRadius: Dp,
    val dialogRadius: Dp,
    val innerRadius: Dp,
    val buttonRadius: Dp,
    val iconTileRadius: Dp,
    val dockRadius: Dp,
    val topBarRadius: Dp,
    val chipShape: Shape,
) {
    val card: RoundedCornerShape get() = RoundedCornerShape(cardRadius)
    val bento: RoundedCornerShape get() = RoundedCornerShape(bentoRadius)
    val sheet: RoundedCornerShape get() = RoundedCornerShape(topStart = sheetRadius, topEnd = sheetRadius)
    val dialog: RoundedCornerShape get() = RoundedCornerShape(dialogRadius)
    val inner: RoundedCornerShape get() = RoundedCornerShape(innerRadius)
    val button: RoundedCornerShape get() = RoundedCornerShape(buttonRadius)
    val iconTile: RoundedCornerShape get() = RoundedCornerShape(iconTileRadius)
    val dock: RoundedCornerShape get() = RoundedCornerShape(dockRadius)
    val topBar: RoundedCornerShape get() = RoundedCornerShape(topBarRadius)

    companion object {
        fun from(style: CornerStyle): SpdhostGlassShapes = when (style) {
            CornerStyle.SHARP -> SpdhostGlassShapes(
                cardRadius = 12.dp,
                bentoRadius = 10.dp,
                sheetRadius = 16.dp,
                dialogRadius = 14.dp,
                innerRadius = 8.dp,
                buttonRadius = 8.dp,
                iconTileRadius = 8.dp,
                dockRadius = 14.dp,
                topBarRadius = 12.dp,
                chipShape = RoundedCornerShape(8.dp),
            )
            CornerStyle.BALANCED -> SpdhostGlassShapes(
                cardRadius = 22.dp,
                bentoRadius = 18.dp,
                sheetRadius = 26.dp,
                dialogRadius = 24.dp,
                innerRadius = 14.dp,
                buttonRadius = 14.dp,
                iconTileRadius = 12.dp,
                dockRadius = 28.dp,
                topBarRadius = 20.dp,
                chipShape = CircleShape,
            )
            CornerStyle.PILL -> SpdhostGlassShapes(
                cardRadius = 28.dp,
                bentoRadius = 24.dp,
                sheetRadius = 32.dp,
                dialogRadius = 28.dp,
                innerRadius = 20.dp,
                buttonRadius = 24.dp,
                iconTileRadius = 16.dp,
                dockRadius = 34.dp,
                topBarRadius = 26.dp,
                chipShape = CircleShape,
            )
        }
    }
}

@Immutable
data class SpdhostDensityMetrics(
    val cardPadding: Dp,
    val cardSpacing: Dp,
    val sectionGap: Dp,
    val tilePadding: Dp,
    val tileMinHeight: Dp,
    val buttonHorizontalPadding: Dp,
    val buttonVerticalPadding: Dp,
    val buttonMinHeight: Dp,
    val chipHorizontalPadding: Dp,
    val chipVerticalPadding: Dp,
    val bannerHorizontalPadding: Dp,
    val bannerVerticalPadding: Dp,
) {
    companion object {
        fun from(density: UiDensity): SpdhostDensityMetrics = when (density) {
            UiDensity.COMPACT -> SpdhostDensityMetrics(
                cardPadding = 12.dp,
                cardSpacing = 8.dp,
                sectionGap = 10.dp,
                tilePadding = 11.dp,
                tileMinHeight = 92.dp,
                buttonHorizontalPadding = 13.dp,
                buttonVerticalPadding = 8.dp,
                buttonMinHeight = 38.dp,
                chipHorizontalPadding = 10.dp,
                chipVerticalPadding = 5.dp,
                bannerHorizontalPadding = 10.dp,
                bannerVerticalPadding = 8.dp,
            )
            UiDensity.COMFORTABLE -> SpdhostDensityMetrics(
                cardPadding = 16.dp,
                cardSpacing = 10.dp,
                sectionGap = 14.dp,
                tilePadding = 14.dp,
                tileMinHeight = 108.dp,
                buttonHorizontalPadding = 16.dp,
                buttonVerticalPadding = 11.dp,
                buttonMinHeight = 42.dp,
                chipHorizontalPadding = 12.dp,
                chipVerticalPadding = 7.dp,
                bannerHorizontalPadding = 12.dp,
                bannerVerticalPadding = 10.dp,
            )
        }
    }
}

val LocalUiAppearance = staticCompositionLocalOf { UiAppearance.Default }
val LocalMotionConfig = staticCompositionLocalOf { SpdhostMotionConfig() }
val LocalGlassShapes = staticCompositionLocalOf { SpdhostGlassShapes.from(CornerStyle.BALANCED) }
val LocalUiDensity = staticCompositionLocalOf { SpdhostDensityMetrics.from(UiDensity.COMFORTABLE) }
val LocalHapticsEnabled = staticCompositionLocalOf { true }
