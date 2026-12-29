package com.velora.keyboard.prefs

import android.content.Context
import android.content.res.Configuration
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeMode
import com.velora.keyboard.i18n.UiLang

object KeyboardPrefs {
    private const val PREF_NAME = "velora_keyboard_prefs"
    private const val KEY_HEIGHT_SCALE = "key_height_scale"
    private const val KEY_THEME_ID = "key_theme_id"
    private const val KEY_THEME_MODE = "key_theme_mode"
    private const val KEY_HAPTIC_ENABLED = "key_haptic_enabled"
    private const val KEY_SOUND_ENABLED = "key_sound_enabled"
    private const val KEY_SHOW_HINTS = "key_show_hints"

    const val MODE_AUTO = "auto"
    const val MODE_IOS_LIGHT = "ios_light"
    const val MODE_IOS_DARK = "ios_dark"
    const val MODE_LIQUID_GLASS = "liquid_glass"

    fun getUiLang(context: Context): UiLang {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("ui_lang", UiLang.AUTO.code) ?: UiLang.AUTO.code
        return UiLang.entries.firstOrNull { it.code == raw } ?: UiLang.AUTO
    }

    fun setUiLang(context: Context, lang: UiLang) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("ui_lang", lang.code).apply()
    }

    fun getHeightScale(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_HEIGHT_SCALE, 118).coerceIn(80, 140)

    fun setHeightScale(context: Context, scalePercent: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_HEIGHT_SCALE, scalePercent.coerceIn(80, 140)).apply()
    }

    fun getThemeMode(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_THEME_MODE, MODE_AUTO) ?: MODE_AUTO

    fun setThemeMode(context: Context, mode: String) {
        val valid = setOf(MODE_AUTO, MODE_IOS_LIGHT, MODE_IOS_DARK, MODE_LIQUID_GLASS)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_MODE, mode.takeIf { it in valid } ?: MODE_AUTO).apply()
    }

    fun resolveActiveTheme(context: Context): KeyboardTheme {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isSystemDark = night == Configuration.UI_MODE_NIGHT_YES
        return KeyboardTheme.resolve(getThemeMode(context), isSystemDark)
    }

    fun cycleNextThemeMode(context: Context): Pair<String, KeyboardTheme> {
        val nextMode = when (getThemeMode(context)) {
            MODE_AUTO -> MODE_IOS_LIGHT
            MODE_IOS_LIGHT -> MODE_IOS_DARK
            MODE_IOS_DARK -> MODE_LIQUID_GLASS
            else -> MODE_AUTO
        }
        setThemeMode(context, nextMode)
        val label = when (nextMode) {
            MODE_AUTO -> "Auto"
            MODE_IOS_LIGHT -> "iOS Light"
            MODE_IOS_DARK -> "iOS Dark"
            else -> "Liquid Glass"
        }
        return label to resolveActiveTheme(context)
    }

    fun getTheme(context: Context): KeyboardTheme = resolveActiveTheme(context)

    fun setTheme(context: Context, theme: KeyboardTheme) {
        setThemeMode(context, when (theme.mode) {
            ThemeMode.AUTO -> MODE_AUTO
            ThemeMode.IOS_LIGHT -> MODE_IOS_LIGHT
            ThemeMode.IOS_DARK -> MODE_IOS_DARK
            ThemeMode.LIQUID_GLASS -> MODE_LIQUID_GLASS
        })
    }

    fun isHapticEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_HAPTIC_ENABLED, true)

    fun setHapticEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_HAPTIC_ENABLED, enabled).apply()
    }

    fun isSoundEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SOUND_ENABLED, true)

    fun setSoundEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
    }

    fun isShowHintsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_HINTS, false)
    }

    fun setShowHintsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOW_HINTS, enabled)
            .apply()
    }
}
