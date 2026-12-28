package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme

class IosVoicePanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var onMicToggleClicked: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val statusText: TextView
    private val creditText: TextView
    private val micButton: TextView
    private val waveView: WaveformBarView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            (240f * density).toInt()
        )
        setPadding(
            (16f * density).toInt(),
            (12f * density).toInt(),
            (16f * density).toInt(),
            (10f * density).toInt()
        )

        statusText = TextView(context).apply {
            text = "မိုက်ခရိုဖုန်းကို နှိပ်ပြီး စကားပြောပါ (မြန်မာ / English)"
            textSize = 14f
            gravity = Gravity.CENTER
        }

        waveView = WaveformBarView(context).apply {
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                (48f * density).toInt()
            ).apply {
                topMargin = (10f * density).toInt()
                bottomMargin = (10f * density).toInt()
            }
        }

        micButton = TextView(context).apply {
            text = "🎙️"
            textSize = 28f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#007AFF"))
            }
            layoutParams = LayoutParams(
                (68f * density).toInt(),
                (68f * density).toInt()
            )
            contentDescription = "Start or stop voice recording"
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onMicToggleClicked?.invoke()
            }
        }

        creditText = TextView(context).apply {
            text = "Powered by Nara SAR (Offline ASR)"
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, (8f * density).toInt(), 0, (6f * density).toInt())
        }

        val bottomRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                (40f * density).toInt()
            )
        }

        val btnKeyboard = Button(context).apply {
            text = "⌨️ Keyboard"
            textSize = 13f
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, 32)
                onSwitchToKeyboard?.invoke()
            }
        }

        val btnDelete = Button(context).apply {
            text = "⌫"
            textSize = 15f
            contentDescription = "Backspace"
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                KeyFeedbackManager.performFeedback(this, -5)
                onBackspaceClicked?.invoke()
            }
        }

        bottomRow.addView(btnKeyboard)
        bottomRow.addView(btnDelete)
        addView(statusText)
        addView(waveView)
        addView(micButton)
        addView(creditText)
        addView(bottomRow)
    }

    fun setListeningState(listening: Boolean, message: String) {
        statusText.text = message
        (micButton.background as? GradientDrawable)?.setColor(
            if (listening) Color.parseColor("#FF3B30")
            else Color.parseColor("#007AFF")
        )
        micButton.text = if (listening) "⏹️" else "🎙️"
        micButton.contentDescription = if (listening) "Stop voice recording" else "Start voice recording"
        if (!listening) waveView.updateAmplitude(0f)
    }

    fun setStatusMessage(message: String) {
        statusText.text = message
    }

    fun updateAmplitude(rms: Float) {
        waveView.updateAmplitude(rms)
    }

    fun applyTheme(theme: KeyboardTheme) {
        val backgroundColor = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#D1D3D9")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#1B1B1B")
            KeyboardTheme.LIQUID_GLASS -> Color.parseColor("#E61E293B")
        }
        setBackgroundColor(backgroundColor)
        statusText.setTextColor(theme.textColor)
        creditText.setTextColor(theme.textColor)
        creditText.alpha = 0.65f
    }

    private class WaveformBarView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#007AFF")
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 6f * density
        }
        private val levels = FloatArray(16) { 0.1f }

        fun updateAmplitude(rms: Float) {
            for (i in 0 until levels.size - 1) {
                levels[i] = levels[i + 1]
            }
            levels[levels.lastIndex] = (rms * 5f).coerceIn(0.08f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val step = width / (levels.size + 1).toFloat()
            val centerY = height / 2f
            for (i in levels.indices) {
                val x = step * (i + 1)
                val halfHeight = (height * 0.45f) * levels[i]
                canvas.drawLine(
                    x,
                    centerY - halfHeight,
                    x,
                    centerY + halfHeight,
                    barPaint
                )
            }
        }
    }
}
