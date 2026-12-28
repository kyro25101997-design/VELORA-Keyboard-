package com.velora.keyboard.theme

import android.graphics.Color

enum class KeyboardTheme(
    val id: String,
    val bgColor: Int,
    val keyNormalColor: Int,
    val keyPressedColor: Int,
    val keySpecialColor: Int,
    val keySpecialPressedColor: Int,
    val keyShadowColor: Int,
    val keyBorderColor: Int,
    val textColor: Int,
    val isGlass: Boolean = false
) {
    IOS_LIGHT(
        id = "ios_light",
        bgColor = 0xFFE5E8EE.toInt(),
        keyNormalColor = 0xFFFFFFFF.toInt(),
        keyPressedColor = 0xFFDCE1E9.toInt(),
        keySpecialColor = 0xFFD5DAE3.toInt(),
        keySpecialPressedColor = 0xFFFFFFFF.toInt(),
        keyShadowColor = Color.TRANSPARENT,
        keyBorderColor = 0xFFC5CBD6.toInt(),
        textColor = 0xFF111827.toInt()
    ),
    IOS_DARK(
        id = "ios_dark",
        bgColor = 0xFF111622.toInt(),
        keyNormalColor = 0xFF1E2534.toInt(),
        keyPressedColor = 0xFF334155.toInt(),
        keySpecialColor = 0xFF171D2B.toInt(),
        keySpecialPressedColor = 0xFF2A3447.toInt(),
        keyShadowColor = Color.TRANSPARENT,
        keyBorderColor = 0xFF384358.toInt(),
        textColor = 0xFFF1F5F9.toInt()
    ),
    LIQUID_GLASS(
        id = "liquid_glass",
        bgColor = 0xFF131B2E.toInt(),
        keyNormalColor = 0x2EFFFFFF,
        keyPressedColor = 0x59FFFFFF,
        keySpecialColor = 0x1F94A3B8,
        keySpecialPressedColor = 0x4794A3B8,
        keyShadowColor = Color.TRANSPARENT,
        keyBorderColor = 0x8CFFFFFF.toInt(),
        textColor = 0xFFFFFFFF.toInt(),
        isGlass = true
    );

    fun next(): KeyboardTheme {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
