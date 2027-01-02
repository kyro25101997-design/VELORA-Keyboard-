package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.PanelThemeHelper
import com.velora.keyboard.theme.ThemeablePanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    var onSearchModeChanged: ((Boolean) -> Unit)? = null

    private data class EmojiCategory(val id: String, val name: String, val emojis: List<String>)
    private data class EmojiSearchEntry(val emoji: String, val searchable: String)
    private data class EmojiDataset(
        val categories: List<EmojiCategory>,
        val skinToneVariants: Map<String, List<String>>,
        val searchEntries: List<EmojiSearchEntry>
    )

    private val density = resources.displayMetrics.density
    private val recyclerView: RecyclerView
    private val categoryBar: LinearLayout
    private val categoryScroll: HorizontalScrollView
    private val bottomBar: LinearLayout
    private val btnKeyboard: TextView
    private val btnBackspace: ImageView
    private val topHairline: View
    private val categoryHeader: TextView
    private val searchBar: LinearLayout
    private val searchGlyph: TextView
    private val searchText: TextView
    private val searchClear: TextView
    private val emojiAdapter = EmojiAdapter()
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
    private val recentEmojis = mutableListOf<String>()
    private val categories = mutableListOf<EmojiCategory>()
    private val skinToneVariants = mutableMapOf<String, List<String>>()
    private val searchEntries = mutableListOf<EmojiSearchEntry>()
    private var selectedCategoryId = "recent"
    private var searchQuery = ""
    private var searchJob: Job? = null
    var isSearchMode: Boolean = false
        private set
    private var panelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences = context.getSharedPreferences("velora_emoji_panel", Context.MODE_PRIVATE)

    private val glyphTypeface: Typeface
        get() = bundledEmojiTypeface(context)

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(240))
        loadRecentEmojis()

        topHairline = HairlineView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(1))
        }
        searchBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(38)).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
                topMargin = dp(3)
                bottomMargin = dp(1)
            }
            setPadding(dp(11), 0, dp(8), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { if (!isSearchMode) enterSearchMode() }
        }
        searchGlyph = TextView(context).apply {
            text = "⌕"
            textSize = 22f
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(dp(26), LayoutParams.MATCH_PARENT)
            isClickable = false
        }
        searchText = TextView(context).apply {
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            isClickable = false
        }
        searchClear = TextView(context).apply {
            text = "×"
            textSize = 20f
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(dp(30), LayoutParams.MATCH_PARENT)
            visibility = View.GONE
            setOnClickListener { exitSearchMode() }
        }
        searchBar.addView(searchGlyph)
        searchBar.addView(searchText)
        searchBar.addView(searchClear)

        categoryHeader = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(20))
        }

        recyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 8)
            setHasFixedSize(true)
            setItemViewCacheSize(16)
            setRecycledViewPool(sharedEmojiViewPool)
            itemAnimator = null
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(6), dp(3), dp(6), dp(3))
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
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(39))
            addView(categoryBar)
        }
        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(45))
            setPadding(dp(7), dp(3), dp(7), dp(4))
        }
        btnKeyboard = TextView(context).apply {
            text = "ABC"
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                rightMargin = dp(4)
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }
        btnBackspace = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Backspace"
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                leftMargin = dp(4)
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }

        addView(topHairline)
        addView(searchBar)
        addView(categoryHeader)
        addView(recyclerView)
        addView(categoryScroll)
        bottomBar.addView(btnKeyboard)
        bottomBar.addView(btnBackspace)
        addView(bottomBar)

        applyTheme(currentTheme)
        updateSearchBarText()
        updateCategoryHeader()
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
        } catch (_: Exception) {
            recentEmojis.clear()
        }
    }

    private fun persistRecentEmojis() {
        val array = JSONArray()
        recentEmojis.forEach(array::put)
        preferences.edit().putString("recent_emojis", array.toString()).apply()
    }

    private fun loadEmojiDataset() {
        panelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                cachedEmojiDataset?.let { return@withContext it }
                synchronized(datasetLock) {
                    cachedEmojiDataset?.let { return@synchronized it }
                    val dataset = try {
                        val raw = context.assets.open("emoji/all_emojis.json")
                            .bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val root = JSONObject(raw)
                        val loadedCategories = mutableListOf<EmojiCategory>()
                        val loadedSearchEntries = mutableListOf<EmojiSearchEntry>()
                        val keywordMap = root.optJSONObject("emojiKeywords") ?: JSONObject()
                        val array = root.optJSONArray("categories") ?: JSONArray()
                        for (i in 0 until array.length()) {
                            val item = array.optJSONObject(i) ?: continue
                            val id = item.optString("id")
                            val name = item.optString("name")
                            val emojis = item.optJSONArray("emojis") ?: JSONArray()
                            val allEmojis = ArrayList<String>(emojis.length())
                            for (j in 0 until emojis.length()) {
                                val emoji = emojis.optString(j)
                                if (emoji.isEmpty()) continue
                                val notoPaint = bundledNotoPaint(context)
                                if (!notoPaint.hasGlyph(emoji.replace("\uFE0F", ""))) continue
                                allEmojis.add(emoji)
                                val meta = keywordMap.optJSONObject(emoji)
                                val officialName = meta?.optString("name").orEmpty()
                                val keywords = meta?.optJSONArray("keywords") ?: JSONArray()
                                val searchable = buildString {
                                    append(emoji).append(' ')
                                    append(officialName.lowercase()).append(' ')
                                    append(id.replace('-', ' ')).append(' ')
                                    append(name.lowercase()).append(' ')
                                    for (k in 0 until keywords.length()) append(keywords.optString(k).lowercase()).append(' ')
                                }
                                loadedSearchEntries.add(EmojiSearchEntry(emoji, searchable))
                            }
                            loadedCategories.add(EmojiCategory(id, name, allEmojis))
                        }
                        val variants = mutableMapOf<String, List<String>>()
                        val variantObject = root.optJSONObject("skinToneVariants") ?: JSONObject()
                        val keys = variantObject.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val valuesJson = variantObject.optJSONArray(key) ?: continue
                            val values = ArrayList<String>(valuesJson.length())
                            val notoPaint = bundledNotoPaint(context)
                            for (j in 0 until valuesJson.length()) {
                                val value = valuesJson.optString(j)
                                if (value.isNotEmpty() && notoPaint.hasGlyph(value.replace("\uFE0F", ""))) {
                                    values.add(value)
                                }
                            }
                            if (values.isNotEmpty()) variants[key] = values
                        }
                        EmojiDataset(loadedCategories, variants, loadedSearchEntries)
                    } catch (error: Exception) {
                        ErrorDiagnosticLogger.logUi("Emoji dataset JSON parsing failed", error)
                        EmojiDataset(emptyList(), emptyMap(), emptyList())
                    }
                    cachedEmojiDataset = dataset
                    dataset
                }
            }
            categories.clear()
            categories.addAll(parsed.categories)
            skinToneVariants.clear()
            skinToneVariants.putAll(parsed.skinToneVariants)
            searchEntries.clear()
            searchEntries.addAll(parsed.searchEntries)
            rebuildCategoryTabs()
            if (selectedCategoryId != "recent" && categories.none { it.id == selectedCategoryId }) {
                selectedCategoryId = "recent"
            }
            updateCategoryHighlights()
            updateCategoryHeader()
            showSelectedCategory()
        }
    }

    private fun rebuildCategoryTabs() {
        categoryBar.removeAllViews()
        addCategoryTab("recent", "Recents")
        categories.forEach { addCategoryTab(it.id, it.name) }
        updateCategoryHighlights()
    }

    private fun addCategoryTab(id: String, description: String) {
        val icon = CategoryIconView(context, id).apply {
            layoutParams = LayoutParams(dp(22), dp(22))
        }
        val tab = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(dp(42), LayoutParams.MATCH_PARENT).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            }
            addView(icon)
            contentDescription = description
            isClickable = true
            isFocusable = true
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                selectedCategoryId = id
                updateCategoryHighlights()
                updateCategoryHeader()
                showSelectedCategory()
            }
        }
        categoryBar.addView(tab)
    }

    private fun updateCategoryHighlights() {
        for (index in 0 until categoryBar.childCount) {
            val tab = categoryBar.getChildAt(index) as? LinearLayout ?: continue
            val id = if (index == 0) "recent" else categories.getOrNull(index - 1)?.id
            val selected = id == selectedCategoryId
            tab.background = if (selected) roundedDrawable(currentTheme.keyNormalColor, 12) else null
            tab.isSelected = selected
            (tab.getChildAt(0) as? CategoryIconView)?.iconColor =
                if (selected) currentTheme.actionReturnBgColor else currentTheme.iconColor
        }
    }

    private fun updateCategoryHeader() {
        val key = when (selectedCategoryId) {
            "recent" -> "emoji_category_recent"
            else -> "emoji_category_${selectedCategoryId.replace('-', '_')}"
        }
        categoryHeader.text = AppStrings.text(context, key)
    }

    private fun showSelectedCategory() {
        if (isSearchMode) {
            updateSearchResults(searchQuery)
            return
        }
        val items = if (selectedCategoryId == "recent") recentEmojis.toList()
        else categories.firstOrNull { it.id == selectedCategoryId }?.emojis.orEmpty()
        emojiAdapter.submitList(items)
    }

    private fun selectEmoji(emoji: String, sourceView: View? = null) {
        if (emoji.isEmpty()) return
        sourceView?.let { animateEmojiTap(it) }
        KeyFeedbackManager.performFeedback(sourceView ?: this, 0)
        recentEmojis.remove(emoji)
        recentEmojis.add(0, emoji)
        while (recentEmojis.size > 40) recentEmojis.removeAt(recentEmojis.lastIndex)
        persistRecentEmojis()
        if (selectedCategoryId == "recent" && !isSearchMode) showSelectedCategory()
        onEmojiSelected?.invoke(emoji)
    }

    private fun animateEmojiTap(view: View) {
        view.animate().cancel()
        view.scaleX = 0.92f
        view.scaleY = 0.92f
        view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(40L).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(40L).start()
        }.start()
    }

    private fun showSkinTonePicker(baseEmoji: String, anchor: View): Boolean {
        val notoPaint = bundledNotoPaint(context)
        val variants = skinToneVariants[baseEmoji]
            ?.filter { notoPaint.hasGlyph(it.replace("\uFE0F", "")) }
            .orEmpty()
        if (variants.isEmpty()) return false
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = roundedDrawable(currentTheme.popupTopBgColor, 16, currentTheme.dividerColor)
        }
        var tonePopup: PopupWindow? = null
        variants.forEach { variant ->
            row.addView(TextView(context).apply {
                text = variant
                textSize = 25f
                gravity = Gravity.CENTER
                typeface = glyphTypeface
                layoutParams = LayoutParams(dp(43), dp(44))
                setOnClickListener {
                    tonePopup?.dismiss()
                    selectEmoji(variant, this)
                }
            })
        }
        tonePopup = PopupWindow(row, ViewGroup.LayoutParams.WRAP_CONTENT, dp(52), true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(roundedDrawable(currentTheme.popupTopBgColor, 16, currentTheme.dividerColor))
            elevation = dp(12).toFloat()
        }
        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        row.measure(
            View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.widthPixels, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dp(60), View.MeasureSpec.AT_MOST)
        )
        val popupWidth = row.measuredWidth
        val x = (location[0] + anchor.width / 2 - popupWidth / 2)
            .coerceIn(dp(4), resources.displayMetrics.widthPixels - popupWidth - dp(4))
        val y = (location[1] - dp(58)).coerceAtLeast(dp(4))
        tonePopup?.showAtLocation(this, Gravity.TOP or Gravity.START, x, y)
        return true
    }

    fun enterSearchMode() {
        if (isSearchMode) return
        isSearchMode = true
        searchQuery = ""
        categoryHeader.visibility = View.GONE
        categoryScroll.visibility = View.GONE
        bottomBar.visibility = View.GONE
        recyclerView.layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
        recyclerView.setPadding(dp(5), 0, dp(5), 0)
        recyclerView.layoutParams = (recyclerView.layoutParams as LayoutParams).apply {
            height = dp(43)
            weight = 0f
        }
        layoutParams = (layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, dp(88))).apply {
            height = dp(88)
        }
        updateSearchBarText()
        updateSearchResults("")
        onSearchModeChanged?.invoke(true)
        requestLayout()
    }

    fun appendSearchText(text: String) {
        if (!isSearchMode || text.isEmpty()) return
        searchQuery += text
        updateSearchBarText()
        updateSearchResults(searchQuery)
    }

    fun deleteSearchCharacter() {
        if (!isSearchMode || searchQuery.isEmpty()) return
        val end = searchQuery.offsetByCodePoints(searchQuery.length, -1)
        searchQuery = searchQuery.substring(0, end)
        updateSearchBarText()
        updateSearchResults(searchQuery)
    }

    fun exitSearchMode(notify: Boolean = true) {
        if (!isSearchMode) return
        isSearchMode = false
        searchJob?.cancel()
        searchQuery = ""
        categoryHeader.visibility = View.VISIBLE
        categoryScroll.visibility = View.VISIBLE
        bottomBar.visibility = View.VISIBLE
        recyclerView.layoutManager = GridLayoutManager(context, 8)
        recyclerView.setPadding(dp(6), dp(3), dp(6), dp(3))
        recyclerView.layoutParams = (recyclerView.layoutParams as LayoutParams).apply {
            height = 0
            weight = 1f
        }
        layoutParams = (layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, dp(240))).apply {
            height = dp(240)
        }
        updateSearchBarText()
        showSelectedCategory()
        requestLayout()
        if (notify) onSearchModeChanged?.invoke(false)
    }

    private fun updateSearchBarText() {
        if (searchQuery.isEmpty()) {
            searchText.text = AppStrings.text(context, "emoji_search_hint")
            searchText.setTextColor(currentTheme.hintTextColor)
        } else {
            searchText.text = searchQuery
            searchText.setTextColor(currentTheme.textColor)
        }
        searchGlyph.setTextColor(currentTheme.iconColor)
        searchClear.setTextColor(currentTheme.iconColor)
        searchClear.visibility = if (isSearchMode) View.VISIBLE else View.GONE
    }

    private fun updateSearchResults(query: String) {
        searchJob?.cancel()
        val normalized = query.trim().lowercase()
        if (normalized.isEmpty()) {
            emojiAdapter.submitList(recentEmojis.toList())
            return
        }
        searchJob = panelScope.launch {
            val result = withContext(Dispatchers.Default) {
                searchEntries.asSequence()
                    .filter { it.searchable.contains(normalized) }
                    .map { it.emoji }
                    .distinct()
                    .take(160)
                    .toList()
            }
            if (isSearchMode && searchQuery.trim().lowercase() == normalized) {
                emojiAdapter.submitList(result)
            }
        }
    }

    fun refreshUiLanguage() {
        updateSearchBarText()
        updateCategoryHeader()
        categoryBar.childrenSequence().forEachIndexed { index, view ->
            view.contentDescription = if (index == 0) AppStrings.text(context, "emoji_category_recent")
            else categories.getOrNull(index - 1)?.let {
                AppStrings.text(context, "emoji_category_${it.id.replace('-', '_')}")
            }.orEmpty()
        }
    }

    private fun roundedDrawable(color: Int, radiusDp: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
        strokeColor?.let { setStroke(dp(1), it) }
    }

    override fun onDetachedFromWindow() {
        searchJob?.cancel()
        panelScope.cancel()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (panelScope.coroutineContext[Job]?.isActive != true) {
            panelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            loadEmojiDataset()
        }
    }

    private inner class EmojiAdapter : RecyclerView.Adapter<EmojiHolder>() {
        private var items: List<String> = emptyList()
        fun submitList(next: List<String>) {
            val notoPaint = bundledNotoPaint(context)
            items = next.filter { notoPaint.hasGlyph(it.replace("\uFE0F", "")) }
            notifyDataSetChanged()
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EmojiHolder {
            val cell = TextView(context).apply {
                setTextSize(23f)
                typeface = glyphTypeface
                gravity = Gravity.CENTER
                layoutParams = RecyclerView.LayoutParams(
                    if (isSearchMode) dp(48) else RecyclerView.LayoutParams.MATCH_PARENT,
                    if (isSearchMode) dp(42) else dp(42)
                )
                isClickable = true
                isFocusable = true
            }
            return EmojiHolder(cell)
        }
        override fun onBindViewHolder(holder: EmojiHolder, position: Int) {
            val cell = holder.itemView as TextView
            cell.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) selectEmoji(items[index], cell)
            }
            cell.setOnLongClickListener {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) showSkinTonePicker(items[index], cell) else false
            }
            cell.typeface = glyphTypeface
            cell.text = items[position]
            val expectedWidth = if (isSearchMode) dp(48) else RecyclerView.LayoutParams.MATCH_PARENT
            val params = cell.layoutParams
            if (params.width != expectedWidth) {
                params.width = expectedWidth
                cell.layoutParams = params
            }
            cell.contentDescription = items[position]
        }
        override fun getItemCount(): Int = items.size
    }

    private class EmojiHolder(view: TextView) : RecyclerView.ViewHolder(view)

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        recyclerView.setBackgroundColor(theme.bgColor)
        categoryScroll.setBackgroundColor(theme.panelSurfaceColor)
        categoryBar.setBackgroundColor(theme.panelSurfaceColor)
        bottomBar.setBackgroundColor(theme.panelSurfaceColor)
        (topHairline as HairlineView).lineColor =
            if (theme.topBarHairlineColor != 0) theme.topBarHairlineColor else theme.dividerColor
        searchBar.background = roundedDrawable(
            if (theme.isGlassStyle) theme.keySpecialColor else theme.bgColor,
            18,
            if (theme.isGlassStyle) theme.glassBorderMidColor else theme.dividerColor
        )
        searchGlyph.setTextColor(theme.iconColor)
        searchText.setTextColor(theme.hintTextColor)
        searchClear.setTextColor(theme.iconColor)
        categoryHeader.setTextColor(theme.hintTextColor)
        btnKeyboard.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnKeyboard.setTextColor(theme.iconColor)
        btnKeyboard.elevation = dp(2).toFloat()
        btnBackspace.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnBackspace.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 24f))
        btnBackspace.elevation = dp(2).toFloat()
        updateCategoryHighlights()
        updateSearchBarText()
        invalidate()
    }

    private inner class HairlineView(context: Context) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.75f * density
        }
        var lineColor: Int = currentTheme.dividerColor
            set(value) { field = value; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            linePaint.color = lineColor
            val y = height / 2f
            canvas.drawLine(0f, y, width.toFloat(), y, linePaint)
        }
    }

    private inner class CategoryIconView(context: Context, private val categoryId: String) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 1.8f * density
        }
        private val path = Path()
        private val rect = RectF()
        var iconColor: Int = currentTheme.iconColor
            set(value) { field = value; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) * 0.34f
            paint.color = iconColor
            fillPaint.color = iconColor
            when (categoryId) {
                "recent" -> {
                    canvas.drawCircle(cx, cy, r, paint)
                    canvas.drawLine(cx, cy, cx, cy - r * 0.58f, paint)
                    canvas.drawLine(cx, cy, cx + r * 0.45f, cy + r * 0.2f, paint)
                }
                "smileys-emotion" -> {
                    canvas.drawCircle(cx, cy, r, paint)
                    canvas.drawCircle(cx - r * .35f, cy - r * .2f, r * .07f, fillPaint)
                    canvas.drawCircle(cx + r * .35f, cy - r * .2f, r * .07f, fillPaint)
                    rect.set(cx - r * .48f, cy - r * .25f, cx + r * .48f, cy + r * .52f)
                    canvas.drawArc(rect, 18f, 144f, false, paint)
                }
                "people-body" -> {
                    canvas.drawCircle(cx, cy - r * .48f, r * .34f, paint)
                    rect.set(cx - r * .7f, cy - r * .02f, cx + r * .7f, cy + r * 1.15f)
                    canvas.drawArc(rect, 180f, 180f, false, paint)
                }
                "animals-nature" -> {
                    path.reset()
                    path.moveTo(cx, cy + r)
                    path.cubicTo(cx - r * 1.2f, cy + r * .15f, cx - r * .65f, cy - r, cx, cy - r)
                    path.cubicTo(cx + r * .95f, cy - r * .85f, cx + r * 1.1f, cy + r * .2f, cx, cy + r)
                    canvas.drawPath(path, paint)
                    canvas.drawLine(cx, cy + r, cx, cy - r * .55f, paint)
                }
                "food-drink" -> {
                    rect.set(cx - r, cy - r * .35f, cx + r, cy + r * .75f)
                    canvas.drawArc(rect, 0f, 180f, false, paint)
                    canvas.drawLine(cx - r, cy + r * .2f, cx + r, cy + r * .2f, paint)
                    canvas.drawLine(cx - r * .35f, cy - r, cx - r * .1f, cy - r * .35f, paint)
                    canvas.drawLine(cx + r * .05f, cy - r, cx + r * .3f, cy - r * .35f, paint)
                }
                "travel-places" -> {
                    rect.set(cx - r * 1.1f, cy - r * .35f, cx + r * 1.1f, cy + r * .55f)
                    canvas.drawRoundRect(rect, r * .18f, r * .18f, paint)
                    canvas.drawLine(cx - r * .65f, cy - r * .35f, cx - r * .35f, cy - r * .85f, paint)
                    canvas.drawLine(cx - r * .35f, cy - r * .85f, cx + r * .45f, cy - r * .85f, paint)
                    canvas.drawCircle(cx - r * .62f, cy + r * .62f, r * .18f, paint)
                    canvas.drawCircle(cx + r * .62f, cy + r * .62f, r * .18f, paint)
                }
                "activities" -> {
                    canvas.drawCircle(cx, cy, r, paint)
                    canvas.drawLine(cx - r * .88f, cy - r * .3f, cx + r * .88f, cy + r * .3f, paint)
                    canvas.drawLine(cx - r * .88f, cy + r * .3f, cx + r * .88f, cy - r * .3f, paint)
                    canvas.drawOval(RectF(cx - r * .4f, cy - r, cx + r * .4f, cy + r), paint)
                }
                "objects" -> {
                    canvas.drawCircle(cx, cy - r * .18f, r * .68f, paint)
                    canvas.drawLine(cx - r * .3f, cy + r * .52f, cx + r * .3f, cy + r * .52f, paint)
                    canvas.drawLine(cx - r * .24f, cy + r * .78f, cx + r * .24f, cy + r * .78f, paint)
                    canvas.drawLine(cx, cy - r * .95f, cx, cy - r * .72f, paint)
                }
                "symbols" -> {
                    path.reset()
                    path.moveTo(cx, cy + r)
                    path.cubicTo(cx - r * 1.55f, cy - r * .05f, cx - r * .65f, cy - r * 1.2f, cx, cy - r * .45f)
                    path.cubicTo(cx + r * .65f, cy - r * 1.2f, cx + r * 1.55f, cy - r * .05f, cx, cy + r)
                    canvas.drawPath(path, paint)
                }
                "flags" -> {
                    canvas.drawLine(cx - r * .72f, cy - r, cx - r * .72f, cy + r, paint)
                    path.reset()
                    path.moveTo(cx - r * .65f, cy - r * .88f)
                    path.lineTo(cx + r * .85f, cy - r * .55f)
                    path.lineTo(cx - r * .15f, cy + r * .02f)
                    path.close()
                    canvas.drawPath(path, paint)
                }
            }
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = iconColor }
    }

    /**
     * Drop attached, cached and pooled emoji TextViews so HWUI can reclaim
     * their color-glyph render resources when the panel is no longer visible.
     */
    fun releaseTransientViewCaches() {
        recyclerView.stopScroll()
        recyclerView.setItemViewCacheSize(0)
        // Detaching the adapter makes RecyclerView recycle attached children via its public API.
        val currentAdapter = recyclerView.adapter
        recyclerView.adapter = null
        recyclerView.recycledViewPool.clear()
        recyclerView.adapter = currentAdapter
        recyclerView.setItemViewCacheSize(4)
        recyclerView.invalidate()
    }

    fun onTrimMemory(level: Int) {
        ErrorDiagnosticLogger.logMemory("IosEmojiPanelView.onTrimMemory(level=$level)")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            releaseTransientViewCaches()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (error: RuntimeException) {
            ErrorDiagnosticLogger.logUi("Emoji RecyclerView layout failed", error)
        }
    }

    private fun LinearLayout.childrenSequence(): Sequence<View> =
        (0 until childCount).asSequence().mapNotNull { getChildAt(it) }

    companion object {
        private val datasetLock = Any()
        private val sharedEmojiViewPool = RecyclerView.RecycledViewPool().apply {
            setMaxRecycledViews(0, 24)
        }
        @Volatile private var cachedEmojiDataset: EmojiDataset? = null
        @Volatile private var cachedEmojiTypeface: Typeface? = null
        @Volatile private var cachedNotoPaint: Paint? = null

        private fun bundledEmojiTypeface(context: Context): Typeface =
            bundledNotoPaint(context).typeface ?: Typeface.DEFAULT

        private fun bundledNotoPaint(context: Context): Paint {
            cachedNotoPaint?.let { return it }
            synchronized(this) {
                cachedNotoPaint?.let { return it }
                val loadedTypeface = runCatching {
                    Typeface.createFromAsset(context.applicationContext.assets, "fonts/NotoColorEmoji.ttf")
                }.onFailure { error ->
                    ErrorDiagnosticLogger.logUi("NotoColorEmoji.ttf font loading failed; using Typeface.DEFAULT", error)
                }.getOrElse { Typeface.DEFAULT }
                cachedEmojiTypeface = loadedTypeface
                return Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = loadedTypeface
                }.also { cachedNotoPaint = it }
            }
        }
    }
}
