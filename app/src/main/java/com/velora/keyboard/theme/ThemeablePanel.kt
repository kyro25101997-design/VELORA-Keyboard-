package com.velora.keyboard.theme

import android.graphics.drawable.GradientDrawable
import android.view.View

interface ThemeablePanel {
    fun applyTheme(theme: KeyboardTheme)
}

object PanelThemeHelper {
    fun applyPanelBackground(view: View, theme: KeyboardTheme) {
        if (theme.isGlassStyle) {
            view.setBackgroundColor(theme.bgColor)
        } else if (theme.bgColor != theme.bgGradientEndColor) {
            view.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(theme.bgColor, theme.bgGradientEndColor)
            )
        } else {
            view.setBackgroundColor(theme.bgColor)
        }
    }

    fun createPanelSurfaceDrawable(
        theme: KeyboardTheme,
        cornerRadiusPx: Float,
        density: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = cornerRadiusPx
        setColor(theme.panelSurfaceColor)
        if (theme.isGlassStyle) setStroke((1f * density).toInt().coerceAtLeast(1), theme.glassBorderMidColor)
    }

    fun createCardDrawable(
        theme: KeyboardTheme,
        cornerRadiusPx: Float,
        isSpecial: Boolean = false,
        density: Float = 1f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            if (theme.isGlassStyle) {
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = if (isSpecial) {
                    intArrayOf(theme.keySpecialColor, theme.keySpecialBottomColor)
                } else {
                    intArrayOf(theme.keyNormalColor, theme.keyNormalBottomColor)
                }
                setStroke(1, theme.glassBorderMidColor)
            } else {
                setColor(if (isSpecial) theme.keySpecialColor else theme.keyNormalColor)
            }
        }
    }
}
