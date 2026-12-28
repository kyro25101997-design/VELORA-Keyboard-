package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme

class IosEmojiPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onEmojiSelected: ((String) -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val gridLayout: GridLayout
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView

    private val categories = linkedMapOf(
        "😀" to listOf(
            "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣",
            "😊", "😇", "🙂", "🙃", "😉", "😌", "😍", "🥰",
            "😘", "😗", "😙", "😚", "😋", "😛", "😝", "😜",
            "🤪", "🤨", "🧐", "🤓", "😎", "🥳", "😏", "😒",
            "😞", "😔", "😟", "😕", "🙁", "☹️", "😣", "😖",
            "😫", "😩", "🥺", "😢", "😭", "😤", "😠", "😡"
        ),
        "❤️" to listOf(
            "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
            "🤎", "💔", "❣️", "💕", "💞", "💓", "💗", "💖",
            "💘", "💝", "✨", "⭐", "🌟", "💫", "🔥", "🎉"
        ),
        "🙏" to listOf(
            "👍", "👎", "👏", "🙌", "👐", "🤲", "🤝", "🙏",
            "✌️", "🤞", "🤟", "🤘", "👌", "🤌", "🤏", "👈",
            "👉", "👆", "👇", "☝️", "✋", "🤚", "🖐️", "🖖"
        ),
        "🌸" to listOf(
            "🌸", "🌹", "🌺", "🌻", "🌼", "🌷", "🌱", "🌲",
            "🌳", "🌴", "🌵", "🍀", "🍁", "🍂", "🍃", "☀️",
            "🌙", "⭐", "🌈", "☔", "❄️", "💧", "🌊", "🔥"
        ),
        "🍜" to listOf(
            "🍚", "🍜", "🍲", "🍛", "🍣", "🍤", "🥟", "🍗",
            "🍖", "🍔", "🍟", "🍕", "🌭", "🥪", "🌮", "🌯",
            "☕", "🍵", "🧋", "🥤", "🧃", "🍺", "🍰", "🍩"
        )
    )

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())

        val scrollView = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }

        gridLayout = GridLayout(context).apply {
            columnCount = 8
            setPadding((6f * density).toInt(), (6f * density).toInt(), (6f * density).toInt(), (6f * density).toInt())
        }
        scrollView.addView(gridLayout)

        val bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).toInt())
            setPadding((5f * density).toInt(), (3f * density).toInt(), (5f * density).toInt(), (4f * density).toInt())
        }

        btnKeyboardIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.2f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }
        bottomBar.addView(btnKeyboardIcon)

        for ((icon, list) in categories) {
            val catBtn = TextView(context).apply {
                text = icon
                textSize = 18f
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    loadEmojis(list)
                }
            }
            bottomBar.addView(catBtn)
        }

        btnBackspaceIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.2f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }
        bottomBar.addView(btnBackspaceIcon)

        addView(scrollView)
        addView(bottomBar)
        loadEmojis(categories.values.first())
    }

    private fun loadEmojis(emojis: List<String>) {
        gridLayout.removeAllViews()
        val cellWidth = (resources.displayMetrics.widthPixels - (12f * density).toInt()) / 8
        val cellHeight = (42f * density).toInt()

        for (emoji in emojis) {
            val tv = TextView(context).apply {
                text = emoji
                textSize = 23f
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cellWidth
                    height = cellHeight
                }
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    onEmojiSelected?.invoke(emoji)
                }
            }
            gridLayout.addView(tv)
        }
    }

    fun applyTheme(theme: KeyboardTheme) {
        val bg = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#D1D3D9")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#1B1B1B")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#E61E293B")
        }
        setBackgroundColor(bg)

        val keyBg = GradientDrawable().apply {
            setColor(theme.keySpecialColor)
            cornerRadius = 5f * density
        }
        btnKeyboardIcon.background = keyBg
        btnBackspaceIcon.background = keyBg.constantState?.newDrawable()?.mutate()

        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.textColor))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.textColor))
    }
}
