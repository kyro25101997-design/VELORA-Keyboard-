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
        bgColor = Color.parseColor("#E5E8EE"),           // Soft Cool Light Gray Background
        keyNormalColor = Color.parseColor("#FFFFFF"),    // Pure White Keycap
        keyPressedColor = Color.parseColor("#DCE1E9"),   // Soft Tap Highlight
        keySpecialColor = Color.parseColor("#D5DAE3"),   // Subtle Muted Special Key
        keySpecialPressedColor = Color.parseColor("#FFFFFF"),
        keyShadowColor = Color.TRANSPARENT,              // Clean Flat Look (No Dark Shadow)
        keyBorderColor = Color.parseColor("#C5CBD6"),    // Crisp 1dp Keycap Outline
        textColor = Color.parseColor("#111827")          // Deep Charcoal Text
    ),
    IOS_DARK(
        id = "ios_dark",
        bgColor = Color.parseColor("#1B1B1B"),
        keyNormalColor = Color.parseColor("#4A4A4C"),
        keyPressedColor = Color.parseColor("#6E6E70"),
        keySpecialColor = Color.parseColor("#2C2C2E"),
        keySpecialPressedColor = Color.parseColor("#4A4A4C"),
        keyShadowColor = Color.parseColor("#121212"),
        keyBorderColor = Color.TRANSPARENT,
        textColor = Color.parseColor("#FFFFFF")
    ),
    LIQUID_GLASS(
        id = "liquid_glass",
        bgColor = Color.parseColor("#D4141C2B"),
        keyNormalColor = Color.parseColor("#38FFFFFF"),
        keyPressedColor = Color.parseColor("#66FFFFFF"),
        keySpecialColor = Color.parseColor("#2494A3B8"),
        keySpecialPressedColor = Color.parseColor("#5294A3B8"),
        keyShadowColor = Color.parseColor("#33000000"),
        keyBorderColor = Color.parseColor("#66FFFFFF"),
        textColor = Color.parseColor("#FFFFFF"),
        isGlass = true
    );

    fun next(): KeyboardTheme {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
