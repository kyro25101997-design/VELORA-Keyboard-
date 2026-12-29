package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper

class IosVoicePanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {

    var onMicToggleClicked: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val statusText: TextView
    private val creditText: TextView
    private val micButton: ImageView
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView
    private val waveView: WaveformBarView
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
    private var isListening: Boolean = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())
        setPadding((12f * density).toInt(), (10f * density).toInt(), (12f * density).toInt(), (6f * density).toInt())

        statusText = TextView(context).apply {
            text = "မိုက်ခရိုဖုန်းကို နှိပ်ပြီး စကားပြောပါ (မြန်မာ / English)"
            textSize = 14f
            gravity = Gravity.CENTER
        }

        waveView = WaveformBarView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).toInt()).apply {
                topMargin = (8f * density).toInt()
                bottomMargin = (8f * density).toInt()
            }
        }

        val micBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(KeyboardTheme.IOS_LIGHT.actionReturnBgColor)
        }

        micButton = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = micBg
            setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, Color.WHITE, 28f))
            layoutParams = LayoutParams((66f * density).toInt(), (66f * density).toInt())
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onMicToggleClicked?.invoke()
            }
        }

        creditText = TextView(context).apply {
            text = "Powered by Nara SAR (Offline ASR)"
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, (6f * density).toInt(), 0, (6f * density).toInt())
        }

        val bottomRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (42f * density).toInt())
        }

        btnKeyboardIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = (4f * density).toInt()
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }

        btnBackspaceIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (4f * density).toInt()
            }
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }

        bottomRow.addView(btnKeyboardIcon)
        bottomRow.addView(btnBackspaceIcon)

        addView(statusText)
        addView(waveView)
        addView(micButton)
        addView(creditText)
        addView(bottomRow)
    }

    fun setListeningState(listening: Boolean, message: String) {
        isListening = listening
        statusText.text = message
        val micBg = micButton.background as GradientDrawable
        micBg.setColor(if (listening) Color.parseColor("#FF3B30") else currentTheme.actionReturnBgColor)
        if (!listening) waveView.updateAmplitude(0f)
    }

    fun setStatusMessage(message: String) {
        statusText.text = message
    }

    fun updateAmplitude(rms: Float) {
        waveView.updateAmplitude(rms)
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        statusText.setTextColor(theme.textColor)
        creditText.setTextColor(theme.hintTextColor)
        creditText.alpha = 0.8f

        (micButton.background as? GradientDrawable)?.setColor(
            if (isListening) Color.RED else theme.actionReturnBgColor
        )
        micButton.setImageDrawable(
            KeyIconRenderer.createIconDrawable(context, -105, theme.actionReturnTextColor, (28f * density).toInt())
        )
        btnKeyboardIcon.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnBackspaceIcon.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, (20f * density).toInt()))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, (20f * density).toInt()))
        invalidate()
    }

    private class WaveformBarView(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#007AFF")
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 6f
        }
        private val levels = FloatArray(16) { 0.1f }

        fun updateAmplitude(rms: Float) {
            for (i in 0 until levels.size - 1) {
                levels[i] = levels[i + 1]
            }
            levels[levels.lastIndex] = (rms * 5f).coerceIn(0.08f, 1.0f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val step = width / (levels.size + 1).toFloat()
            val cy = height / 2f
            for (i in levels.indices) {
                val x = step * (i + 1)
                val halfH = (height * 0.45f) * levels[i]
                canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
            }
        }
    }
}
