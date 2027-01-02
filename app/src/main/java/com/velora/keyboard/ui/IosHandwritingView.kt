package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.hypot
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.google.mlkit.vision.digitalink.Ink
import com.velora.keyboard.audio.FeedbackManager
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper

enum class HandwritingState { CHECKING, NEEDS_DOWNLOAD, DOWNLOADING, ERROR, READY }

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
            bottomButtons.find { it.id == 6 }?.label = AppStrings.text(context, if (value) "language_my" else "language_en_native")
            invalidate()
        }

    var statusHint: String = AppStrings.text(context, "handwriting_draw_hint")
        set(value) {
            field = value
            invalidate()
        }

    var onInkRecognized: ((Ink, Long) -> Unit)? = null
    var onPartialPreview: ((String) -> Unit)? = null
    var onTextCommitted: ((String) -> Unit)? = null
    private var currentComposingCandidate: String = ""
    var onKeyAction: ((Int) -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onToggleLanguage: (() -> Unit)? = null
    var onSpaceClicked: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null
    var onEnterClicked: (() -> Unit)? = null
    var onEnsureHandwritingModelReady: (() -> Unit)? = null
    var onDownloadHandwritingModel: (() -> Unit)? = null

    private var currentState: HandwritingState = HandwritingState.CHECKING
    private var isModelReady: Boolean = false
    private var modelGateMessage: String = AppStrings.text(context, "handwriting_checking")
    private val modelGatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gateButtonRect = RectF()
    private val padRect = RectF()
    private val buttonFaceRect = RectF()
    private val toolbarIconRect = RectF()
    private val modelGateCardRect = RectF()
    private var strokeBitmap: Bitmap? = null
    private var strokeCanvas: Canvas? = null
    private val modelGateTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var modelGateLayout: StaticLayout? = null
    private var modelGateLayoutWidth = 0
    private var modelGateTitle = AppStrings.text(context, "handwriting_title")
    private var modelGateActionLabel = ""

    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4.5f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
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
    private val backspaceHandler = Handler(Looper.getMainLooper())
    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (pressedButton?.id != 4) return
            onKeyAction?.invoke(-5) ?: onBackspaceClicked?.invoke()
            backspaceHandler.postDelayed(this, 55L)
        }
    }
    private data class StrokeMeta(
        val startX: Float,
        val startY: Float,
        var endX: Float,
        var endY: Float,
        var totalDistance: Float,
        val dotThresholdPx: Float
    ) {
        val isDot: Boolean get() = totalDistance < dotThresholdPx
    }
    private val strokeMetas = mutableListOf<StrokeMeta>()
    private var currentMeta: StrokeMeta? = null
    private var candidateOptions: List<String> = emptyList()
    private val candidateRects = mutableListOf<RectF>()
    private var pressedCandidateIndex = -1
    private var recognitionGeneration = 0L

    private val recognizeRunnable = Runnable { runHandwritingRecognition() }

    fun isRecognitionGenerationCurrent(generation: Long): Boolean =
        recognitionGeneration == generation

    fun invalidateRecognitionRequests() {
        recognitionGeneration += 1L
        handler.removeCallbacks(recognizeRunnable)
    }

    private fun advanceRecognitionGeneration() {
        recognitionGeneration += 1L
    }

    private fun rebuildModelGateLayout() {
        if (width <= 0) return
        val textWidth = (width - 60f * density).toInt().coerceAtLeast(1)
        if (modelGateLayout != null && modelGateLayoutWidth == textWidth) return
        modelGateTextPaint.set(textPaint)
        modelGateTextPaint.textAlign = Paint.Align.LEFT
        modelGateTextPaint.textSize = 12f * density
        modelGateLayout = StaticLayout.Builder
            .obtain(modelGateMessage, 0, modelGateMessage.length, modelGateTextPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        modelGateLayoutWidth = textWidth
    }

    private fun rebuildStrokeBitmap() {
        if (width <= 0 || height <= 0) return
        val old = strokeBitmap
        if (old == null || old.isRecycled || old.width != width || old.height != height) {
            old?.recycle()
            strokeBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            strokeCanvas = Canvas(strokeBitmap!!)
        } else {
            old.eraseColor(Color.TRANSPARENT)
        }
        strokePaint.color = theme.textColor
        if (!drawPath.isEmpty) strokeCanvas?.drawPath(drawPath, strokePaint)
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
        PadButton(AppStrings.text(context, "language_my"), 6, 0, 1.3f),
        PadButton(AppStrings.text(context, "handwriting_clear"), 2, 0, 1.2f),
        PadButton(AppStrings.text(context, "space"), 3, 0, 2.6f),
        PadButton("", 4, -5, 1.1f),
        PadButton("", 5, 10, 1.5f)
    )
    private var pressedButton: PadButton? = null
    private var padAreaBottom = 0f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Re-check/reattach the model-ready callback whenever the panel is attached.
        // The manager owns the ML Kit task; its success callback switches this view to READY.
        post { ensureHandwritingModelReady() }
    }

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
        rebuildStrokeBitmap()
        rebuildModelGateLayout()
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

        padRect.set(6f * density, 4f * density, width - 6f * density, padAreaBottom)
        btnPaint.color = theme.panelSurfaceColor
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

        strokeBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }

        if (candidateOptions.isNotEmpty()) {
            textPaint.color = theme.textColor
            textPaint.textSize = 15f * density
            var candidateIndex = 0
            while (candidateIndex < candidateOptions.size) {
                val rect = candidateRects.getOrNull(candidateIndex)
                if (rect != null) {
                    btnPaint.color = if (candidateIndex == pressedCandidateIndex) theme.keySpecialPressedColor else theme.keySpecialColor
                    canvas.drawRoundRect(rect, 6f * density, 6f * density, btnPaint)
                    val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                    canvas.drawText(candidateOptions[candidateIndex], rect.centerX(), baseline, textPaint)
                }
                candidateIndex++
            }
        }

        shadowPaint.color = theme.keyShadowColor
        textPaint.color = theme.textColor
        textPaint.textSize = 14f * density

        var buttonIndex = 0
        while (buttonIndex < bottomButtons.size) {
            val btn = bottomButtons[buttonIndex]
            val isPressed = btn === pressedButton
            canvas.drawRoundRect(btn.rect, 5f * density, 5f * density, shadowPaint)
            btnPaint.color = when {
                isPressed -> theme.keySpecialPressedColor
                btn.id == 3 -> theme.keyNormalColor
                else -> theme.keySpecialColor
            }
            buttonFaceRect.set(btn.rect.left, btn.rect.top, btn.rect.right, btn.rect.bottom - 1f * density)
            val face = buttonFaceRect
            val buttonRadius = if (btn.id == 1 || btn.id == 4) 6f * density else 5f * density
            canvas.drawRoundRect(face, buttonRadius, buttonRadius, btnPaint)
            if (theme.isGlass) {
                theme.keyBorderColor?.let { border ->
                    borderPaint.color = border
                    borderPaint.strokeWidth = 0.75f * density
                    canvas.drawRoundRect(face, 5f * density, 5f * density, borderPaint)
                }
            }

            if (btn.iconCode != 0) {
                toolbarIconRect.set(face.centerX() - 12f * density, face.centerY() - 12f * density,
                    face.centerX() + 12f * density, face.centerY() + 12f * density)
                KeyIconRenderer.drawKeyIcon(
                    canvas,
                    btn.iconCode,
                    toolbarIconRect,
                    if (btn.id == 1 || btn.id == 4) theme.iconColor else theme.textColor,
                    density
                )
            } else {
                val textY = face.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(btn.label, face.centerX(), textY, textPaint)
            }
            buttonIndex++
        }

        if (!isModelReady) {
            modelGatePaint.color = Color.rgb(10, 17, 29)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), modelGatePaint)

            modelGateCardRect.set(14f * density, 12f * density, width - 14f * density, height - 12f * density)
            val card = modelGateCardRect
            modelGatePaint.color = Color.rgb(23, 36, 54)
            canvas.drawRoundRect(card, 20f * density, 20f * density, modelGatePaint)
            borderPaint.color = Color.argb(150, 112, 164, 220)
            borderPaint.strokeWidth = 1f * density
            canvas.drawRoundRect(card, 20f * density, 20f * density, borderPaint)

            modelGatePaint.color = Color.rgb(43, 91, 145)
            canvas.drawCircle(card.centerX(), card.top + 42f * density, 23f * density, modelGatePaint)
            textPaint.color = Color.WHITE
            textPaint.textSize = 24f * density
            canvas.drawText("✍", card.centerX(), card.top + 50f * density, textPaint)

            textPaint.color = Color.rgb(239, 246, 255)
            textPaint.textSize = 16f * density
            canvas.drawText(modelGateTitle, card.centerX(), card.top + 82f * density, textPaint)

            textPaint.color = Color.rgb(177, 196, 220)
            textPaint.textSize = 12f * density
            val messageWidth = (card.width() - 32f * density).coerceAtLeast(1f * density)
            val messageLayout = modelGateLayout
            val messageTop = card.top + 105f * density
            canvas.save()
            // Keep both the checking status and model-required message inside the card.
            canvas.clipRect(card.left + 12f * density, messageTop, card.right - 12f * density, card.bottom - 48f * density)
            canvas.translate(card.centerX() - messageWidth / 2f, messageTop)
            messageLayout?.draw(canvas)
            canvas.restore()

            if (currentState == HandwritingState.DOWNLOADING) {
                // ML Kit RemoteModelManager exposes completion/failure, not byte progress.
                // Keep an animated indeterminate indicator visible instead of a frozen 0% bar.
                val barWidth = (card.width() - 52f * density).coerceAtLeast(1f * density)
                val barHeight = 5f * density
                val barLeft = card.centerX() - barWidth / 2f
                val barTop = messageTop + (messageLayout?.height ?: 0) + 10f * density
                val barRect = RectF(barLeft, barTop, barLeft + barWidth, barTop + barHeight)
                modelGatePaint.color = Color.argb(75, 190, 215, 245)
                canvas.drawRoundRect(barRect, barHeight, barHeight, modelGatePaint)
                val segmentWidth = barWidth * 0.34f
                val travel = (barWidth + segmentWidth).coerceAtLeast(1f)
                val phase = ((SystemClock.uptimeMillis() % 1200L).toFloat() / 1200f)
                val segmentLeft = barLeft - segmentWidth + travel * phase
                modelGatePaint.color = Color.rgb(112, 184, 255)
                canvas.save()
                canvas.clipRect(barRect)
                canvas.drawRoundRect(
                    RectF(segmentLeft, barTop, segmentLeft + segmentWidth, barTop + barHeight),
                    barHeight, barHeight, modelGatePaint
                )
                canvas.restore()
                postInvalidateDelayed(32L)
            }

            val buttonTop = (card.bottom - 56f * density).coerceAtLeast(
                messageTop + (messageLayout?.height ?: 0) + 10f * density
            )
            val buttonWidth = (width - 64f * density).coerceAtLeast(120f * density)
            gateButtonRect.set(
                card.centerX() - buttonWidth / 2f,
                buttonTop,
                card.centerX() + buttonWidth / 2f,
                buttonTop + 40f * density
            )
            modelGatePaint.color = when (currentState) {
                HandwritingState.DOWNLOADING, HandwritingState.CHECKING -> Color.rgb(53, 75, 101)
                else -> Color.rgb(48, 112, 190)
            }
            canvas.drawRoundRect(gateButtonRect, 13f * density, 13f * density, modelGatePaint)
            textPaint.color = Color.WHITE
            textPaint.textSize = 13f * density
            canvas.drawText(modelGateActionLabel, gateButtonRect.centerX(), gateButtonRect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
        }
    }

    fun refreshUiLanguage() {
        bottomButtons.firstOrNull { it.id == 2 }?.label = AppStrings.text(context, "handwriting_clear")
        bottomButtons.firstOrNull { it.id == 3 }?.label = AppStrings.text(context, "space")
        statusHint = AppStrings.text(context, "handwriting_draw_hint")
        updateHandwritingState(currentState)
        invalidate()
    }

    fun ensureHandwritingModelReady() {
        if (isModelReady || currentState == HandwritingState.DOWNLOADING) return
        updateHandwritingState(HandwritingState.CHECKING)
        onEnsureHandwritingModelReady?.invoke()
    }

    private fun updateHandwritingState(state: HandwritingState, errorMessage: String? = null) {
        currentState = state
        isModelReady = state == HandwritingState.READY
        modelGateMessage = when (state) {
            HandwritingState.CHECKING -> AppStrings.text(context, "handwriting_checking")
            HandwritingState.NEEDS_DOWNLOAD -> AppStrings.text(context, if (isMyanmarMode) "handwriting_need_model_my" else "handwriting_need_model_en")
            HandwritingState.DOWNLOADING -> AppStrings.text(context, "handwriting_downloading_status")
            HandwritingState.ERROR -> AppStrings.text(context, errorMessage ?: "handwriting_error")
            HandwritingState.READY -> AppStrings.text(context, if (isMyanmarMode) "handwriting_ready_my_status" else "handwriting_ready_en_status")
        }
        modelGateActionLabel = when (state) {
            HandwritingState.NEEDS_DOWNLOAD -> AppStrings.text(context, "handwriting_download_button")
            HandwritingState.DOWNLOADING -> AppStrings.text(context, "handwriting_downloading_button")
            HandwritingState.CHECKING -> AppStrings.text(context, "handwriting_checking_button")
            HandwritingState.ERROR -> AppStrings.text(context, "handwriting_try_again")
            HandwritingState.READY -> ""
        }
        modelGateTitle = AppStrings.text(context, "handwriting_title")
        modelGateLayout = null
        modelGateLayoutWidth = 0
        rebuildModelGateLayout()
        if (state == HandwritingState.READY) statusHint = modelGateMessage
        invalidate()
    }

    fun setModelGateState(ready: Boolean, message: String) {
        val state = when {
            ready -> HandwritingState.READY
            message.startsWith("DOWNLOAD_REQUIRED:") -> HandwritingState.NEEDS_DOWNLOAD
            message.startsWith("DOWNLOADING:") -> HandwritingState.DOWNLOADING
            message.startsWith("ERROR:") -> HandwritingState.ERROR
            else -> HandwritingState.CHECKING
        }
        val statusKey = when {
            message.startsWith("ERROR:") -> message.removePrefix("ERROR:")
            message == "HW_READY_MY" -> "handwriting_ready_my_status"
            message == "HW_READY_EN" -> "handwriting_ready_en_status"
            else -> null
        }
        val displayMessage = when {
            statusKey != null -> AppStrings.text(context, statusKey)
            message == "HW_CHECKING" -> AppStrings.text(context, "handwriting_checking")
            message.startsWith("DOWNLOAD_REQUIRED:") || message.startsWith("DOWNLOADING:") -> ""
            else -> message
        }
        updateHandwritingState(state, displayMessage)
    }

    override fun applyTheme(theme: KeyboardTheme) {
        this.theme = theme
        backgroundShader = null
        setBackgroundColor(theme.bgColor)
        rebuildStrokeBitmap()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isModelReady) {
            if (event.actionMasked == MotionEvent.ACTION_UP && gateButtonRect.contains(event.x, event.y)) {
                when (currentState) {
                    HandwritingState.NEEDS_DOWNLOAD -> {
                        // Show activity immediately; ML Kit does not expose byte-level progress.
                        updateHandwritingState(HandwritingState.DOWNLOADING)
                        onDownloadHandwritingModel?.invoke()
                    }
                    HandwritingState.ERROR -> ensureHandwritingModelReady()
                    else -> Unit
                }
            }
            return true
        }
        val x = event.x
        val y = event.y
        val t = System.currentTimeMillis()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val candidateIndex = candidateRects.indexOfFirst { it.contains(x, y) }
                if (candidateIndex >= 0) {
                    pressedCandidateIndex = candidateIndex
                    invalidate()
                    return true
                }
                val hitBtn = bottomButtons.find { it.rect.contains(x, y) }
                if (hitBtn != null) {
                    backspaceHandler.removeCallbacks(backspaceRepeatRunnable)
                    pressedButton = hitBtn
                    if (hitBtn.id == 4) {
                        commitCurrentCandidateOnce()
                        clearCanvas()
                        FeedbackManager.performKeyFeedback(context, this, -5)
                        onKeyAction?.invoke(-5) ?: onBackspaceClicked?.invoke()
                        backspaceHandler.postDelayed(backspaceRepeatRunnable, 400L)
                    }
                    invalidate()
                    return true
                }
                if (y <= padAreaBottom) {
                    advanceRecognitionGeneration()
                    if (strokeMetas.isEmpty() && currentComposingCandidate.isNotEmpty()) {
                        commitCurrentCandidate()
                    }
                    handler.removeCallbacks(recognizeRunnable)
                    candidateOptions = emptyList()
                    candidateRects.clear()
                    currentMeta = StrokeMeta(x, y, x, y, 0f, 12f * density)
                    FeedbackManager.performKeyFeedback(context, this, 0)
                    drawPath.moveTo(x, y)
                    strokeBuilder = Ink.Stroke.builder().apply {
                        addPoint(Ink.Point.create(x, y, t))
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedButton == null && pressedCandidateIndex < 0 && strokeBuilder != null && y <= padAreaBottom) {
                    currentMeta?.let { meta ->
                        val previousX = meta.endX
                        val previousY = meta.endY
                        meta.totalDistance += hypot(x - previousX, y - previousY)
                        strokePaint.color = theme.textColor
                        strokeCanvas?.drawLine(previousX, previousY, x, y, strokePaint)
                        meta.endX = x
                        meta.endY = y
                    }
                    drawPath.lineTo(x, y)
                    strokeBuilder?.addPoint(Ink.Point.create(x, y, t))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                backspaceHandler.removeCallbacks(backspaceRepeatRunnable)
                if (pressedCandidateIndex >= 0) {
                    val index = pressedCandidateIndex
                    pressedCandidateIndex = -1
                    val candidate = candidateOptions.getOrNull(index)
                    if (event.actionMasked == MotionEvent.ACTION_UP && candidate != null &&
                        candidateRects.getOrNull(index)?.contains(x, y) == true
                    ) {
                        commitCandidateOnce(candidate)
                        clearCanvas()
                    }
                    invalidate()
                    return true
                }
                val btn = pressedButton
                if (btn != null) {
                    if (event.actionMasked == MotionEvent.ACTION_UP && btn.rect.contains(x, y)) {
                        when (btn.id) {
                            1 -> { commitCurrentCandidate(); clearCanvas(); onKeyAction?.invoke(-106) ?: onSwitchToKeyboard?.invoke() }
                            2 -> { FeedbackManager.performKeyFeedback(context, this, 0); onClearButtonClicked() }
                            3 -> { commitCurrentCandidate(); clearCanvas(); onKeyAction?.invoke(32) ?: onSpaceClicked?.invoke() }
                            4 -> Unit // Backspace was handled immediately on ACTION_DOWN and while held.
                            5 -> { commitCurrentCandidate(); clearCanvas(); onKeyAction?.invoke(10) ?: onEnterClicked?.invoke() }
                            6 -> { FeedbackManager.performKeyFeedback(context, this, -101); onToggleLanguage?.invoke() }
                        }
                    }
                    pressedButton = null
                    invalidate()
                    return true
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val meta = currentMeta
                    val sb = strokeBuilder
                    if (meta != null && sb != null) {
                        if (meta.isDot) {
                            val radius = 3.5f * density
                            drawPath.addCircle(meta.startX, meta.startY, radius, Path.Direction.CW)
                            dotPaint.color = theme.textColor
                            strokeCanvas?.drawCircle(meta.startX, meta.startY, radius, dotPaint)
                            sb.addPoint(Ink.Point.create(meta.startX + radius, meta.startY, t + 1))
                            sb.addPoint(Ink.Point.create(meta.startX, meta.startY + radius, t + 2))
                            sb.addPoint(Ink.Point.create(meta.startX - radius, meta.startY, t + 3))
                            sb.addPoint(Ink.Point.create(meta.startX, meta.startY - radius, t + 4))
                        }
                        inkBuilder.addStroke(sb.build())
                        strokeMetas.add(meta)
                    }
                    strokeBuilder = null
                    currentMeta = null
                    scheduleRecognition()
                } else {
                    strokeBuilder = null
                    currentMeta = null
                }
                invalidate()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        invalidateRecognitionRequests()
        backspaceHandler.removeCallbacksAndMessages(null)
        pressedButton = null
        super.onDetachedFromWindow()
    }

    private fun scheduleRecognition() {
        handler.removeCallbacks(recognizeRunnable)
        val delay = if (strokeMetas.all { it.isDot } && strokeMetas.size == 1) 420L else 320L
        handler.postDelayed(recognizeRunnable, delay)
    }

    private fun checkDotPunctuationCandidates(): List<String>? {
        if (strokeMetas.isEmpty() || strokeMetas.any { !it.isDot }) return null
        if (strokeMetas.size == 2) {
            val first = strokeMetas[0]
            val second = strokeMetas[1]
            val dx = abs(first.startX - second.startX)
            val dy = abs(first.startY - second.startY)
            if (dy > 8f * density && dy < 95f * density && dx < 45f * density) {
                return listOf("း", "။", "၊", ":")
            }
        } else if (strokeMetas.size == 1) {
            return if (isMyanmarMode) listOf("့", "။", "၊", ".") else listOf(".", ",", ":")
        }
        return null
    }

    fun showCandidates(items: List<String>, generation: Long? = null) {
        if (generation != null && !isRecognitionGenerationCurrent(generation)) return
        if (items.isEmpty()) {
            if (currentComposingCandidate.isNotEmpty()) {
                currentComposingCandidate = ""
                onPartialPreview?.invoke("")
            }
            candidateOptions = emptyList()
            candidateRects.clear()
            invalidate()
            return
        }
        val visibleCandidates = items.take(3)
        updateCandidateButtons(visibleCandidates)
        currentComposingCandidate = visibleCandidates.first()
        onPartialPreview?.invoke(currentComposingCandidate)
        invalidate()
    }

    private fun onClearButtonClicked() {
        if (currentComposingCandidate.isNotEmpty()) {
            currentComposingCandidate = ""
            onPartialPreview?.invoke("")
        }
        clearCanvas()
    }

    private fun commitCurrentCandidate() {
        commitCurrentCandidateOnce()
    }

    /**
     * Clears the composing preview before committing its text. This prevents
     * InputConnection.finishComposingText() and commitText() from inserting the
     * same handwriting candidate twice when a panel is closed or a key is pressed.
     */
    fun commitCurrentCandidateOnce(): Boolean {
        val candidate = currentComposingCandidate
        if (candidate.isEmpty()) return false
        commitCandidateOnce(candidate)
        return true
    }

    private fun commitCandidateOnce(candidate: String) {
        if (candidate.isEmpty()) return
        advanceRecognitionGeneration()
        currentComposingCandidate = ""
        onTextCommitted?.invoke(candidate)
    }

    /** Clears the view-side candidate after an external InputConnection finalization. */
    fun markCurrentCandidateCommitted() {
        currentComposingCandidate = ""
    }

    private fun updateCandidateButtons(items: List<String>) {
        candidateOptions = items
        candidateRects.clear()
        val gap = 5f * density
        val height = 32f * density
        val top = 8f * density
        val count = items.size
        val itemWidth = ((width - 24f * density - gap * (count - 1)) / count).coerceAtLeast(36f * density)
        var left = (width - (itemWidth * count + gap * (count - 1))) / 2f
        items.forEach {
            candidateRects.add(RectF(left, top, left + itemWidth, top + height))
            left += itemWidth + gap
        }
    }

    private fun runHandwritingRecognition() {
        val requestGeneration = recognitionGeneration
        try {
            val dots = checkDotPunctuationCandidates()
            if (dots != null) {
                updateCandidateButtons(dots)
                invalidate()
                return
            }
            candidateOptions = emptyList()
            candidateRects.clear()
            val ink = inkBuilder.build()
            if (ink.strokes.isNotEmpty()) {
                // Preserve this generation until the asynchronous ML Kit callback returns.
                onInkRecognized?.invoke(ink, requestGeneration)
                resetCanvasContents()
            }
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("ML Kit Handwriting recognition error", error)
        }
    }

    fun clearCanvas() {
        invalidateRecognitionRequests()
        if (currentComposingCandidate.isNotEmpty()) {
            currentComposingCandidate = ""
            onPartialPreview?.invoke("")
        }
        resetCanvasContents()
    }

    private fun resetCanvasContents() {
        drawPath.reset()
        strokeBitmap?.eraseColor(Color.TRANSPARENT)
        inkBuilder = Ink.builder()
        strokeBuilder = null
        currentMeta = null
        strokeMetas.clear()
        candidateOptions = emptyList()
        candidateRects.clear()
        pressedCandidateIndex = -1
        invalidate()
    }
}
