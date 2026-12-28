package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.velora.keyboard.theme.KeyboardTheme

class IosKeyboardView(context: Context) : LinearLayout(context) {
    var onText: ((String) -> Unit)? = null
    var onDelete: (() -> Unit)? = null
    var onEnter: (() -> Unit)? = null
    var onLanguage: (() -> Unit)? = null
    var theme: KeyboardTheme = KeyboardTheme.LIQUID_GLASS
        set(value) {
            field = value
            render()
        }

    private val keyRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("⇧", "z", "x", "c", "v", "b", "n", "m", "⌫"),
        listOf("?123", "🌐", "English", "space", ".", "↵")
    )

    init {
        orientation = VERTICAL
        setPadding(dp(5), dp(8), dp(5), dp(8))
        render()
    }

    private fun render() {
        removeAllViews()
        setBackgroundColor(theme.background)
        keyRows.forEachIndexed { rowIndex, labels ->
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(if (rowIndex == 3) 48 else 52)).apply {
                    bottomMargin = dp(6)
                }
            }
            labels.forEach { label ->
                val button = Button(context).apply {
                    text = label
                    isAllCaps = false
                    textSize = if (label == "space" || label == "English") 12f else 18f
                    typeface = Typeface.DEFAULT
                    setTextColor(theme.text)
                    setBackgroundColor(theme.key)
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, when (label) {
                        "space", "English" -> 3f
                        "?123", "🌐", "↵", "⌫", "⇧" -> 1.35f
                        else -> 1f
                    }).apply { setMargins(dp(2), 0, dp(2), 0) }
                    setOnClickListener { dispatch(label) }
                }
                row.addView(button)
            }
            addView(row)
        }
    }

    private fun dispatch(label: String) {
        when (label) {
            "⌫" -> onDelete?.invoke()
            "↵" -> onEnter?.invoke()
            "🌐", "English" -> onLanguage?.invoke()
            "space" -> onText?.invoke(" ")
            "⇧", "?123" -> Unit
            else -> onText?.invoke(label)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
