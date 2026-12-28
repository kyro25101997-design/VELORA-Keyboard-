package com.velora.keyboard.theme

import android.graphics.Color

enum class KeyboardTheme(val background: Int, val key: Int, val text: Int, val accent: Int) {
    LIGHT(Color.rgb(238, 240, 244), Color.WHITE, Color.rgb(25, 29, 35), Color.rgb(0, 122, 255)),
    DARK(Color.rgb(25, 29, 35), Color.rgb(54, 60, 69), Color.WHITE, Color.rgb(10, 132, 255)),
    LIQUID_GLASS(Color.rgb(24, 31, 42), Color.argb(220, 67, 79, 96), Color.WHITE, Color.rgb(10, 132, 255))
}
