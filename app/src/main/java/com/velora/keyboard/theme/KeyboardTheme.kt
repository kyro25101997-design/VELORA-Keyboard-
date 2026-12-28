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
        bgColor = Color.parseColor("#111622"),           // Deep Slate Dark Navy Background
        keyNormalColor = Color.parseColor("#1E2534"),    // Elevated Dark Keycap
        keyPressedColor = Color.parseColor("#334155"),   // Subtle Slate Highlight on Tap
        keySpecialColor = Color.parseColor("#171D2B"),   // Muted Dark Special Key
        keySpecialPressedColor = Color.parseColor("#2A3447"),
        keyShadowColor = Color.TRANSPARENT,              // Clean Flat Look
        keyBorderColor = Color.parseColor("#384358"),    // Crisp 1dp Slate Keycap Outline
        textColor = Color.parseColor("#F1F5F9")          // Soft Crisp White Text
    ),
    LIQUID_GLASS(
        id = "liquid_glass",
        bgColor = Color.parseColor("#FF131B2E"),           // Solid Deep Glass Base (Zero Color Flicker)
        keyNormalColor = Color.parseColor("#2EFFFFFF"),    // Frosted Glass Keycap
        keyPressedColor = Color.parseColor("#59FFFFFF"),   // Bright Glass Highlight on Tap
        keySpecialColor = Color.parseColor("#1F94A3B8"),   // Smoked Glass Special Key
        keySpecialPressedColor = Color.parseColor("#4794A3B8"),
        keyShadowColor = Color.TRANSPARENT,
        keyBorderColor = Color.parseColor("#8CFFFFFF"),    // Bright Specular Glass Rim
        textColor = Color.parseColor("#FFFFFF"),
        isGlass = true
    );

    fun next(): KeyboardTheme {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
