package com.velora.keyboard.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.PanelThemeHelper
import com.velora.keyboard.theme.ThemeablePanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class IosEmojiPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {

    var onEmojiSelected: ((String) -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private data class EmojiCategory(val id: String, val name: String, val icon: String, val emojis: List<String>)

    private val density = resources.displayMetrics.density
    private val recyclerView: RecyclerView
    private val categoryBar: LinearLayout
    private val categoryScroll: HorizontalScrollView
    private val bottomBar: LinearLayout
    private val btnKeyboard: TextView
    private val btnBackspace: ImageView
    private val emojiAdapter = EmojiAdapter()
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
    private val recentEmojis = mutableListOf<String>()
    private val categories = mutableListOf<EmojiCategory>()
    private val skinToneVariants = mutableMapOf<String, List<String>>()
    private var selectedCategoryId = "recent"
    private var panelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences = context.getSharedPreferences("velora_emoji_panel", Context.MODE_PRIVATE)

    private val glyphTypeface: Typeface? by lazy(LazyThreadSafetyMode.NONE) {
        try { Typeface.createFromAsset(context.assets, "fonts/AppleColorEmoji.ttf") }
        catch (_: Exception) { null }
    }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(240))
        loadRecentEmojis()

        recyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 8)
            setHasFixedSize(true)
            itemAnimator = null
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(6), dp(5), dp(6), dp(5))
            adapter = emojiAdapter
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        categoryBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            setPadding(dp(4), 0, dp(4), 0)
        }
        categoryScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(40))
            addView(categoryBar)
        }
        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(44))
            setPadding(dp(6), dp(3), dp(6), dp(4))
        }
        btnKeyboard = TextView(context).apply {
            text = "ABC"
            gravity = Gravity.CENTER
            textSize = 14f
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }
        btnBackspace = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Backspace"
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }
        bottomBar.addView(btnKeyboard)
        bottomBar.addView(btnBackspace)
        addView(recyclerView)
        addView(categoryScroll)
        addView(bottomBar)
        applyTheme(currentTheme)
        showSelectedCategory()
        loadEmojiDataset()
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private fun loadRecentEmojis() {
        val raw = preferences.getString("recent_emojis", null) ?: return
        try {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val emoji = array.optString(index)
                if (emoji.isNotEmpty() && emoji !in recentEmojis) recentEmojis.add(emoji)
            }
        } catch (_: Exception) { recentEmojis.clear() }
    }

    private fun persistRecentEmojis() {
        val array = JSONArray()
        recentEmojis.forEach(array::put)
        preferences.edit().putString("recent_emojis", array.toString()).apply()
    }

    private fun loadEmojiDataset() {
        panelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                try {
                    val raw = context.assets.open("emoji/all_emojis.json")
                        .bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val root = JSONObject(raw)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { glyphTypeface?.let { typeface = it } }
                    val loadedCategories = mutableListOf<EmojiCategory>()
                    val array = root.optJSONArray("categories") ?: JSONArray()
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val emojis = item.optJSONArray("emojis") ?: JSONArray()
                        val supported = ArrayList<String>(emojis.length())
                        for (j in 0 until emojis.length()) {
                            val emoji = emojis.optString(j)
                            if (emoji.isNotEmpty() && paint.hasGlyph(emoji)) supported.add(emoji)
                        }
                        loadedCategories.add(EmojiCategory(
                            item.optString("id"), item.optString("name"),
                            item.optString("icon"), supported
                        ))
                    }
                    val variants = mutableMapOf<String, List<String>>()
                    val variantObject = root.optJSONObject("skinToneVariants") ?: JSONObject()
                    val keys = variantObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val valuesJson = variantObject.optJSONArray(key) ?: continue
                        val values = ArrayList<String>(valuesJson.length())
                        for (j in 0 until valuesJson.length()) {
                            val value = valuesJson.optString(j)
                            if (value.isNotEmpty() && paint.hasGlyph(value)) values.add(value)
                        }
                        if (values.isNotEmpty()) variants[key] = values
                    }
                    Pair(loadedCategories, variants)
                } catch (_: Exception) {
                    Pair(emptyList<EmojiCategory>(), emptyMap<String, List<String>>())
                }
            }
            categories.clear()
            categories.addAll(parsed.first)
            skinToneVariants.clear()
            skinToneVariants.putAll(parsed.second)
            rebuildCategoryTabs()
            if (selectedCategoryId != "recent" && categories.none { it.id == selectedCategoryId }) {
                selectedCategoryId = "recent"
            }
            updateCategoryHighlights()
            showSelectedCategory()
        }
    }

    private fun rebuildCategoryTabs() {
        categoryBar.removeAllViews()
        addCategoryTab("recent", "🕒", "Recents")
        categories.forEach { addCategoryTab(it.id, it.icon, it.name) }
        updateCategoryHighlights()
    }

    private fun addCategoryTab(id: String, icon: String, description: String) {
        categoryBar.addView(TextView(context).apply {
            text = icon
            contentDescription = description
            gravity = Gravity.CENTER
            textSize = 21f
            layoutParams = LayoutParams(dp(42), LayoutParams.MATCH_PARENT)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                selectedCategoryId = id
                updateCategoryHighlights()
                showSelectedCategory()
            }
        })
    }

    private fun updateCategoryHighlights() {
        for (index in 0 until categoryBar.childCount) {
            val tab = categoryBar.getChildAt(index) as? TextView ?: continue
            val id = if (index == 0) "recent" else categories.getOrNull(index - 1)?.id
            val selected = id == selectedCategoryId
            tab.background = if (selected) roundedDrawable(currentTheme.keyNormalColor) else null
            tab.setTextColor(if (selected) currentTheme.actionReturnBgColor else currentTheme.textColor)
            tab.isSelected = selected
        }
    }

    private fun showSelectedCategory() {
        val items = if (selectedCategoryId == "recent") recentEmojis.toList()
        else categories.firstOrNull { it.id == selectedCategoryId }?.emojis.orEmpty()
        emojiAdapter.submitList(items)
    }

    private fun selectEmoji(emoji: String) {
        if (emoji.isEmpty()) return
        KeyFeedbackManager.performFeedback(this, 32)
        recentEmojis.remove(emoji)
        recentEmojis.add(0, emoji)
        while (recentEmojis.size > 40) recentEmojis.removeAt(recentEmojis.lastIndex)
        persistRecentEmojis()
        if (selectedCategoryId == "recent") showSelectedCategory()
        onEmojiSelected?.invoke(emoji)
    }

    private fun showSkinTonePicker(baseEmoji: String): Boolean {
        val variants = skinToneVariants[baseEmoji] ?: return false
        if (variants.isEmpty()) return false
        AlertDialog.Builder(context)
            .setTitle("Skin tone")
            .setItems(variants.toTypedArray()) { _, which -> variants.getOrNull(which)?.let(::selectEmoji) }
            .show()
        return true
    }

    fun refreshUiLanguage() { updateCategoryHighlights() }

    override fun onDetachedFromWindow() {
        panelScope.cancel()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!panelScope.coroutineContext[kotlinx.coroutines.Job]!!.isActive) {
            panelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            loadEmojiDataset()
        }
    }

    private fun roundedDrawable(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(7).toFloat()
        setColor(color)
    }

    private inner class EmojiAdapter : RecyclerView.Adapter<EmojiHolder>() {
        private var items: List<String> = emptyList()
        fun submitList(next: List<String>) { items = next; notifyDataSetChanged() }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EmojiHolder {
            val cell = TextView(context).apply {
                setTextSize(23f)
                glyphTypeface?.let { typeface = it }
                gravity = Gravity.CENTER
                layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, dp(42))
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
            view.setOnClickListener { selectEmoji((it as TextView).text?.toString().orEmpty()) }
            view.setOnLongClickListener {
                showSkinTonePicker((it as TextView).text?.toString().orEmpty())
            }
        }
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        recyclerView.setBackgroundColor(theme.bgColor)
        categoryScroll.setBackgroundColor(theme.panelSurfaceColor)
        categoryBar.setBackgroundColor(theme.panelSurfaceColor)
        bottomBar.setBackgroundColor(theme.panelSurfaceColor)
        btnKeyboard.background = PanelThemeHelper.createCardDrawable(theme, 5f * density, true, density)
        btnKeyboard.setTextColor(theme.iconColor)
        btnBackspace.background = PanelThemeHelper.createCardDrawable(theme, 5f * density, true, density)
        btnBackspace.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 24f))
        updateCategoryHighlights()
        invalidate()
    }
}
