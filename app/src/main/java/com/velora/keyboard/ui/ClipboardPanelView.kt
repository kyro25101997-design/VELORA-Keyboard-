package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme

class ClipboardPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onClipSelected: ((String) -> Unit)? = null
    var onClearAllClicked: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val listContainer: LinearLayout
    private val headerTitle: TextView
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (40f * density).toInt())
            setPadding((12f * density).toInt(), 0, (8f * density).toInt(), 0)
        }

        headerTitle = TextView(context).apply {
            text = "Clipboard History"
            textSize = 14f
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnClear = Button(context).apply {
            text = "Clear All"
            textSize = 12f
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onClearAllClicked?.invoke()
            }
        }

        val btnBack = Button(context).apply {
            text = "⌨️ Back"
            textSize = 12f
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }

        header.addView(headerTitle)
        header.addView(btnClear)
        header.addView(btnBack)

        val scrollView = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }

        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(
                (10f * density).toInt(), (4f * density).toInt(),
                (10f * density).toInt(), (8f * density).toInt()
            )
        }
        scrollView.addView(listContainer)

        addView(header)
        addView(scrollView)
    }

    fun setClips(items: List<String>) {
        listContainer.removeAllViews()
        if (items.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "Copy လုပ်ထားသော စာသားများ မရှိသေးပါ"
                textSize = 14f
                setTextColor(currentTheme.textColor)
                gravity = Gravity.CENTER
                setPadding(0, (48f * density).toInt(), 0, 0)
            }
            listContainer.addView(emptyTv)
            return
        }

        for (clip in items) {
            val cardBg = GradientDrawable().apply {
                setColor(currentTheme.keyNormalColor)
                cornerRadius = 8f * density
                if (currentTheme.isGlass) {
                    setStroke((1f * density).toInt(), currentTheme.keyBorderColor)
                }
            }

            val itemTv = TextView(context).apply {
                text = clip
                textSize = 14f
                setTextColor(currentTheme.textColor)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = cardBg
                setPadding(
                    (14f * density).toInt(), (10f * density).toInt(),
                    (14f * density).toInt(), (10f * density).toInt()
                )
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6f * density).toInt()
                }
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    onClipSelected?.invoke(clip)
                }
            }
            listContainer.addView(itemTv)
        }
    }

    fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        val bg = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#D1D3D9")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#1B1B1B")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#E61E293B")
        }
        setBackgroundColor(bg)
        headerTitle.setTextColor(theme.textColor)
    }
}
