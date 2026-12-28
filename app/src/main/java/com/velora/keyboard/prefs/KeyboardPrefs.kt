package com.velora.keyboard.prefs

import android.content.Context
import com.velora.keyboard.theme.KeyboardTheme

object KeyboardPrefs {
    private const val PREF_NAME = "velora_keyboard_prefs"
    private const val KEY_HEIGHT_SCALE = "key_height_scale" // 80 to 140 (%)
    private const val KEY_THEME_ID = "key_theme_id"

    fun getHeightScale(context: Context): Int {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_HEIGHT_SCALE, 110) // Default 110% (လက်နှစ်ဖက်နဲ့ရိုက်ရန် သင့်တော်သောအမြင့်)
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
}
