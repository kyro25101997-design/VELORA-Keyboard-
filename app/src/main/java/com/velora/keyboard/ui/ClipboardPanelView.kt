package com.velora.keyboard.ui

import android.content.Context
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.graphics.drawable.Drawable
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper

class ClipboardPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {

    var onClipSelected: ((String) -> Unit)? = null
    var onClearAllClicked: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val recyclerView = RecyclerView(context)
    private val headerTitle: TextView
    private val btnClear: TextView
    private val btnBackIcon: ImageView
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
    private var currentItems: List<String> = emptyList()
    private var cardBackgroundState: Drawable.ConstantState? = null
    private var cardThemeKey: Int = 0
    private val clipsAdapter = ClipsAdapter()

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).toInt())
            setPadding((12f * density).toInt(), (4f * density).toInt(), (8f * density).toInt(), (4f * density).toInt())
        }

        headerTitle = TextView(context).apply {
            text = AppStrings.text(context, "clipboard_title")
            textSize = 14f
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        btnClear = TextView(context).apply {
            text = AppStrings.text(context, "clipboard_clear_all")
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding((12f * density).toInt(), 0, (12f * density).toInt(), 0)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                marginEnd = (6f * density).toInt()
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onClearAllClicked?.invoke()
            }
        }

        btnBackIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams((46f * density).toInt(), LayoutParams.MATCH_PARENT)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }

        header.addView(headerTitle)
        header.addView(btnClear)
        header.addView(btnBackIcon)

        recyclerView.layoutManager = LinearLayoutManager(context)
        recyclerView.adapter = clipsAdapter
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = null
        recyclerView.overScrollMode = RecyclerView.OVER_SCROLL_IF_CONTENT_SCROLLS
        recyclerView.setPadding((10f * density).toInt(), (4f * density).toInt(), (10f * density).toInt(), (8f * density).toInt())
        recyclerView.clipToPadding = false

        addView(header)
        addView(recyclerView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun refreshUiLanguage() {
        headerTitle.text = AppStrings.text(context, "clipboard_title")
        btnClear.text = AppStrings.text(context, "clipboard_clear_all")
        clipsAdapter.notifyDataSetChanged()
    }

    fun setClips(items: List<String>) {
        currentItems = items.toList()
        clipsAdapter.notifyDataSetChanged()
    }

    private inner class ClipsAdapter : RecyclerView.Adapter<ClipHolder>() {
        override fun getItemViewType(position: Int): Int = if (currentItems.isEmpty()) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ClipHolder {
            val tv = TextView(context).apply {
                textSize = 14f
                maxLines = if (viewType == 1) 2 else 2
                ellipsize = TextUtils.TruncateAt.END
                if (viewType == 1) gravity = Gravity.CENTER
                setPadding((14f * density).toInt(), (10f * density).toInt(), (14f * density).toInt(), (10f * density).toInt())
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (viewType == 1) (120f * density).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6f * density).toInt()
                }
                isClickable = viewType == 0
                isFocusable = viewType == 0
            }
            return ClipHolder(tv, viewType)
        }

        override fun onBindViewHolder(holder: ClipHolder, position: Int) {
            val tv = holder.itemView as TextView
            if (currentItems.isEmpty()) {
                tv.text = AppStrings.text(context, "clipboard_empty")
                tv.setTextColor(currentTheme.hintTextColor)
                tv.background = null
            } else {
                val clip = currentItems[position]
                tv.text = clip
                tv.setTextColor(currentTheme.textColor)
                if (holder.appliedThemeKey != cardThemeKey) {
                    tv.background = cardBackgroundState?.newDrawable(resources)?.mutate()
                    holder.appliedThemeKey = cardThemeKey
                }
            }
        }

        override fun getItemCount(): Int = if (currentItems.isEmpty()) 1 else currentItems.size
    }

    private inner class ClipHolder(view: TextView, val viewType: Int) : RecyclerView.ViewHolder(view) {
        var appliedThemeKey: Int = 0
        init {
            if (viewType == 0) view.setOnClickListener {
                val position = bindingAdapterPosition
                val clip = currentItems.getOrNull(position) ?: return@setOnClickListener
                KeyFeedbackManager.performFeedback(view, 32)
                onClipSelected?.invoke(clip)
            }
        }
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        headerTitle.setTextColor(theme.textColor)
        btnClear.setTextColor(theme.textColor)
        btnClear.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 24f))
        val nextThemeKey = 31 * theme.textColor + theme.keyNormalColor
        if (nextThemeKey != cardThemeKey || cardBackgroundState == null) {
            cardBackgroundState = PanelThemeHelper.createPanelSurfaceDrawable(theme, 8f * density, density).constantState
            cardThemeKey = nextThemeKey
        }
        clipsAdapter.notifyDataSetChanged()
    }
}
