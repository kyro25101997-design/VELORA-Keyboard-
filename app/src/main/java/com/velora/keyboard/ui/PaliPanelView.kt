package com.velora.keyboard.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.theme.KeyboardTheme

/** Recycler-backed, theme-aware Pali conjunct and ready-to-type word picker. */
class PaliPanelView(
    context: Context,
    private val onConjunctSelected: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onBackToKeyboard: () -> Unit
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private var activeTheme = KeyboardTheme.IOS_LIGHT
    private val recycler = RecyclerView(context)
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
        Group("ဋဝဂ်", "Ta-varga 1", listOf("ဋ္ဋ", "ဋ္ဌ", "ဍ္ဍ", "ဍ္ဎ", "ဏ္ဋ", "ဏ္ဌ", "ဏ္ဍ", "ဏှ")),
        Group("တဝဂ်", "Ta-varga 2", listOf("တ္တ", "တ္ထ", "ဒ္ဒ", "ဒ္ဓ", "န္တ", "န္ထ", "န္ဒ", "န္ဓ", "န္န")),
        Group("ပဝဂ်", "Pa-varga", listOf("ပ္ပ", "ပ္ဖ", "ဗ္ဗ", "ဗ္ဘ", "မ္ပ", "မ္ဖ", "မ္ဗ", "မ္ဘ", "မ္မ")),
        Group("အဝဂ် နှင့် အထူးအဆင့်များ", "A-varga & Special Conjuncts", listOf("ယျ", "လ္လ", "ဝှ", "ဿ", "သ္မ", "ဠှ", "က္ကျ", "တ္တြ", "ဒ္ဒြ", "န္ဒြ", "ပ္ပျ", "မ္မျ")),
        Group("စာပေသုံး အထူးစာလုံးဆင့်များ", "Extended Literary Conjuncts", listOf("ဟ္မ", "ဟ္န", "သ္န", "သ္ပ", "သ္ဝ", "လ္ဟ", "ဒ္ဓြ", "န္တြ")),
        Group("ယပင့်ဆင့် နှင့် အထူးတွဲဖက်များ", "Ya-conjuncts & Special Pairs", listOf("က္လ", "က္ဝ", "ခ္ယ", "ဂ္ယ", "စ္ယ", "ဇ္ယ", "တ္ယ", "ဒ္ယ", "ဓ္ယ", "န္ယ", "ပ္ယ", "ဗ္ယ", "ဘ္ယ", "မ္ယ")),
        Group("ရိုက်ရခက်သော ပါဠ်ဆင့် စကားလုံးများ", "Ready-to-Type Stacked Words", listOf("သင်္က", "သင်္ခ", "သင်္ဂ", "မင်္ဂ", "မန္တ", "စန္ဒ", "ဣန္ဒြေ", "အိန္ဒြေ", "ဥက္ကဋ္ဌ", "ပဋ္ဌာန်း", "သစ္စာ", "ပညာ", "ဝိဇ္ဇာ", "ပစ္စည်း", "မေတ္တာ", "ဗြဟ္မာ", "သင်္ဘော", "ပုဏ္ဏား", "တိရစ္ဆာန်", "ဘဏ္ဍာ"), 4)
    )

    private data class Entry(val group: Group, val value: String? = null) {
        val isHeader: Boolean get() = value == null
    }

    private val entries: List<Entry> = buildList {
        groups.forEach { group ->
            add(Entry(group))
            group.keys.forEach { add(Entry(group, it)) }
        }
    }

    private val adapter = PaliAdapter()
    private val actionBar: LinearLayout
    private var keyBackgroundState: Drawable.ConstantState? = null
    private var keyBackgroundThemeKey: Int = 0

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        recycler.layoutManager = GridLayoutManager(context, 20).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    val entry = entries.getOrNull(position) ?: return 20
                    return if (entry.isHeader) 20 else 20 / entry.group.columns
                }
            }
        }
        recycler.adapter = adapter
        recycler.setHasFixedSize(true)
        recycler.itemAnimator = null
        recycler.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        actionBar = buildBottomBar()
        addView(actionBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        applyTheme(activeTheme)
    }

    private inner class PaliAdapter : RecyclerView.Adapter<PaliHolder>() {
        override fun getItemViewType(position: Int): Int = if (entries[position].isHeader) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PaliHolder {
            val view = TextView(context).apply {
                gravity = if (viewType == 0) Gravity.CENTER_VERTICAL else Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                isSingleLine = true
                setPadding(if (viewType == 0) dp(12) else dp(3), 0, if (viewType == 0) dp(12) else dp(3), 0)
                if (viewType == 1) {
                    isClickable = true
                    isFocusable = true
                    typeface = keyTypeface
                } else {
                    typeface = Typeface.DEFAULT_BOLD
                }
            }
            return PaliHolder(view, viewType)
        }

        override fun onBindViewHolder(holder: PaliHolder, position: Int) {
            val entry = entries[position]
            val tv = holder.itemView as TextView
            if (entry.isHeader) {
                tv.text = if (AppStrings.isMyanmarUi(context)) entry.group.my else entry.group.en
                tv.setTextColor(activeTheme.textColor)
                tv.textSize = 13f
                tv.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34))
            } else {
                val value = entry.value.orEmpty()
                tv.text = value
                tv.setTextColor(activeTheme.textColor)
                tv.textSize = if (entry.group.columns == 4) 17f else 19f
                tv.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(if (entry.group.columns == 4) 48 else 43)).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                if (holder.boundThemeKey != keyBackgroundThemeKey) {
                    tv.background = keyBackgroundState?.newDrawable(resources)?.mutate()
                    holder.boundThemeKey = keyBackgroundThemeKey
                }
                tv.setOnClickListener {
                    KeyFeedbackManager.performFeedback(tv, 0)
                    tv.playSoundEffect(SoundEffectConstants.CLICK)
                    onConjunctSelected(value)
                }
            }
        }

        override fun getItemCount(): Int = entries.size
    }

    private inner class PaliHolder(view: View, val viewType: Int) : RecyclerView.ViewHolder(view) {
        var boundThemeKey: Int = 0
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
        bar.addView(abc, LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(spacer, LayoutParams(0, 1, 1f))
        bar.addView(delete, LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT))
        bar.tag = listOf(abc, delete)
        return bar
    }

    fun refreshUiLanguage() {
        adapter.notifyDataSetChanged()
        val actions = actionBar.tag as? List<*> ?: return
        (actions.getOrNull(0) as? TextView)?.text = if (AppStrings.isMyanmarUi(context)) "ကခဂ" else "ABC"
    }

    fun applyTheme(theme: KeyboardTheme) {
        activeTheme = theme
        setBackgroundColor(theme.bgColor)
        recycler.setBackgroundColor(theme.bgColor)
        val themeKey = 31 * theme.keyNormalColor + theme.keyPressedColor
        if (themeKey != keyBackgroundThemeKey || keyBackgroundState == null) {
            val fill = GradientDrawable().apply {
                cornerRadius = 5.5f * density
                setColor(theme.keyNormalColor)
                if (theme.isGlassStyle) setStroke(dp(1), theme.glassBorderMidColor)
            }
            keyBackgroundState = RippleDrawable(ColorStateList.valueOf(theme.keyPressedColor), fill, null).constantState
            keyBackgroundThemeKey = themeKey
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
        adapter.notifyDataSetChanged()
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

    companion object {
        fun itemCountForValidation(): Int = 96
    }
}
