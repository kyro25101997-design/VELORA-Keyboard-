package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.widget.Button
import android.widget.GridLayout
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
    private val bottomBar: LinearLayout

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
            setPadding(
                (6f * density).toInt(), (6f * density).toInt(),
                (6f * density).toInt(), (6f * density).toInt()
            )
        }
        scrollView.addView(gridLayout)

        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (42f * density).toInt())
            setPadding((4f * density).toInt(), 0, (4f * density).toInt(), 0)
        }

        val btnAbc = Button(context).apply {
            text = "ABC"
            textSize = 13f
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.3f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }
        bottomBar.addView(btnAbc)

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

        val btnDel = Button(context).apply {
            text = "⌫"
            textSize = 15f
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.2f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }
        bottomBar.addView(btnDel)

        addView(scrollView)
        addView(bottomBar)
        loadEmojis(categories.values.first())
    }

    private fun loadEmojis(emojis: List<String>) {
        gridLayout.removeAllViews()
        val cellWidth = ((resources.displayMetrics.widthPixels - (12f * density).toInt()) / 8)
            .coerceAtLeast((32f * density).toInt())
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
    }
}
