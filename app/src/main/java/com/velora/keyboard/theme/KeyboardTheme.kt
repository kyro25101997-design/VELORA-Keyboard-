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
        bgColor = Color.parseColor("#D1D3D9"),
        keyNormalColor = Color.parseColor("#FFFFFF"),
        keyPressedColor = Color.parseColor("#AEB3BE"),
        keySpecialColor = Color.parseColor("#AEB3BE"),
        keySpecialPressedColor = Color.parseColor("#FFFFFF"),
        keyShadowColor = Color.parseColor("#898A8D"),
        keyBorderColor = Color.TRANSPARENT,
        textColor = Color.parseColor("#000000")
    ),
    IOS_DARK(
        id = "ios_dark",
        bgColor = Color.parseColor("#1B1B1B"),
        keyNormalColor = Color.parseColor("#3A3A3C"),
        keyPressedColor = Color.parseColor("#636366"),
        keySpecialColor = Color.parseColor("#2C2C2E"),
        keySpecialPressedColor = Color.parseColor("#48484A"),
        keyShadowColor = Color.parseColor("#0A0A0A"),
        keyBorderColor = Color.TRANSPARENT,
        textColor = Color.parseColor("#FFFFFF")
    ),
    LIQUID_GLASS(
        id = "liquid_glass",
        bgColor = Color.parseColor("#FF141A26"),
        keyNormalColor = Color.parseColor("#33FFFFFF"),
        keyPressedColor = Color.parseColor("#59FFFFFF"),
        keySpecialColor = Color.parseColor("#1F94A3B8"),
        keySpecialPressedColor = Color.parseColor("#4794A3B8"),
        keyShadowColor = Color.parseColor("#40000000"),
        keyBorderColor = Color.parseColor("#55FFFFFF"),
        textColor = Color.parseColor("#FFFFFF"),
        isGlass = true
    );

    fun next(): KeyboardTheme {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
