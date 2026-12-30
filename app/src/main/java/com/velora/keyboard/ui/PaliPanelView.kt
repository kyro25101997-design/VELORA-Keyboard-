package com.velora.keyboard.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.theme.KeyboardTheme

/** Programmatic, theme-aware Pali conjunct and ready-to-type word picker. */
class PaliPanelView(
    context: Context,
    private val onConjunctSelected: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onBackToKeyboard: () -> Unit
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private var activeTheme = KeyboardTheme.IOS_LIGHT
    private val scroll = ScrollView(context)
    private val content = LinearLayout(context).apply { orientation = VERTICAL }
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatingDelete = false
    private val repeatDelete = object : Runnable {
        override fun run() {
            if (!repeatingDelete) return
            onBackspace()
            repeatHandler.postDelayed(this, 55L)
        }
    }

    private val keyTypeface: Typeface by lazy(LazyThreadSafetyMode.NONE) {
        try { Typeface.createFromAsset(context.assets, "fonts/Pyidaungsu.ttf") }
        catch (_: Exception) { Typeface.DEFAULT }
    }

    private data class Group(
        val my: String,
        val en: String,
        val keys: List<String>,
        val columns: Int = 5
    )

    private val groups = listOf(
        Group("ကဝဂ်", "Ka-varga", listOf("က္က", "က္ခ", "ဂ္ဂ", "ဂ္ဃ", "င်္က", "င်္ခ", "င်္ဂ", "င်္ဃ")),
        Group("စဝဂ်", "Ca-varga", listOf("စ္စ", "စ္ဆ", "ဇ္ဇ", "ဇ္ဈ", "ဉ္စ", "ဉ္ဆ", "ဉ္ဇ", "ဉ္ဈ")),
        Group("ဋဝဂ်", "Ta-varga 1", listOf("ဋ္ဋ", "ဋ္ဌ", "ဍ္ဍ", "ဍ္ဎ", "ဏ္ဋ", "ဏ္ဌ", "ဏ္ဍ", "ဏ္ဎ", "ဏှ")),
        Group("တဝဂ်", "Ta-varga 2", listOf("တ္တ", "တ္ထ", "ဒ္ဒ", "ဒ္ဓ", "န္တ", "န္ထ", "န္ဒ", "န္ဓ", "န္န")),
        Group("ပဝဂ်", "Pa-varga", listOf("ပ္ပ", "ပ္ဖ", "ဗ္ဗ", "ဗ္ဘ", "မ္ပ", "မ္ဖ", "မ္ဗ", "မ္ဘ", "မ္မ")),
        Group("အဝဂ် နှင့် အထူးအဆင့်များ", "A-varga & Special Conjuncts", listOf("ယျ", "လ္လ", "ဝှ", "ဿ", "သ္မ", "ဠှ", "က္ကျ", "တ္တြ", "ဒ္ဒြ", "န္ဒြ", "ပ္ပျ", "မ္မျ")),
        Group("စာပေသုံး အထူးစာလုံးဆင့်များ", "Extended Literary Conjuncts", listOf("ဟ္မ", "ဟ္န", "ဟ္လ", "ဟ္ဝ", "သ္သ", "သ္န", "သ္ပ", "သ္ယ", "သ္ဝ", "လ္ယ", "လ္ဟ", "ယှ", "က္ခြ", "ဂ္ဂြ", "တ္ထြ", "ဒ္ဓြ", "န္တြ", "ပ္ပြ", "ဗ္ဗြ", "မ္ဘြ")),
        Group("ယပင့်ဆင့် နှင့် အထူးတွဲဖက်များ", "Ya-conjuncts & Special Pairs", listOf("က္လ", "က္ဝ", "ခ္ယ", "ဂ္ယ", "ဃ္ယ", "စ္ယ", "ဇ္ယ", "တ္ယ", "ဒ္ယ", "ဓ္ယ", "န္ယ", "ပ္ယ", "ဗ္ယ", "ဘ္ယ", "မ္ယ")),
        Group("ရိုက်ရခက်သော ပါဠ်ဆင့် စကားလုံးများ", "Ready-to-Type Stacked Words", listOf("သင်္က", "သင်္ခ", "သင်္ဂ", "မင်္ဂ", "မန္တ", "စန္ဒ", "ဣန္ဒြေ", "အိန္ဒြေ", "ဥက္ကဋ္ဌ", "ပဋ္ဌာန်း", "သစ္စာ", "ပညာ", "ဝိဇ္ဇာ", "ပစ္စည်း", "မေတ္တာ", "ဗြဟ္မာ", "သင်္ဘော", "ပုဏ္ဏား", "တိရစ္ဆာန်", "ဘဏ္ဍာ"), 4)
    )

    private val actionBar: LinearLayout

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        scroll.isFillViewport = false
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        scroll.isSmoothScrollingEnabled = true
        scroll.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        actionBar = buildBottomBar()
        addView(actionBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ))
        buildGroups()
        applyTheme(activeTheme)
    }

    private fun buildGroups() {
        content.removeAllViews()
        val myanmarUi = AppStrings.isMyanmarUi(context)
        groups.forEach { group ->
            val header = TextView(context).apply {
                text = if (myanmarUi) group.my else group.en
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(4))
                isSingleLine = true
            }
            content.addView(header, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
            ))

            val columns = group.columns
            val grid = GridLayout(context).apply {
                columnCount = columns
                rowCount = (group.keys.size + columns - 1) / columns
                alignmentMode = GridLayout.ALIGN_BOUNDS
                useDefaultMargins = false
            }
            group.keys.forEachIndexed { index, value ->
                val key = object : TextView(context) {
                    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                        super.onSizeChanged(w, h, oldw, oldh)
                        if (columns == 4) {
                            val inset = (w * 0.05f).toInt()
                            setPadding(inset, 0, inset, 0)
                        }
                    }
                }.apply {
                    text = value
                    textSize = if (columns == 4) 17f else 19f
                    typeface = keyTypeface
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    isSingleLine = true
                    isClickable = true
                    isFocusable = true
                    if (columns == 4) {
                        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                            this, 10, 17, 1, TypedValue.COMPLEX_UNIT_SP
                        )
                    }
                    setOnClickListener {
                        KeyFeedbackManager.performFeedback(this, 0)
                        playSoundEffect(SoundEffectConstants.CLICK)
                        onConjunctSelected(value)
                    }
                }
                val lp = GridLayout.LayoutParams(
                    GridLayout.spec(index / columns, 1f),
                    GridLayout.spec(index % columns, 1f)
                ).apply {
                    width = 0
                    height = dp(if (columns == 4) 48 else 43)
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                grid.addView(key, lp)
            }
            content.addView(grid, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    private fun buildBottomBar(): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        val abc = TextView(context).apply {
            text = if (AppStrings.isMyanmarUi(context)) "ကခဂ" else "ABC"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -106)
                playSoundEffect(SoundEffectConstants.CLICK)
                onBackToKeyboard()
            }
        }
        val spacer = View(context)
        val delete = TextView(context).apply {
            text = "⌫"
            textSize = 23f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        repeatingDelete = true
                        KeyFeedbackManager.performFeedback(v, -5)
                        playSoundEffect(SoundEffectConstants.CLICK)
                        onBackspace()
                        repeatHandler.postDelayed(repeatDelete, 420L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        repeatingDelete = false
                        repeatHandler.removeCallbacks(repeatDelete)
                        true
                    }
                    else -> true
                }
            }
        }
        bar.addView(abc, LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(delete, LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.tag = listOf(abc, delete)
        return bar
    }

    fun refreshUiLanguage() {
        buildGroups()
        applyTheme(activeTheme)
    }

    fun applyTheme(theme: KeyboardTheme) {
        activeTheme = theme
        setBackgroundColor(theme.bgColor)
        for (i in 0 until content.childCount) {
            when (val child = content.getChildAt(i)) {
                is TextView -> child.setTextColor(theme.textColor)
                is GridLayout -> for (j in 0 until child.childCount) {
                    val key = child.getChildAt(j) as? TextView ?: continue
                    key.setTextColor(theme.textColor)
                    val fill = GradientDrawable().apply {
                        cornerRadius = 5.5f * density
                        setColor(theme.keyNormalColor)
                        if (theme.isGlassStyle) setStroke(dp(1), theme.glassBorderMidColor)
                    }
                    key.background = RippleDrawable(ColorStateList.valueOf(theme.keyPressedColor), fill, null)
                    key.elevation = dp(1).toFloat()
                }
            }
        }
        actionBar.setBackgroundColor(theme.panelSurfaceColor)
        val actions = actionBar.tag as? List<*> ?: return
        (actions.getOrNull(0) as? TextView)?.apply {
            setTextColor(theme.textColor)
            background = actionBackground(theme)
        }
        (actions.getOrNull(1) as? TextView)?.apply {
            setTextColor(theme.iconColor)
            background = actionBackground(theme)
        }
    }

    private fun actionBackground(theme: KeyboardTheme): RippleDrawable {
        val base = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(theme.keySpecialColor)
            if (theme.isGlassStyle) setStroke(dp(1), theme.glassBorderMidColor)
        }
        return RippleDrawable(ColorStateList.valueOf(theme.keyPressedColor), base, null)
    }

    override fun onDetachedFromWindow() {
        repeatingDelete = false
        repeatHandler.removeCallbacks(repeatDelete)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int) = (value * density).toInt()
}