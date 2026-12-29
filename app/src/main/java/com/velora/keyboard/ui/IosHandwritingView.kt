package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.google.mlkit.vision.digitalink.Ink
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper

class IosHandwritingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), ThemeablePanel {

    var theme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
        set(value) {
            field = value
            invalidate()
        }

    var isMyanmarMode: Boolean = true
        set(value) {
            field = value
            bottomButtons.find { it.id == 6 }?.label = if (value) "မြန်မာ" else "EN"
            invalidate()
        }

    var statusHint: String = "လက်ချောင်းဖြင့် စာရေးဆွဲပါ"
        set(value) {
            field = value
            invalidate()
        }

    var onInkRecognized: ((Ink) -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onToggleLanguage: (() -> Unit)? = null
    var onSpaceClicked: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null
    var onEnterClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4.5f * density
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 8f * density), 0f)
    }
    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private var backgroundShader: LinearGradient? = null
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val drawPath = Path()
    private var inkBuilder = Ink.builder()
    private var strokeBuilder: Ink.Stroke.Builder? = null
    private val handler = Handler(Looper.getMainLooper())

    private val recognizeRunnable = Runnable {
        val ink = inkBuilder.build()
        if (ink.strokes.isNotEmpty()) {
            onInkRecognized?.invoke(ink)
            clearCanvas()
        }
    }

    private data class PadButton(
        var label: String,
        val id: Int,
        val iconCode: Int,
        val weight: Float,
        val rect: RectF = RectF()
    )

    private val bottomButtons = listOf(
        PadButton("", 1, -106, 1.1f),
        PadButton("မြန်မာ", 6, 0, 1.3f),
        PadButton("Clear", 2, 0, 1.2f),
        PadButton("space", 3, 0, 2.6f),
        PadButton("", 4, -5, 1.1f),
        PadButton("", 5, 10, 1.5f)
    )
    private var pressedButton: PadButton? = null
    private var padAreaBottom = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (240f * density).toInt()
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val btnHeight = 42f * density
        val margin = 4.5f * density
        padAreaBottom = h - btnHeight - (margin * 2f)
        backgroundShader = if (theme.bgColor != theme.bgGradientEndColor) LinearGradient(0f, 0f, 0f, h.toFloat(), theme.bgColor, theme.bgGradientEndColor, Shader.TileMode.CLAMP) else null

        val totalWeight = bottomButtons.sumOf { it.weight.toDouble() }.toFloat()
        val availableW = w - (margin * 2f) - (margin * (bottomButtons.size - 1))
        var curX = margin
        val topY = padAreaBottom + margin

        for (btn in bottomButtons) {
            val bw = (availableW / totalWeight) * btn.weight
            btn.rect.set(curX, topY, curX + bw, topY + btnHeight)
            curX += bw + margin
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (backgroundShader != null) {
            btnPaint.shader = backgroundShader
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), btnPaint)
            btnPaint.shader = null
        } else {
            canvas.drawColor(theme.bgColor)
        }

        val padRect = RectF(6f * density, 4f * density, width - 6f * density, padAreaBottom)
        btnPaint.color = theme.keyNormalColor
        canvas.drawRoundRect(padRect, 8f * density, 8f * density, btnPaint)
        if (theme.isGlass) {
            borderPaint.color = theme.keyBorderColor ?: android.graphics.Color.TRANSPARENT
            borderPaint.strokeWidth = 0.75f * density
            canvas.drawRoundRect(padRect, 8f * density, 8f * density, borderPaint)
            theme.keyTopHighlightColor?.let { highlight ->
                borderPaint.color = highlight
                borderPaint.strokeWidth = 1f * density
                canvas.drawLine(padRect.left + 8f * density, padRect.top + 0.5f * density, padRect.right - 8f * density, padRect.top + 0.5f * density, borderPaint)
            }
        }

        guidePaint.color = theme.dividerColor
        guidePaint.alpha = 50
        val guideY = padRect.top + (padRect.height() * 0.65f)
        canvas.drawLine(padRect.left + 16f * density, guideY, padRect.right - 16f * density, guideY, guidePaint)

        if (drawPath.isEmpty) {
            textPaint.color = theme.textColor
            textPaint.alpha = 90
            textPaint.textSize = 14f * density
            canvas.drawText(statusHint, padRect.centerX(), padRect.centerY(), textPaint)
            textPaint.alpha = 255
        }

        strokePaint.color = theme.textColor
        canvas.drawPath(drawPath, strokePaint)

        shadowPaint.color = theme.keyShadowColor
        textPaint.color = theme.textColor
        textPaint.textSize = 14f * density

        for (btn in bottomButtons) {
            val isPressed = btn === pressedButton
            canvas.drawRoundRect(btn.rect, 5f * density, 5f * density, shadowPaint)
            btnPaint.color = when {
                isPressed -> theme.keySpecialPressedColor
                btn.id == 3 -> theme.keyNormalColor
                else -> theme.keySpecialColor
            }
            val face = RectF(btn.rect.left, btn.rect.top, btn.rect.right, btn.rect.bottom - 1f * density)
            canvas.drawRoundRect(face, 5f * density, 5f * density, btnPaint)
            if (theme.isGlass) {
                theme.keyBorderColor?.let { border ->
                    borderPaint.color = border
                    borderPaint.strokeWidth = 0.75f * density
                    canvas.drawRoundRect(face, 5f * density, 5f * density, borderPaint)
                }
            }

            if (btn.iconCode != 0) {
                KeyIconRenderer.drawKeyIcon(canvas, btn.iconCode, face, theme.textColor, density)
            } else {
                val textY = face.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(btn.label, face.centerX(), textY, textPaint)
            }
        }
    }

    override fun applyTheme(theme: KeyboardTheme) {
        this.theme = theme
        backgroundShader = if (height > 0 && theme.bgColor != theme.bgGradientEndColor) {
            LinearGradient(0f, 0f, 0f, height.toFloat(), theme.bgColor, theme.bgGradientEndColor, Shader.TileMode.CLAMP)
        } else null
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        val t = System.currentTimeMillis()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitBtn = bottomButtons.find { it.rect.contains(x, y) }
                if (hitBtn != null) {
                    pressedButton = hitBtn
                    KeyFeedbackManager.performFeedback(this, if (hitBtn.id == 4) -5 else 32)
                    invalidate()
                    return true
                }
                if (y <= padAreaBottom) {
                    handler.removeCallbacks(recognizeRunnable)
                    drawPath.moveTo(x, y)
                    strokeBuilder = Ink.Stroke.builder().apply {
                        addPoint(Ink.Point.create(x, y, t))
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedButton == null && strokeBuilder != null && y <= padAreaBottom) {
                    drawPath.lineTo(x, y)
                    strokeBuilder?.addPoint(Ink.Point.create(x, y, t))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val btn = pressedButton
                if (btn != null) {
                    when (btn.id) {
                        1 -> onSwitchToKeyboard?.invoke()
                        2 -> clearCanvas()
                        3 -> onSpaceClicked?.invoke()
                        4 -> onBackspaceClicked?.invoke()
                        5 -> onEnterClicked?.invoke()
                        6 -> onToggleLanguage?.invoke()
                    }
                    pressedButton = null
                    invalidate()
                    return true
                }
                strokeBuilder?.let { sb ->
                    sb.addPoint(Ink.Point.create(x, y, t))
                    inkBuilder.addStroke(sb.build())
                    strokeBuilder = null
                    handler.postDelayed(recognizeRunnable, 650L)
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedButton = null
                strokeBuilder = null
                invalidate()
            }
        }
        return true
    }

    fun clearCanvas() {
        handler.removeCallbacks(recognizeRunnable)
        drawPath.reset()
        inkBuilder = Ink.builder()
        strokeBuilder = null
        invalidate()
    }
}
