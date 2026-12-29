package com.velora.keyboard.theme

import android.graphics.drawable.GradientDrawable
import android.view.View

interface ThemeablePanel {
    fun applyTheme(theme: KeyboardTheme)
}

object PanelThemeHelper {
    fun applyPanelBackground(view: View, theme: KeyboardTheme) {
        if (theme.bgColor != theme.bgGradientEndColor) {
            view.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(theme.bgColor, theme.bgGradientEndColor)
            )
        } else {
            view.setBackgroundColor(theme.bgColor)
        }
    }

    fun createCardDrawable(
        theme: KeyboardTheme,
        cornerRadiusPx: Float,
        isSpecial: Boolean = false,
        density: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusPx
        setColor(if (isSpecial) theme.keySpecialColor else theme.keyNormalColor)
        theme.keyBorderColor?.let { border ->
            setStroke((0.75f * density).toInt().coerceAtLeast(1), border)
        }
    }
}
