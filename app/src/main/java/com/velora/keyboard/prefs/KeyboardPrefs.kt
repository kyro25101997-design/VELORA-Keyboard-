package com.velora.keyboard.prefs

import android.content.Context
import com.velora.keyboard.theme.KeyboardTheme

object KeyboardPrefs {
    private const val PREF_NAME = "velora_keyboard_prefs"
    private const val KEY_HEIGHT_SCALE = "key_height_scale"
    private const val KEY_THEME_ID = "key_theme_id"
    private const val KEY_HAPTIC_ENABLED = "key_haptic_enabled"
    private const val KEY_SOUND_ENABLED = "key_sound_enabled"

    fun getHeightScale(context: Context): Int {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_HEIGHT_SCALE, 110)
    }

    fun setHeightScale(context: Context, scalePercent: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_HEIGHT_SCALE, scalePercent.coerceIn(80, 140))
            .apply()
    }

    fun getTheme(context: Context): KeyboardTheme {
        val id = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_ID, KeyboardTheme.IOS_LIGHT.id)
        return KeyboardTheme.entries.find { it.id == id } ?: KeyboardTheme.IOS_LIGHT
    }

    fun setTheme(context: Context, theme: KeyboardTheme) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_ID, theme.id)
            .apply()
    }

    fun isHapticEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAPTIC_ENABLED, true)
    }

    fun setHapticEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HAPTIC_ENABLED, enabled)
            .apply()
    }

    fun isSoundEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SOUND_ENABLED, true)
    }

    fun setSoundEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SOUND_ENABLED, enabled)
            .apply()
    }
}
