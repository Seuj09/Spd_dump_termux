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

enum class UiStyle(val key: String, val label: String) {
    EXPRESSIVE("expressive", "Expressive"),
    MINIMAL_OBSIDIAN("obsidian", "Minimal Obsidian");

    companion object {
        fun fromKey(raw: String?): UiStyle =
            entries.firstOrNull { it.key == raw } ?: EXPRESSIVE
    }
}

enum class ThemeCanvas(val key: String, val label: String) {
    AMOLED("amoled", "AMOLED"),
    MIDNIGHT_NAVY("midnight", "Dark"),
    SLATE_DARK("slate", "Dark"),
    WARM_PAPER("paper", "Light"),
    LIGHT("light", "Light"),
    SYSTEM("system", "Auto");

    /** Maps legacy dark/light variants onto the 4 streamlined UI choices. */
    fun normalizedForUi(): ThemeCanvas = when (this) {
        MIDNIGHT_NAVY -> SLATE_DARK
        WARM_PAPER -> LIGHT
        else -> this
    }

    companion object {
        val uiChoices: List<ThemeCanvas> = listOf(SYSTEM, SLATE_DARK, LIGHT, AMOLED)

        fun fromKey(raw: String?): ThemeCanvas =
            entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

enum class AccentMode(val key: String, val label: String) {
    PRESET("preset", "Presets"),
    CUSTOM_HEX("hex", "Custom"),
    MATERIAL_YOU("dynamic", "Material You");

    companion object {
        fun fromKey(raw: String?): AccentMode =
            entries.firstOrNull { it.key == raw } ?: PRESET
    }
}

enum class AccentPreset(val key: String, val label: String, val hex: String) {
    LIME("lime", "Expressive Lime", "#C6F378"),
    EMERALD("emerald", "Emerald", "#3CE582"),
    CYAN("cyan", "Cyan", "#22D3EE"),
    COBALT("cobalt", "Cobalt", "#60A5FA"),
    VIOLET("violet", "Violet", "#A78BFA"),
    AMBER("amber", "Amber", "#FBBF24"),
    ROSE("rose", "Rose", "#FB7185"),
    MONOCHROME("mono", "Mono", "#E2E8F0");

    companion object {
        fun fromKey(raw: String?): AccentPreset =
            entries.firstOrNull { it.key == raw } ?: LIME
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
            entries.firstOrNull { it.key == raw } ?: OFF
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
    val uiStyle: UiStyle = UiStyle.EXPRESSIVE,
    val canvas: ThemeCanvas = ThemeCanvas.SYSTEM,
    val accentMode: AccentMode = AccentMode.PRESET,
    val accentPreset: AccentPreset = AccentPreset.LIME,
    val customAccentHex: String = "#C6F378",
    val motionPreset: MotionPreset = MotionPreset.SMOOTH,
    val motionSpeed: MotionSpeed = MotionSpeed.NORMAL,
    val glassIntensity: GlassIntensity = GlassIntensity.OFF,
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

    fun summaryText(): String = "${uiStyle.label} · ${canvas.normalizedForUi().label}"

    companion object {
        val Default = UiAppearance()

        private const val KEY_UI_STYLE = "ui_style"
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

        private val DARK_ON_COLOR = Color(0xFF0E1409)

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

        fun fromLegacy(mode: ThemeMode, liquidGlass: Boolean = false): UiAppearance {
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
            val uiStyle = UiStyle.fromKey(prefs.getString(KEY_UI_STYLE, null))

            val canvasRaw = prefs.getString(KEY_CANVAS, null)
            val canvas = if (canvasRaw != null) {
                ThemeCanvas.fromKey(canvasRaw)
            } else if (prefs.contains(KEY_LEGACY_THEME_MODE)) {
                when (ThemeMode.fromKey(prefs.getString(KEY_LEGACY_THEME_MODE, null))) {
                    ThemeMode.AMOLED -> ThemeCanvas.AMOLED
                    ThemeMode.DARK -> ThemeCanvas.SLATE_DARK
                    ThemeMode.LIGHT -> ThemeCanvas.LIGHT
                    ThemeMode.SYSTEM -> ThemeCanvas.SYSTEM
                }
            } else {
                Default.canvas
            }

            val glassRaw = prefs.getString(KEY_GLASS_INTENSITY, null)
            val glassIntensity = if (glassRaw != null) {
                GlassIntensity.fromKey(glassRaw)
            } else if (prefs.contains(KEY_LEGACY_LIQUID_GLASS)) {
                if (prefs.getBoolean(KEY_LEGACY_LIQUID_GLASS, false)) {
                    GlassIntensity.BALANCED
                } else {
                    GlassIntensity.OFF
                }
            } else {
                Default.glassIntensity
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
                uiStyle = uiStyle,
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
                .putString(KEY_UI_STYLE, value.uiStyle.key)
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
        fun from(style: CornerStyle, uiStyle: UiStyle = UiStyle.EXPRESSIVE): SpdhostGlassShapes = when (uiStyle) {
            UiStyle.MINIMAL_OBSIDIAN -> when (style) {
                CornerStyle.SHARP -> SpdhostGlassShapes(
                    cardRadius = 14.dp,
                    bentoRadius = 12.dp,
                    sheetRadius = 18.dp,
                    dialogRadius = 16.dp,
                    innerRadius = 10.dp,
                    buttonRadius = 12.dp,
                    iconTileRadius = 10.dp,
                    dockRadius = 24.dp,
                    topBarRadius = 14.dp,
                    chipShape = CircleShape,
                )
                CornerStyle.BALANCED -> SpdhostGlassShapes(
                    cardRadius = 20.dp,
                    bentoRadius = 16.dp,
                    sheetRadius = 24.dp,
                    dialogRadius = 20.dp,
                    innerRadius = 14.dp,
                    buttonRadius = 24.dp,
                    iconTileRadius = 12.dp,
                    dockRadius = 28.dp,
                    topBarRadius = 18.dp,
                    chipShape = CircleShape,
                )
                CornerStyle.PILL -> SpdhostGlassShapes(
                    cardRadius = 24.dp,
                    bentoRadius = 20.dp,
                    sheetRadius = 28.dp,
                    dialogRadius = 24.dp,
                    innerRadius = 18.dp,
                    buttonRadius = 28.dp,
                    iconTileRadius = 14.dp,
                    dockRadius = 32.dp,
                    topBarRadius = 22.dp,
                    chipShape = CircleShape,
                )
            }

            UiStyle.EXPRESSIVE -> when (style) {
                CornerStyle.SHARP -> SpdhostGlassShapes(
                    cardRadius = 16.dp,
                    bentoRadius = 14.dp,
                    sheetRadius = 20.dp,
                    dialogRadius = 18.dp,
                    innerRadius = 12.dp,
                    buttonRadius = 14.dp,
                    iconTileRadius = 12.dp,
                    dockRadius = 24.dp,
                    topBarRadius = 16.dp,
                    chipShape = RoundedCornerShape(12.dp),
                )
                CornerStyle.BALANCED -> SpdhostGlassShapes(
                    cardRadius = 26.dp,
                    bentoRadius = 24.dp,
                    sheetRadius = 28.dp,
                    dialogRadius = 26.dp,
                    innerRadius = 18.dp,
                    buttonRadius = 28.dp,
                    iconTileRadius = 16.dp,
                    dockRadius = 32.dp,
                    topBarRadius = 22.dp,
                    chipShape = CircleShape,
                )
                CornerStyle.PILL -> SpdhostGlassShapes(
                    cardRadius = 28.dp,
                    bentoRadius = 26.dp,
                    sheetRadius = 32.dp,
                    dialogRadius = 28.dp,
                    innerRadius = 22.dp,
                    buttonRadius = 32.dp,
                    iconTileRadius = 18.dp,
                    dockRadius = 36.dp,
                    topBarRadius = 26.dp,
                    chipShape = CircleShape,
                )
            }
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
                tilePadding = 12.dp,
                tileMinHeight = 88.dp,
                buttonHorizontalPadding = 14.dp,
                buttonVerticalPadding = 9.dp,
                buttonMinHeight = 40.dp,
                chipHorizontalPadding = 12.dp,
                chipVerticalPadding = 6.dp,
                bannerHorizontalPadding = 12.dp,
                bannerVerticalPadding = 9.dp,
            )
            UiDensity.COMFORTABLE -> SpdhostDensityMetrics(
                cardPadding = 16.dp,
                cardSpacing = 10.dp,
                sectionGap = 14.dp,
                tilePadding = 16.dp,
                tileMinHeight = 104.dp,
                buttonHorizontalPadding = 18.dp,
                buttonVerticalPadding = 12.dp,
                buttonMinHeight = 44.dp,
                chipHorizontalPadding = 14.dp,
                chipVerticalPadding = 8.dp,
                bannerHorizontalPadding = 14.dp,
                bannerVerticalPadding = 11.dp,
            )
        }
    }
}

val LocalUiAppearance = staticCompositionLocalOf { UiAppearance.Default }
val LocalMotionConfig = staticCompositionLocalOf { SpdhostMotionConfig() }
val LocalGlassShapes = staticCompositionLocalOf { SpdhostGlassShapes.from(CornerStyle.BALANCED) }
val LocalUiDensity = staticCompositionLocalOf { SpdhostDensityMetrics.from(UiDensity.COMFORTABLE) }
val LocalHapticsEnabled = staticCompositionLocalOf { true }
