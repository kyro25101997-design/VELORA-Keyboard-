package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.diagnostic.ErrorDiagnostic
import com.velora.keyboard.theme.KeyboardTheme
import kotlin.math.min

/**
 * Canvas-rendered 46dp candidate/toolbar bar.
 *
 * Drawing and hit-testing share the same calculated bounds, avoiding nested
 * child layouts and keeping the touch targets aligned with their visuals.
 */
class CandidateBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onCandidateSelected: ((String) -> Unit)? = null
    var onToolbarAction: ((Int) -> Unit)? = null // -104=Clipboard, -102=Handwriting, -105=Voice, -100=Theme

    private val density = resources.displayMetrics.density
    private val barHeightPx = 46f * density
    private val toolbarCodes = intArrayOf(-104, -102, -105, -100)

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isSubpixelText = true
    }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x267A9BFF }
    private val tempIconRect = RectF()
    private val tempHighlightRect = RectF()
    private val buttonBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }

    private val toolbarBounds = ArrayList<RectF>(4)
    private val suggestionBounds = ArrayList<RectF>(3)
    private val backButtonBounds = RectF()
    private val dividerBounds = ArrayList<RectF>(2)

    private var currentTheme = KeyboardTheme.IOS_LIGHT
    private var isToolbarVisible = true
    private var isToolbarForced = false
    private var currentWords: List<String> = emptyList()
    private var lastReportedMode = ""
    private var pressedTarget = -1
    private var pressedIsToolbar = false

    init {
        isClickable = true
        contentDescription = "Candidate suggestions and keyboard toolbar"
        applyTheme(KeyboardTheme.IOS_LIGHT)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
        val desiredHeight = barHeightPx.toInt()
        val measuredHeight = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            MeasureSpec.AT_MOST -> min(desiredHeight, MeasureSpec.getSize(heightMeasureSpec))
            else -> desiredHeight
        }
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    fun showToolbar() {
        isToolbarForced = true
        isToolbarVisible = true
        ErrorDiagnostic.recordEvent(context, "CANDIDATE_MODE toolbar")
        invalidate()
    }

    fun showSuggestions(
        words: List<String>,
        hasActiveTyping: Boolean,
        forceSuggestions: Boolean = false
    ) {
        currentWords = words.take(3).map { it.toString() }

        // A real text edit returns to Suggestions mode. Background OTP/clipboard
        // refreshes must not override a toolbar that the user explicitly opened.
        if (forceSuggestions) isToolbarForced = false

        isToolbarVisible = !hasActiveTyping || isToolbarForced
        val mode = if (isToolbarVisible) "TOOLBAR" else "SUGGESTIONS"
        ErrorDiagnostic.recordEvent(context, "CANDIDATE_MODE mode=$mode typing=$hasActiveTyping forced=$isToolbarForced slots=${currentWords.count { it.isNotBlank() }}")
        invalidate()
    }

    fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        // A theme switch must never leave this bar faded or hidden.
        visibility = View.VISIBLE
        alpha = 1f
        isEnabled = true
        backgroundPaint.color = theme.bgColor
        dividerPaint.color = when (theme) {
            KeyboardTheme.IOS_LIGHT -> Color.parseColor("#C5CBD6")
            KeyboardTheme.IOS_DARK -> Color.parseColor("#384358")
            KeyboardTheme.LIQUID_GLASS -> 0x59FFFFFF
        }
        textPaint.color = theme.textColor
        textPaint.alpha = 255
        iconPaint.color = theme.textColor
        iconPaint.alpha = 255
        buttonBorderPaint.color = theme.keyBorderColor
        buttonBorderPaint.alpha = 255
        requestLayout()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Reset render state on every frame so a previous icon/theme draw cannot
        // leak a transparent alpha into the next toolbar or suggestion frame.
        textPaint.color = currentTheme.textColor
        textPaint.alpha = 255
        iconPaint.color = currentTheme.textColor
        iconPaint.alpha = 255
        buttonBorderPaint.color = currentTheme.keyBorderColor
        buttonBorderPaint.alpha = 255
        canvas.drawColor(currentTheme.bgColor)
        if (width <= 0 || height <= 0) {
            reportUiIssue("invalidBounds=${width}x$height")
            return
        }

        if (isToolbarVisible) {
            drawToolbar(canvas)
        } else {
            drawSuggestions(canvas)
        }
        validateRenderedUi()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) reportUiIssue("invalidBounds=${w}x$h")
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != View.VISIBLE) {
            reportUiIssue("viewVisibility=$visibility")
        }
    }

    private fun reportUiIssue(details: String) {
        val mode = if (isToolbarVisible) "TOOLBAR" else "SUGGESTIONS"
        ErrorDiagnostic.recordUiHealth(context, "CandidateBar", "mode=$mode size=${width}x$height $details")
    }

    private fun validateRenderedUi() {
        val mode = if (isToolbarVisible) "TOOLBAR" else "SUGGESTIONS"
        val issues = mutableListOf<String>()
        if (isToolbarVisible) {
            if (toolbarBounds.size != toolbarCodes.size) issues += "toolbarBounds=${toolbarBounds.size}/${toolbarCodes.size}"
            if (toolbarBounds.any { it.left < 0f || it.right > width || it.top < 0f || it.bottom > height }) {
                issues += "toolbarHitBoundsOutsideView"
            }
        } else {
            if (suggestionBounds.size != 3 || backButtonBounds.isEmpty) {
                issues += "suggestionBounds=${suggestionBounds.size}/3 backButtonEmpty=${backButtonBounds.isEmpty}"
            }
            if (suggestionBounds.any { it.left < 0f || it.right > width || it.top < 0f || it.bottom > height }) {
                issues += "suggestionHitBoundsOutsideView"
            }
            if (!backButtonBounds.isEmpty && (backButtonBounds.left < 0f || backButtonBounds.right > width ||
                    backButtonBounds.top < 0f || backButtonBounds.bottom > height)) {
                issues += "backButtonOutsideView"
            }
        }
        val signature = "$mode|${width}x$height|${issues.joinToString(";")}"
        if (signature != lastReportedMode) {
            lastReportedMode = signature
            if (issues.isEmpty()) ErrorDiagnostic.recordUiHealthy(context, "CandidateBar", "mode=$mode size=${width}x$height")
            else ErrorDiagnostic.recordUiHealth(context, "CandidateBar", "mode=$mode size=${width}x$height ${issues.joinToString(";")}")
        }
    }

    private fun drawToolbar(canvas: Canvas) {
        toolbarBounds.clear()
        if (width <= 0 || height <= 0) return
        val horizontalPadding = min(8f * density, width * 0.05f)
        val availableWidth = (width - horizontalPadding * 2f).coerceAtLeast(0f)
        val itemWidth = availableWidth / toolbarCodes.size
        val iconHalf = min(12f * density, height * 0.32f)

        for (i in toolbarCodes.indices) {
            val code = toolbarCodes[i]
            val left = horizontalPadding + itemWidth * i
            val rect = RectF(left, 0f, (left + itemWidth).coerceAtMost(width.toFloat()), height.toFloat())
            toolbarBounds.add(rect)
            tempIconRect.set(
                rect.centerX() - iconHalf,
                rect.centerY() - iconHalf,
                rect.centerX() + iconHalf,
                rect.centerY() + iconHalf
            )
            if (KeyIconRenderer.hasVectorIcon(code)) {
                KeyIconRenderer.drawKeyIcon(canvas, code, tempIconRect, currentTheme.textColor, density)
            } else {
                val fallback = when (code) {
                    -104 -> "📋"
                    -102 -> "✍"
                    -105 -> "🎙"
                    -100 -> "🌓"
                    else -> "•"
                }
                drawCenteredText(canvas, fallback, rect)
            }
            if (pressedIsToolbar && pressedTarget == i) {
                tempHighlightRect.set(rect)
                canvas.drawRoundRect(tempHighlightRect, 8f * density, 8f * density, pressedPaint)
            }
        }
    }

    private fun drawSuggestions(canvas: Canvas) {
        suggestionBounds.clear()
        dividerBounds.clear()

        val leftInset = min(6f * density, width * 0.02f)
        val rightInset = min(6f * density, width * 0.02f)
        val backWidth = min(52f * density, (width - leftInset - rightInset).coerceAtLeast(0f) * 0.28f)
        val contentLeft = (leftInset + backWidth).coerceAtMost(width.toFloat())
        val contentWidth = (width - contentLeft - rightInset).coerceAtLeast(0f)
        val slotWidth = contentWidth / 3f
        val backLeft = leftInset.coerceAtMost(width.toFloat())
        val backRight = (backLeft + min(42f * density, backWidth)).coerceAtMost(width.toFloat())
        val backTop = ((height - 32f * density) / 2f).coerceAtLeast(0f)
        val backBottom = ((height + 32f * density) / 2f).coerceAtMost(height.toFloat())

        backButtonBounds.set(backLeft, backTop, backRight, backBottom)
        drawBackButton(canvas)

        for (i in 0 until 3) {
            val left = contentLeft + slotWidth * i
            val rect = RectF(left.coerceAtMost(width.toFloat()), 0f, (left + slotWidth).coerceAtMost(width.toFloat()), height.toFloat())
            suggestionBounds.add(rect)

            if (i > 0) {
                val dividerX = left
                val divider = RectF(
                    dividerX,
                    height / 2f - 10f * density,
                    dividerX + density,
                    height / 2f + 10f * density
                )
                dividerBounds.add(divider)
                canvas.drawRect(divider, dividerPaint)
            }

            val word = currentWords.getOrNull(i).orEmpty()
            if (word.isNotEmpty()) drawCenteredText(canvas, word, rect)
            if (!pressedIsToolbar && pressedTarget == i + 1) canvas.drawRoundRect(rect, 6f * density, 6f * density, pressedPaint)
        }
    }

    private fun drawBackButton(canvas: Canvas) {
        val radius = 8f * density
        if (currentTheme.isGlass) {
            buttonPaint.shader = LinearGradient(
                backButtonBounds.left,
                backButtonBounds.top,
                backButtonBounds.left,
                backButtonBounds.bottom,
                intArrayOf(0x4DFFFFFF, 0x1AFFFFFF),
                null,
                Shader.TileMode.CLAMP
            )
        } else {
            buttonPaint.shader = null
            buttonPaint.color = currentTheme.keySpecialColor
        }
        canvas.drawRoundRect(backButtonBounds, radius, radius, buttonPaint)
        buttonPaint.shader = null
        buttonBorderPaint.color = currentTheme.keyBorderColor
        if (currentTheme.isGlass || currentTheme.keyBorderColor != Color.TRANSPARENT) {
            canvas.drawRoundRect(backButtonBounds, radius, radius, buttonBorderPaint)
        }
        tempIconRect.set(
            backButtonBounds.centerX() - 10f * density,
            backButtonBounds.centerY() - 10f * density,
            backButtonBounds.centerX() + 10f * density,
            backButtonBounds.centerY() + 10f * density
        )
        if (KeyIconRenderer.hasVectorIcon(-107)) {
            KeyIconRenderer.drawKeyIcon(canvas, -107, tempIconRect, currentTheme.textColor, density)
        } else {
            drawCenteredText(canvas, "‹", backButtonBounds)
        }
        if (!pressedIsToolbar && pressedTarget == 0) {
            canvas.drawRoundRect(backButtonBounds, radius, radius, pressedPaint)
        }
    }

    private fun drawCenteredText(canvas: Canvas, value: String, bounds: RectF) {
        val available = (bounds.width() - 12f * density).coerceAtLeast(1f)
        val baseSize = 15f * density
        textPaint.color = currentTheme.textColor
        textPaint.alpha = 255
        textPaint.style = Paint.Style.FILL
        textPaint.textSize = baseSize
        val measured = textPaint.measureText(value)
        if (measured > available) {
            textPaint.textSize = (baseSize * available / measured).coerceAtLeast(10f * density)
        }
        canvas.save()
        canvas.clipRect(bounds)
        val baseline = bounds.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(value, bounds.centerX(), baseline, textPaint)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedIsToolbar = isToolbarVisible
                pressedTarget = findTarget(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val target = findTarget(event.x, event.y)
                if (target != pressedTarget) { pressedTarget = -1; invalidate() }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val target = findTarget(event.x, event.y)
                if (target >= 0 && target == pressedTarget && pressedIsToolbar == isToolbarVisible) {
                    KeyFeedbackManager.performFeedback(this, 32)
                    if (isToolbarVisible) {
                        toolbarCodes.getOrNull(target)?.let { onToolbarAction?.invoke(it) }
                    } else if (target == 0) {
                        showToolbar()
                    } else {
                        currentWords.getOrNull(target - 1)
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { onCandidateSelected?.invoke(it) }
                    }
                }
                pressedTarget = -1
                pressedIsToolbar = false
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedTarget = -1
                pressedIsToolbar = false
                invalidate()
                return true
            }
        }
        return true
    }

    private fun findTarget(x: Float, y: Float): Int {
        if (isToolbarVisible) {
            toolbarBounds.forEachIndexed { index, rect ->
                if (rect.contains(x, y)) return index
            }
            return -1
        }
        if (backButtonBounds.contains(x, y)) return 0
        suggestionBounds.forEachIndexed { index, rect ->
            if (rect.contains(x, y)) return index + 1
        }
        return -1
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
