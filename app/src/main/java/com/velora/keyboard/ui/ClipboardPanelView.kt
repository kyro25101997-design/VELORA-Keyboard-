package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private val listContainer: LinearLayout
    private val headerTitle: TextView
    private val btnClear: TextView
    private val btnBackIcon: ImageView
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
    private var currentItems: List<String> = emptyList()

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

        val scrollView = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }

        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding((10f * density).toInt(), (4f * density).toInt(), (10f * density).toInt(), (8f * density).toInt())
        }
        scrollView.addView(listContainer)

        addView(header)
        addView(scrollView)
    }

    fun refreshUiLanguage() {
        headerTitle.text = AppStrings.text(context, "clipboard_title")
        btnClear.text = AppStrings.text(context, "clipboard_clear_all")
        setClips(currentItems)
    }

    fun setClips(items: List<String>) {
        currentItems = items.toList()
        listContainer.removeAllViews()
        if (items.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = AppStrings.text(context, "clipboard_empty")
                textSize = 14f
                setTextColor(currentTheme.hintTextColor)
                gravity = Gravity.CENTER
                setPadding(0, (48f * density).toInt(), 0, 0)
            }
            listContainer.addView(emptyTv)
            return
        }

        for (clip in items) {
            val cardBg = PanelThemeHelper.createPanelSurfaceDrawable(currentTheme, 8f * density, density)

            val itemTv = TextView(context).apply {
                text = clip
                textSize = 14f
                setTextColor(currentTheme.textColor)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = cardBg
                setPadding((14f * density).toInt(), (10f * density).toInt(), (14f * density).toInt(), (10f * density).toInt())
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

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        headerTitle.setTextColor(theme.textColor)
        btnClear.setTextColor(theme.textColor)
        btnClear.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackIcon.setImageDrawable(
            KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 24f)
        )
        setClips(currentItems)
    }
}
