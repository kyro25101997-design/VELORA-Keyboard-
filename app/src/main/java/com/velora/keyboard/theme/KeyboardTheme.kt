package com.velora.keyboard.theme

import android.graphics.Color

enum class ThemeMode { AUTO, IOS_LIGHT, IOS_DARK, LIQUID_GLASS }

data class KeyboardTheme(
    val mode: ThemeMode,
    val bgColor: Int,
    val bgGradientEndColor: Int,
    val topBarBgColor: Int,
    val keyNormalColor: Int,
    val keySpecialColor: Int,
    val keyPressedColor: Int,
    val keySpecialPressedColor: Int,
    val keyShadowColor: Int,
    val keyBorderColor: Int?,
    val keyTopHighlightColor: Int?,
    val shiftActiveBgColor: Int,
    val shiftActiveIconColor: Int,
    val actionReturnBgColor: Int,
    val actionReturnTextColor: Int,
    val textColor: Int,
    val hintTextColor: Int,
    val iconColor: Int,
    val dividerColor: Int,
    val popupBgColor: Int,
    val popupBorderColor: Int,
    val isDark: Boolean
) {
    val isGlass: Boolean get() = mode == ThemeMode.LIQUID_GLASS

    companion object {
        private fun c(value: String) = Color.parseColor(value)

        val IOS_LIGHT = KeyboardTheme(
            ThemeMode.IOS_LIGHT, c("#D1D3D9"), c("#D1D3D9"), c("#D1D3D9"),
            c("#FFFFFF"), c("#AEB3BE"), c("#AEB3BE"), c("#AEB3BE"),
            c("#898A8D"), null, null, c("#FFFFFF"), c("#000000"),
            c("#007AFF"), c("#FFFFFF"), c("#000000"), c("#626873"),
            c("#20242B"), c("#B5BAC4"), c("#FFFFFF"), c("#B5BAC4"), false
        )

        val IOS_DARK = KeyboardTheme(
            ThemeMode.IOS_DARK, c("#1B1B1B"), c("#1B1B1B"), c("#1B1B1B"),
            c("#3A3A3C"), c("#2C2C2E"), c("#636366"), c("#636366"),
            c("#0A0A0A"), null, null, c("#FFFFFF"), c("#000000"),
            c("#0A84FF"), c("#FFFFFF"), c("#FFFFFF"), c("#A1A1AA"),
            c("#F2F2F7"), c("#3A3A3C"), c("#2C2C2E"), c("#55555A"), true
        )

        val LIQUID_GLASS = KeyboardTheme(
            ThemeMode.LIQUID_GLASS, c("#FF141A26"), c("#FF0D111A"), c("#66141A26"),
            c("#2EFFFFFF"), c("#1F94A3B8"), c("#59FFFFFF"), c("#4794A3B8"),
            c("#40000000"), c("#55FFFFFF"), c("#33FFFFFF"),
            c("#66FFFFFF"), c("#FFFFFFFF"), c("#990A84FF"), c("#FFFFFFFF"),
            c("#FFFFFFFF"), c("#BFFFFFFF"), c("#F2F5FA"), c("#40FFFFFF"),
            c("#EE182233"), c("#80FFFFFF"), true
        )

        fun resolve(mode: String, isSystemDark: Boolean): KeyboardTheme = when (mode) {
            "ios_light" -> IOS_LIGHT
            "ios_dark" -> IOS_DARK
            "liquid_glass" -> LIQUID_GLASS
            else -> if (isSystemDark) IOS_DARK else IOS_LIGHT
        }

        fun resolve(mode: ThemeMode, isSystemDark: Boolean): KeyboardTheme = when (mode) {
            ThemeMode.AUTO -> if (isSystemDark) IOS_DARK else IOS_LIGHT
            ThemeMode.IOS_LIGHT -> IOS_LIGHT
            ThemeMode.IOS_DARK -> IOS_DARK
            ThemeMode.LIQUID_GLASS -> LIQUID_GLASS
        }
    }
}
