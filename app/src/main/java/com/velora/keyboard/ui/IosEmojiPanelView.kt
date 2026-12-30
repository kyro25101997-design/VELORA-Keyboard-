package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.util.TypedValue
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class IosEmojiPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {

    var onEmojiSelected: ((String) -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val recyclerView: RecyclerView
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView
    private lateinit var bottomBar: LinearLayout
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT

    private val recentEmojis = mutableListOf<String>()

    private val ios26NewEmojis = listOf(
        "\uD83E\uDEE9", "\uD83E\uDEAA", "\uD83E\uDEAF", "\uD83E\uDE88",
        "\uD83E\uDE8D", "\uD83E\uDE8A", "\uD83E\uDE8E", "\uD83E\uDE9F",
        "\uD83E\uDEC6", "\uD83E\uDEBE", "\uD83E\uDEDF", "\uD83E\uDE89",
        "\uD83E\uDE8F", "🩰", "🤼", "👯", "🫠", "🫡", "🫢", "🫣", "🫤",
        "🫥", "🫦", "🫧", "🫶"
    )

    private val customEmojiTypeface: Typeface? by lazy {
        try {
            Typeface.createFromAsset(context.assets, "fonts/AppleColorEmoji.ttf")
        } catch (_: Exception) {
            null
        }
    }
    private val glyphCheckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        customEmojiTypeface?.let { typeface = it }
    }

    private fun filterSupportedEmojis(rawList: List<String>): List<String> =
        rawList.filter { emoji ->
            try { glyphCheckPaint.hasGlyph(emoji) } catch (_: Exception) { true }
        }

    private val categories = linkedMapOf(
        "🕒" to recentEmojis,
        "✨" to ios26NewEmojis,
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
        ),
        "🐾" to listOf(
            "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
            "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔",
            "🐧", "🐦", "🦆", "🦉", "🦋", "🐢", "🐍", "🐬"
        )
    )
    private var selectedCategoryIndex = 1

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())

        recyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 8)
            setHasFixedSize(true)
            itemAnimator = null
            isVerticalScrollBarEnabled = false
            setPadding((6f * density).toInt(), (6f * density).toInt(), (6f * density).toInt(), (6f * density).toInt())
        }
        recyclerView.adapter = EmojiAdapter()

        bottomBar = LinearLayout(context).apply {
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    KeyFeedbackManager.performFeedback(this, 32)
                    selectedCategoryIndex = categories.keys.indexOf(icon)
                    updateCategoryHighlights()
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

        addView(recyclerView)
        addView(bottomBar)
        loadEmojis(categories.values.elementAt(selectedCategoryIndex))
    }

    fun refreshUiLanguage() {
        updateCategoryHighlights()
        invalidate()
    }

    private fun updateCategoryHighlights() {
        categories.keys.forEachIndexed { index, _ ->
            val categoryButton = bottomBar.getChildAt(index + 1) as? TextView ?: return@forEachIndexed
            val isSelected = index == selectedCategoryIndex
            categoryButton.background = if (isSelected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 6f * density
                    setColor(currentTheme.keyNormalColor)
                }
            } else {
                null
            }
            categoryButton.setTextColor(
                if (isSelected) currentTheme.actionReturnBgColor else currentTheme.textColor
            )
            categoryButton.isSelected = isSelected
        }
    }

    private fun loadEmojis(emojis: List<String>) {
        val supported = filterSupportedEmojis(emojis)
        (recyclerView.adapter as? EmojiAdapter)?.submitList(supported)
    }

    private inner class EmojiAdapter : RecyclerView.Adapter<EmojiHolder>() {
        private var items: List<String> = emptyList()

        fun submitList(next: List<String>) {
            items = next
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): EmojiHolder {
            val cell = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                customEmojiTypeface?.let { typeface = it }
                gravity = Gravity.CENTER
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    (42f * density).toInt()
                )
                isClickable = true
                isFocusable = true
            }
            return EmojiHolder(cell)
        }

        override fun onBindViewHolder(holder: EmojiHolder, position: Int) {
            (holder.itemView as TextView).text = items[position]
        }

        override fun getItemCount(): Int = items.size
    }

    private inner class EmojiHolder(view: TextView) : RecyclerView.ViewHolder(view) {
        init {
            view.setOnClickListener {
                val emoji = (it as TextView).text?.toString().orEmpty()
                if (emoji.isNotEmpty()) {
                    KeyFeedbackManager.performFeedback(it, 32)
                    if (emoji !in recentEmojis) recentEmojis.add(0, emoji)
                    while (recentEmojis.size > 40) recentEmojis.removeAt(recentEmojis.lastIndex)
                    onEmojiSelected?.invoke(emoji)
                }
            }
        }
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        bottomBar.setBackgroundColor(theme.panelSurfaceColor)
        recyclerView.setBackgroundColor(theme.bgColor)
        for (index in 0 until bottomBar.childCount) {
            (bottomBar.getChildAt(index) as? TextView)?.setTextColor(theme.textColor)
        }
        btnKeyboardIcon.background = PanelThemeHelper.createCardDrawable(theme, 5f * density, true, density)
        btnBackspaceIcon.background = PanelThemeHelper.createCardDrawable(theme, 5f * density, true, density)
        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 24f))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 24f))
        invalidate()
    }
}
