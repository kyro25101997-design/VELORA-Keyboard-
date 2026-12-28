package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme

class CandidateBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onCandidateSelected: ((String) -> Unit)? = null
    var onToolbarAction: ((Int) -> Unit)? = null // -102=Handwriting, -104=Clipboard, -105=Voice, -100=Theme

    private val density = resources.displayMetrics.density
    private val toolbarRow: LinearLayout
    private val suggestionsRow: LinearLayout

    private val pillButtons = mutableListOf<TextView>()
    private val iconButtons = mutableListOf<Pair<Int, ImageView>>()
    private val slotViews = mutableListOf<TextView>()
    private val dividerViews = mutableListOf<View>()
    private val btnShowToolbar: ImageView

    private var isToolbarForced = false
    private var currentTheme = KeyboardTheme.IOS_LIGHT

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (46f * density).toInt())

        // ၁။ Toolbar Row (Handwriting Pill + Clipboard, Voice, Theme Icons)
        toolbarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setPadding((6f * density).toInt(), (5f * density).toInt(), (6f * density).toInt(), (5f * density).toInt())
        }

        // Pill: Handwriting တစ်ခုတည်းသာ ထားရှိခြင်း
        val btnHandwriting = createToolbarPill("✎  Handwriting", -102, 1.8f)
        toolbarRow.addView(btnHandwriting)

        // Right Icons: Clipboard (-104), Voice (-105), Theme (-100)
        val rightCodes = listOf(-104, -105, -100)
        for (code in rightCodes) {
            val iconBtn = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.0f).apply {
                    marginStart = (5f * density).toInt()
                }
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    onToolbarAction?.invoke(code)
                }
            }
            iconButtons.add(code to iconBtn)
            toolbarRow.addView(iconBtn)
        }

        // ၂။ Suggestions Row (စာရိုက်နေချိန်တွင် ပြသမည့် စကားလုံးခန့်မှန်းချက် ၃ ခု)
        suggestionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }

        btnShowToolbar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams((42f * density).toInt(), (34f * density).toInt()).apply {
                marginStart = (6f * density).toInt()
                marginEnd = (4f * density).toInt()
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                showToolbar()
            }
        }
        suggestionsRow.addView(btnShowToolbar)

        for (i in 0 until 3) {
            val tv = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                gravity = Gravity.CENTER
                textSize = 15f
                maxLines = 1
                setPadding((6f * density).toInt(), 0, (6f * density).toInt(), 0)
                setOnClickListener {
                    val word = text?.toString().orEmpty()
                    if (word.isNotEmpty()) {
                        KeyFeedbackManager.performFeedback(this, 32)
                        onCandidateSelected?.invoke(word)
                    }
                }
            }
            slotViews.add(tv)
            suggestionsRow.addView(tv)

            if (i < 2) {
                val divider = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams((1f * density).toInt(), (20f * density).toInt())
                }
                dividerViews.add(divider)
                suggestionsRow.addView(divider)
            }
        }

        addView(toolbarRow)
        addView(suggestionsRow)
        applyTheme(KeyboardTheme.IOS_LIGHT)
    }

    private fun createToolbarPill(label: String, actionCode: Int, weight: Float): TextView {
        val tv = TextView(context).apply {
            text = label
            textSize = 13.5f
            gravity = Gravity.CENTER
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight).apply {
                marginEnd = (2f * density).toInt()
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onToolbarAction?.invoke(actionCode)
            }
        }
        pillButtons.add(tv)
        return tv
    }

    fun showToolbar() {
        isToolbarForced = true
        toolbarRow.visibility = View.VISIBLE
        suggestionsRow.visibility = View.GONE
    }

    fun showSuggestions(words: List<String>, hasActiveTypingOrOtp: Boolean) {
        for (i in slotViews.indices) {
            slotViews[i].text = words.getOrNull(i).orEmpty()
        }
        if (hasActiveTypingOrOtp) {
            isToolbarForced = false
            toolbarRow.visibility = View.GONE
            suggestionsRow.visibility = View.VISIBLE
        } else if (!isToolbarForced) {
            toolbarRow.visibility = View.VISIBLE
            suggestionsRow.visibility = View.GONE
        }
    }

    fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        setBackgroundColor(theme.bgColor)

        val dividerColor = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#C5CBD6")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#3A3A3C")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#40FFFFFF")
        }

        for (pill in pillButtons) {
            pill.setTextColor(theme.textColor)
            pill.background = createKeycapDrawable(theme, 18f * density)
        }

        for ((code, imgView) in iconButtons) {
            imgView.background = createKeycapDrawable(theme, 8f * density)
            imgView.setImageDrawable(KeyIconRenderer.createIconDrawable(context, code, theme.textColor, 18f))
        }

        btnShowToolbar.background = createKeycapDrawable(theme, 8f * density)
        btnShowToolbar.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -107, theme.textColor, 18f))

        for (tv in slotViews) {
            tv.setTextColor(theme.textColor)
        }
        for (div in dividerViews) {
            div.setBackgroundColor(dividerColor)
        }
    }

    private fun createKeycapDrawable(theme: KeyboardTheme, radiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(theme.keyNormalColor)
            cornerRadius = radiusPx
            if (theme.keyBorderColor != Color.TRANSPARENT) {
                setStroke((1f * density).toInt(), theme.keyBorderColor)
            }
        }
    }
}
