package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme

class CandidateBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onCandidateSelected: ((String) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val slotViews = mutableListOf<TextView>()
    private val dividerViews = mutableListOf<View>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (40f * density).toInt())

        for (i in 0 until 3) {
            val tv = TextView(context).apply {
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                gravity = Gravity.CENTER
                textSize = 15f
                maxLines = 1
                setPadding((8f * density).toInt(), 0, (8f * density).toInt(), 0)
                setOnClickListener {
                    val word = text?.toString().orEmpty()
                    if (word.isNotEmpty()) {
                        KeyFeedbackManager.performFeedback(this, 32)
                        onCandidateSelected?.invoke(word)
                    }
                }
            }
            slotViews.add(tv)
            addView(tv)

            if (i < 2) {
                val divider = View(context).apply {
                    layoutParams = LayoutParams((1f * density).toInt(), (20f * density).toInt())
                }
                dividerViews.add(divider)
                addView(divider)
            }
        }
        applyTheme(KeyboardTheme.IOS_LIGHT)
    }

    fun setSuggestions(words: List<String>) {
        for (i in slotViews.indices) {
            slotViews[i].text = words.getOrNull(i).orEmpty()
        }
    }

    fun applyTheme(theme: KeyboardTheme) {
        val barBg = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#D1D3D9")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#1B1B1B")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#E61E293B")
        }
        val dividerColor = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#B5BAC4")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#3A3A3C")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#40FFFFFF")
        }
        setBackgroundColor(barBg)
        for (tv in slotViews) {
            tv.setTextColor(theme.textColor)
        }
        for (div in dividerViews) {
            div.setBackgroundColor(dividerColor)
        }
    }
}
