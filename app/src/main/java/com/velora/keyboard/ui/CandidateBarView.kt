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
    var onToolbarAction: ((Int) -> Unit)? = null // -104=Clipboard, -102=Handwriting, -105=Voice, -100=Theme

    private val density = resources.displayMetrics.density
    private val toolbarRow: LinearLayout
    private val suggestionsRow: LinearLayout

    private val toolbarIcons = mutableListOf<Pair<Int, ImageView>>()
    private val slotViews = mutableListOf<TextView>()
    private val dividerViews = mutableListOf<View>()
    private val btnShowToolbar: ImageView

    private var isToolbarForced = false
    private var currentTheme = KeyboardTheme.IOS_LIGHT

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (42f * density).toInt())

        // ၁။ Toolbar Row (Vector Icon ၄ ခုကို တန်းစီထားသော ပုံစံ)
        toolbarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setPadding((8f * density).toInt(), 0, (8f * density).toInt(), 0)
        }

        val toolCodes = listOf(
            -104, // Clipboard
            -102, // Handwriting
            -105, // Voice Typing
            -100  // Theme Switcher
        )

        for (code in toolCodes) {
            val iconView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    onToolbarAction?.invoke(code)
                }
            }
            toolbarIcons.add(code to iconView)
            toolbarRow.addView(iconView)
        }

        // ၂။ Suggestions Row (ခန့်မှန်းချက် ၃ ခု + Toolbar ပြန်ဖွင့်ခလုတ်)
        suggestionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }

        btnShowToolbar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams((42f * density).toInt(), (32f * density).toInt()).apply {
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
            KeyboardTheme.IOS_DARK -> Color.parseColor("#384358")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#59FFFFFF")
        }

        btnShowToolbar.background = createKeycapDrawable(theme, 8f * density)
        btnShowToolbar.setImageDrawable(
            KeyIconRenderer.createIconDrawable(context, -107, theme.textColor, 18f)
        )

        for (tv in slotViews) {
            tv.setTextColor(theme.textColor)
        }
        for (div in dividerViews) {
            div.setBackgroundColor(dividerColor)
        }
        for ((code, imgView) in toolbarIcons) {
            imgView.background = createKeycapDrawable(theme, 8f * density)
            imgView.setImageDrawable(
                KeyIconRenderer.createIconDrawable(context, code, theme.textColor, 20f)
            )
        }
    }

    private fun createKeycapDrawable(theme: KeyboardTheme, radiusPx: Float): GradientDrawable {
        return if (theme.isGlass) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x4DFFFFFF, 0x1AFFFFFF)
            ).apply {
                cornerRadius = radiusPx
                setStroke((1f * density).toInt(), theme.keyBorderColor)
            }
        } else {
            GradientDrawable().apply {
                setColor(theme.keyNormalColor)
                cornerRadius = radiusPx
                if (theme.keyBorderColor != Color.TRANSPARENT) {
                    setStroke((1f * density).toInt(), theme.keyBorderColor)
                }
            }
        }
    }
}
