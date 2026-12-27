package io.github.seuj09.spdhost.ui

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearancePrefsTest {

    private class MemoryPrefs : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && map.containsKey(key)) map[key] as? String else defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key != null && map.containsKey(key)) map[key] as? MutableSet<String> else defValues
        override fun getInt(key: String?, defValue: Int): Int =
            if (key != null && map.containsKey(key)) (map[key] as? Int) ?: defValue else defValue
        override fun getLong(key: String?, defValue: Long): Long =
            if (key != null && map.containsKey(key)) (map[key] as? Long) ?: defValue else defValue
        override fun getFloat(key: String?, defValue: Float): Float =
            if (key != null && map.containsKey(key)) (map[key] as? Float) ?: defValue else defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key != null && map.containsKey(key)) (map[key] as? Boolean) ?: defValue else defValue
        override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }

    @Test fun defaultsUseExpressiveAutoLimeAndGlassOff() {
        val d = UiAppearance.Default
        assertEquals(UiStyle.EXPRESSIVE, d.uiStyle)
        assertEquals(ThemeCanvas.SYSTEM, d.canvas)
        assertEquals(AccentMode.PRESET, d.accentMode)
        assertEquals(AccentPreset.LIME, d.accentPreset)
        assertEquals(GlassIntensity.OFF, d.glassIntensity)
        assertFalse(d.isGlassEnabled)
        assertEquals("Expressive · Auto", d.summaryText())
    }

    @Test fun emptyPrefsLoadDefaultsCleanly() {
        val prefs = MemoryPrefs()
        val loaded = UiAppearance.loadFrom(prefs)
        assertEquals(UiAppearance.Default, loaded)
        assertEquals(ThemeCanvas.SYSTEM, loaded.canvas)
        assertEquals(UiStyle.EXPRESSIVE, loaded.uiStyle)
        assertEquals(GlassIntensity.OFF, loaded.glassIntensity)
    }

    @Test fun uiStyleAndFieldsRoundTripThroughPrefs() {
        val prefs = MemoryPrefs()
        val obsidian = UiAppearance(
            uiStyle = UiStyle.MINIMAL_OBSIDIAN,
            canvas = ThemeCanvas.SLATE_DARK,
            accentMode = AccentMode.CUSTOM_HEX,
            accentPreset = AccentPreset.EMERALD,
            customAccentHex = "3ce582",
            motionPreset = MotionPreset.SNAPPY,
            motionSpeed = MotionSpeed.FAST,
            glassIntensity = GlassIntensity.OFF,
            cornerStyle = CornerStyle.BALANCED,
            density = UiDensity.COMPACT,
            hapticsEnabled = false,
        )
        UiAppearance.saveTo(prefs, obsidian)

        val reloaded = UiAppearance.loadFrom(prefs)
        assertEquals(UiStyle.MINIMAL_OBSIDIAN, reloaded.uiStyle)
        assertEquals(ThemeCanvas.SLATE_DARK, reloaded.canvas)
        assertEquals(AccentMode.CUSTOM_HEX, reloaded.accentMode)
        assertEquals("#3CE582", reloaded.customAccentHex)
        assertEquals(MotionPreset.SNAPPY, reloaded.motionPreset)
        assertEquals(MotionSpeed.FAST, reloaded.motionSpeed)
        assertEquals(UiDensity.COMPACT, reloaded.density)
        assertFalse(reloaded.hapticsEnabled)
        assertEquals("Minimal Obsidian · Dark", reloaded.summaryText())
        assertEquals(ThemeMode.DARK, reloaded.toLegacyThemeMode())
    }

    @Test fun unknownUiStyleKeyFallsBackToExpressive() {
        assertEquals(UiStyle.EXPRESSIVE, UiStyle.fromKey(null))
        assertEquals(UiStyle.EXPRESSIVE, UiStyle.fromKey("unknown_style"))
        assertEquals(UiStyle.MINIMAL_OBSIDIAN, UiStyle.fromKey("obsidian"))
    }

    @Test fun legacyThemeCanvasAndThemeModeMigrateCleanly() {
        val legacyAmoledPrefs = MemoryPrefs().apply {
            edit().putString("ui_theme_mode", "amoled").apply()
        }
        val amoled = UiAppearance.loadFrom(legacyAmoledPrefs)
        assertEquals(ThemeCanvas.AMOLED, amoled.canvas)
        assertEquals(ThemeMode.AMOLED, amoled.toLegacyThemeMode())
        assertEquals("Expressive · AMOLED", amoled.summaryText())

        val legacyMidnightPrefs = MemoryPrefs().apply {
            edit().putString("ui_canvas", "midnight").apply()
        }
        val midnight = UiAppearance.loadFrom(legacyMidnightPrefs)
        assertEquals(ThemeCanvas.MIDNIGHT_NAVY, midnight.canvas)
        assertEquals(ThemeCanvas.SLATE_DARK, midnight.canvas.normalizedForUi())
        assertTrue(midnight.resolvedIsDark(systemDark = false))
        assertEquals(ThemeMode.DARK, midnight.toLegacyThemeMode())
        assertEquals("Expressive · Dark", midnight.summaryText())

        val legacyPaperPrefs = MemoryPrefs().apply {
            edit().putString("ui_canvas", "paper").apply()
        }
        val paper = UiAppearance.loadFrom(legacyPaperPrefs)
        assertEquals(ThemeCanvas.WARM_PAPER, paper.canvas)
        assertEquals(ThemeCanvas.LIGHT, paper.canvas.normalizedForUi())
        assertFalse(paper.resolvedIsDark(systemDark = true))
        assertEquals(ThemeMode.LIGHT, paper.toLegacyThemeMode())
        assertEquals("Expressive · Light", paper.summaryText())

        assertEquals(
            listOf(ThemeCanvas.SYSTEM, ThemeCanvas.SLATE_DARK, ThemeCanvas.LIGHT, ThemeCanvas.AMOLED),
            ThemeCanvas.uiChoices,
        )
    }

    @Test fun normalizeHexValidatesSixDigitHex() {
        assertEquals("#C6F378", UiAppearance.normalizeHex("c6f378"))
        assertEquals("#3CE582", UiAppearance.normalizeHex("  #3ce582 "))
        assertNull(UiAppearance.normalizeHex("#12345"))
        assertNull(UiAppearance.normalizeHex("ZZZZZZ"))
    }
}
