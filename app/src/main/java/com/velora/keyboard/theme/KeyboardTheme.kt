package com.velora.keyboard.theme

import android.graphics.Color

enum class ThemeMode(val displayName: String) {
    AUTO("Auto (System)"),
    IOS_LIGHT("iOS Light"),
    IOS_DARK("iOS Dark"),
    LIQUID_GLASS("Liquid Glass");

    fun next(): ThemeMode {
        val values = entries.toTypedArray()
        return values[(ordinal + 1) % values.size]
    }
}

data class KeyboardTheme(
    val mode: ThemeMode,
    val isGlassStyle: Boolean,
    val isDark: Boolean,
    val bgColor: Int,
    val panelSurfaceColor: Int,
    val bgGradientEndColor: Int,
    val keyNormalColor: Int,
    val keyNormalBottomColor: Int,
    val keySpecialColor: Int,
    val keySpecialBottomColor: Int,
    val keyPressedColor: Int,
    val keyPressedBottomColor: Int,
    val keySpecialPressedColor: Int,
    val keyShadowColor: Int,
    val glassBorderTopColor: Int,
    val glassBorderMidColor: Int,
    val glassBorderBottomColor: Int,
    val glassInnerGlossColor: Int,
    val topBarHairlineColor: Int,
    val popupTopBgColor: Int,
    val popupBottomBgColor: Int,
    val shiftActiveBgColor: Int,
    val shiftActiveBottomColor: Int,
    val shiftActiveIconColor: Int,
    val actionReturnBgColor: Int,
    val actionReturnBottomColor: Int,
    val actionReturnTextColor: Int,
    val textColor: Int,
    val hintTextColor: Int,
    val iconColor: Int,
    val dividerColor: Int
) {
    // Compatibility aliases for existing panels and toolbar drawing code.
    val isGlass: Boolean get() = isGlassStyle
    val topBarBgColor: Int get() = bgColor
    val keyBorderColor: Int? get() = if (isGlassStyle) glassBorderMidColor else null
    val keyTopHighlightColor: Int? get() = if (isGlassStyle) glassBorderTopColor else null
    val popupBgColor: Int get() = popupTopBgColor
    val popupBorderColor: Int get() = if (isGlassStyle) glassBorderMidColor else dividerColor

    companion object {
        private fun c(value: Long): Int = value.toInt()

        fun resolve(mode: ThemeMode, isSystemDark: Boolean): KeyboardTheme = when (mode) {
            ThemeMode.AUTO -> if (isSystemDark) iosDark() else iosLight()
            ThemeMode.IOS_LIGHT -> iosLight()
            ThemeMode.IOS_DARK -> iosDark()
            ThemeMode.LIQUID_GLASS -> if (isSystemDark) liquidGlassDark() else liquidGlassLight()
        }

        fun resolve(mode: String, isSystemDark: Boolean): KeyboardTheme {
            val selected = when (mode) {
                "ios_light" -> ThemeMode.IOS_LIGHT
                "ios_dark" -> ThemeMode.IOS_DARK
                "liquid_glass" -> ThemeMode.LIQUID_GLASS
                else -> ThemeMode.AUTO
            }
            return resolve(selected, isSystemDark)
        }

        val IOS_LIGHT: KeyboardTheme get() = iosLight()
        val IOS_DARK: KeyboardTheme get() = iosDark()
        val LIQUID_GLASS: KeyboardTheme get() = liquidGlassDark()

        fun iosLight(): KeyboardTheme = KeyboardTheme(
            mode = ThemeMode.IOS_LIGHT, isGlassStyle = false, isDark = false,
            bgColor = 0xFFD1D3D9.toInt(), panelSurfaceColor = 0xFFFFFFFF.toInt(), bgGradientEndColor = 0xFFD1D3D9.toInt(),
            keyNormalColor = 0xFFFFFFFF.toInt(), keyNormalBottomColor = 0xFFFFFFFF.toInt(),
            keySpecialColor = 0xFFAEB3BE.toInt(), keySpecialBottomColor = 0xFFAEB3BE.toInt(),
            keyPressedColor = 0xFFAEB3BE.toInt(), keyPressedBottomColor = 0xFFAEB3BE.toInt(),
            keySpecialPressedColor = 0xFFFFFFFF.toInt(), keyShadowColor = 0xFF898A8D.toInt(),
            glassBorderTopColor = 0, glassBorderMidColor = 0, glassBorderBottomColor = 0,
            glassInnerGlossColor = 0, topBarHairlineColor = 0,
            popupTopBgColor = 0xFFFFFFFF.toInt(), popupBottomBgColor = 0xFFFFFFFF.toInt(),
            shiftActiveBgColor = 0xFFFFFFFF.toInt(), shiftActiveBottomColor = 0xFFFFFFFF.toInt(),
            shiftActiveIconColor = 0xFF000000.toInt(),
            actionReturnBgColor = 0xFF007AFF.toInt(), actionReturnBottomColor = 0xFF007AFF.toInt(),
            actionReturnTextColor = 0xFFFFFFFF.toInt(), textColor = 0xFF000000.toInt(),
            hintTextColor = 0x993C3C43.toInt(), iconColor = 0xFF000000.toInt(),
            dividerColor = 0x338E8E93.toInt()
        )

        fun iosDark(): KeyboardTheme = KeyboardTheme(
            mode = ThemeMode.IOS_DARK, isGlassStyle = false, isDark = true,
            bgColor = 0xFF1B1B1B.toInt(), panelSurfaceColor = 0xFF2C2C2E.toInt(), bgGradientEndColor = 0xFF1B1B1B.toInt(),
            keyNormalColor = 0xFF3A3A3C.toInt(), keyNormalBottomColor = 0xFF3A3A3C.toInt(),
            keySpecialColor = 0xFF2C2C2E.toInt(), keySpecialBottomColor = 0xFF2C2C2E.toInt(),
            keyPressedColor = 0xFF636366.toInt(), keyPressedBottomColor = 0xFF636366.toInt(),
            keySpecialPressedColor = 0xFF48484A.toInt(), keyShadowColor = 0xFF0A0A0A.toInt(),
            glassBorderTopColor = 0, glassBorderMidColor = 0, glassBorderBottomColor = 0,
            glassInnerGlossColor = 0, topBarHairlineColor = 0,
            popupTopBgColor = 0xFF3A3A3C.toInt(), popupBottomBgColor = 0xFF3A3A3C.toInt(),
            shiftActiveBgColor = 0xFFFFFFFF.toInt(), shiftActiveBottomColor = 0xFFFFFFFF.toInt(),
            shiftActiveIconColor = 0xFF000000.toInt(),
            actionReturnBgColor = 0xFF0A84FF.toInt(), actionReturnBottomColor = 0xFF0A84FF.toInt(),
            actionReturnTextColor = 0xFFFFFFFF.toInt(), textColor = 0xFFFFFFFF.toInt(),
            hintTextColor = 0x99EBEBF5.toInt(), iconColor = 0xFFFFFFFF.toInt(),
            dividerColor = 0x338E8E93.toInt()
        )

        fun liquidGlassLight(): KeyboardTheme = KeyboardTheme(
            mode = ThemeMode.LIQUID_GLASS, isGlassStyle = true, isDark = false,
            bgColor = 0xFFDCE3EE.toInt(), panelSurfaceColor = 0xFFFFFFFF.toInt(), bgGradientEndColor = 0xFFCBD5E1.toInt(),
            keyNormalColor = 0xEBFFFFFF.toInt(), keyNormalBottomColor = 0x99FFFFFF.toInt(),
            keySpecialColor = 0x6694A3B8, keySpecialBottomColor = 0x4094A3B8,
            keyPressedColor = 0xFFFFFFFF.toInt(), keyPressedBottomColor = 0xD9E2E8F0.toInt(),
            keySpecialPressedColor = 0xB3FFFFFF.toInt(), keyShadowColor = 0x38334155,
            glassBorderTopColor = 0xFFFFFFFF.toInt(), glassBorderMidColor = 0x80FFFFFF.toInt(),
            glassBorderBottomColor = 0x2E64748B, glassInnerGlossColor = 0x55FFFFFF,
            topBarHairlineColor = 0x66FFFFFF, popupTopBgColor = 0xF7FFFFFF.toInt(),
            popupBottomBgColor = 0xEBE2E8F0.toInt(),
            shiftActiveBgColor = 0xFF007AFF.toInt(), shiftActiveBottomColor = 0xFF0062CC.toInt(),
            shiftActiveIconColor = 0xFFFFFFFF.toInt(),
            actionReturnBgColor = 0xF22E95FF.toInt(), actionReturnBottomColor = 0xE60066D6.toInt(),
            actionReturnTextColor = 0xFFFFFFFF.toInt(), textColor = 0xFF0F172A.toInt(),
            hintTextColor = 0x99334155.toInt(), iconColor = 0xFF0F172A.toInt(),
            dividerColor = 0x33475569
        )

        fun liquidGlassDark(): KeyboardTheme = KeyboardTheme(
            mode = ThemeMode.LIQUID_GLASS, isGlassStyle = true, isDark = true,
            bgColor = 0xFF141A26.toInt(), panelSurfaceColor = 0xFF1D2636.toInt(), bgGradientEndColor = 0xFF141A26.toInt(),
            keyNormalColor = 0x33FFFFFF, keyNormalBottomColor = 0x14FFFFFF,
            keySpecialColor = 0x24FFFFFF, keySpecialBottomColor = 0x0AFFFFFF,
            keyPressedColor = 0x66FFFFFF, keyPressedBottomColor = 0x33FFFFFF,
            keySpecialPressedColor = 0x45FFFFFF, keyShadowColor = 0x00000000,
            glassBorderTopColor = 0x99FFFFFF.toInt(), glassBorderMidColor = 0x55FFFFFF,
            glassBorderBottomColor = 0x4D000000, glassInnerGlossColor = 0x26FFFFFF,
            topBarHairlineColor = 0x26FFFFFF, popupTopBgColor = 0xF2252F42.toInt(),
            popupBottomBgColor = 0xEB161D2B.toInt(),
            shiftActiveBgColor = 0xF5FFFFFF.toInt(), shiftActiveBottomColor = 0xD9E2E8F0.toInt(),
            shiftActiveIconColor = 0xFF0F172A.toInt(),
            actionReturnBgColor = 0xE62E95FF.toInt(), actionReturnBottomColor = 0xCC0066D6.toInt(),
            actionReturnTextColor = 0xFFFFFFFF.toInt(), textColor = 0xFFFFFFFF.toInt(),
            hintTextColor = 0xB3EBEBF5.toInt(), iconColor = 0xFFFFFFFF.toInt(),
            dividerColor = 0x33FFFFFF
        )
    }
}
