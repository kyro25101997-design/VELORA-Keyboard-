package com.velora.keyboard.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.velora.keyboard.feedback.KeyFeedbackManager
import com.velora.keyboard.diagnostic.ErrorDiagnostic
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.theme.KeyboardTheme
import kotlin.math.abs
import kotlin.math.min

enum class ShiftState { OFF, SHIFTED, CAPS_LOCKED }

class IosKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onThemeChanged: ((KeyboardTheme) -> Unit)? = null
    var onToolbarAction: ((Int) -> Unit)? = null // -104 Clipboard, -102 Handwriting, -108 Pali Conjuncts, -100 Theme
    var onCandidateSelected: ((String) -> Unit)? = null

    var theme: KeyboardTheme = KeyboardTheme.IOS_LIGHT
        set(value) {
            field = value
            pressedShaderCache.clear()
            cachedGlassShader = if (height > 0 && value.bgColor != value.bgGradientEndColor) {
                LinearGradient(0f, 0f, 0f, height.toFloat(), value.bgColor, value.bgGradientEndColor, Shader.TileMode.CLAMP)
            } else null
            invalidateStaticLayer()
            invalidateTopBarLayer()
            pressedKey?.let(::preparePressedKeyShaders)
            previewKey?.let(::preparePreviewBubble)
            activePopupKey?.let(::calculatePopupBounds)
            onThemeChanged?.invoke(value)
            invalidate()
        }

    fun applyTheme(value: KeyboardTheme) { theme = value }

    var heightScale: Float = 1.1f
        set(value) {
            field = value
            invalidateStaticLayer(rebuildNow = false)
            requestLayout()
            invalidate()
        }

    private var currentLoadedLayoutId: String = "my_mm_ios"

    var layoutSpec: KeyboardLayoutSpec? = null
        set(value) {
            field = value
            currentLoadedLayoutId = value?.id ?: currentLoadedLayoutId
            pressedKey = null
            activePopupKey = null
            previewKey = null
            pressedTextPlacement = null
            previewTextPlacement = null
            popupTextPlacements.clear()
            // Rebuild row/key geometry and all display-label metrics synchronously.
            // This prevents a blank hardware-layer frame while requestLayout is pending.
            computeBounds(width.toFloat(), height.toFloat())
            invalidateStaticLayer(rebuildNow = true)
            requestLayout()
            invalidate()
        }

    var shiftState: ShiftState = ShiftState.OFF
        set(value) {
            if (field != value) {
                field = value
                computeBounds(width.toFloat(), height.toFloat())
                pressedKey?.let(::preparePressedKeyShaders)
                pressedKey?.let(::preparePressedKeyTextPlacement)
                previewKey?.let(::preparePreviewBubble)
                activePopupKey?.let(::calculatePopupBounds)
                invalidateStaticLayer()
                invalidate()
            }
        }

    val isShifted: Boolean get() = shiftState != ShiftState.OFF
    val isCapsLock: Boolean get() = shiftState == ShiftState.CAPS_LOCKED

    fun syncShiftedState(shifted: Boolean) {
        if (shiftState == ShiftState.CAPS_LOCKED && !shifted) return
        shiftState = if (shifted) ShiftState.SHIFTED else ShiftState.OFF
    }

    private fun resetShiftAfterKeyPress() {
        if (shiftState == ShiftState.SHIFTED) shiftState = ShiftState.OFF
    }

    var showKeyHints: Boolean = false
        set(value) {
            field = value
            invalidateStaticLayer()
            invalidate()
        }

    var onKeyTriggered: ((KeySpec, Boolean) -> Unit)? = null
    var onShiftTapped: (() -> Unit)? = null
    var onPopupCommitted: ((String) -> Unit)? = null
    var onCursorMove: ((Int) -> Unit)? = null
    var onBackspaceRepeat: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val isLandscape: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val topBarHeight: Float
        get() = (if (isLandscape) 34f else 46f) * density
    private val cornerRadius = 5.5f * density
    private val shadowOffset = 1f * density
    private val hGap: Float
        get() = 5f * density
    private val vGap: Float
        get() = (if (isLandscape) 4.5f else 8f) * density

    // Integrated top bar state. The same geometry is used for drawing and hit testing.
    private var isToolbarVisible = true
    private var isToolbarForced = false
    private var imeActionType: Int = android.view.inputmethod.EditorInfo.IME_ACTION_NONE
    private var isMyanmarLayout: Boolean = true
    private var currentWords: List<String> = emptyList()
    private val toolCodes = intArrayOf(-104, -102, -108, -100)
    private val topBarIconRect = RectF()
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f * density
    }
    private var topBarPressedTarget = -1
    private var topBarPressedToolbar = true

    private var cachedGlassShader: LinearGradient? = null
    private var pressedKeyShaderKey: KeySpec? = null
    private var pressedKeyShaderTheme: KeyboardTheme? = null
    private var pressedKeyShaderTop = Float.NaN
    private var pressedKeyShaderBottom = Float.NaN
    private var pressedKeyShaderFillTop = 0
    private var pressedKeyShaderFillBottom = 0
    private var pressedKeyShaderBorderTop = 0
    private var pressedFillShader: LinearGradient? = null
    private var pressedGlossShader: LinearGradient? = null
    private var pressedBorderShader: LinearGradient? = null
    private data class PressedShaderBundle(
        val theme: KeyboardTheme,
        val top: Float,
        val bottom: Float,
        val fillTop: Int,
        val fillBottom: Int,
        val borderTop: Int,
        val fill: LinearGradient,
        val gloss: LinearGradient,
        val border: LinearGradient
    )
    private val pressedShaderCache = java.util.IdentityHashMap<KeySpec, PressedShaderBundle>(48)
    private var popupShaderTheme: KeyboardTheme? = null
    private var popupShaderTop = Float.NaN
    private var popupShaderBottom = Float.NaN
    private var popupFillShader: LinearGradient? = null
    private var popupBorderShader: LinearGradient? = null
    private var staticLayerBitmap: Bitmap? = null
    private var staticLayerCanvas: Canvas? = null
    private var topBarLayerBitmap: Bitmap? = null
    private var topBarLayerCanvas: Canvas? = null
    private var isTopBarLayerDirty = true
    private var rowHitTops = FloatArray(0)
    private var rowHitBottoms = FloatArray(0)
    private var isStaticLayerDirty = true
    private var staticLayerValid = false
    private val cachedTextWidths = HashMap<String, FloatArray>(96)
    private val cachedTextBounds = HashMap<String, Array<Rect>>(96)
    private data class TextPlacement(
        val displayText: String,
        val baseTextSize: Float,
        val scaleFactor: Float,
        val drawX: Float,
        val drawY: Float
    )
    private data class CachedKeyMetrics(
        val displayText: String,
        val scaledTextSize: Float,
        val drawX: Float,
        val drawY: Float,
        val hintDisplayText: String?,
        val hintX: Float,
        val hintY: Float,
        val placement: TextPlacement?
    )
    private val cachedKeyMetrics = java.util.IdentityHashMap<KeySpec, CachedKeyMetrics>()
    private var previewTextPlacement: TextPlacement? = null
    private var pressedTextPlacement: TextPlacement? = null
    private val popupTextPlacements = mutableListOf<TextPlacement>()
    private val pressedTextRect = RectF()

    private fun invalidateStaticLayer(rebuildNow: Boolean = true) {
        // Keep the last complete bitmap alive until its replacement is ready.
        // onDraw() will synchronously rebuild or draw the keyboard directly.
        isStaticLayerDirty = true
        staticLayerValid = false
        if (rebuildNow && width > 0 && height > 0) rebuildStaticLayer()
    }

    private fun rebuildStaticLayer() {
        val rows = layoutSpec?.rows ?: return
        if (width <= 0 || height <= 0) return
        var replacement: Bitmap? = null
        try {
            replacement = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val replacementCanvas = Canvas(replacement)
            cachedTextWidths.clear()
            cachedTextBounds.clear()
            cacheTextMetrics(rows)
            cacheKeyMetrics(rows)
            drawStaticKeyboardLayer(replacementCanvas, rows)

            // Publish the complete replacement first; only then release the old bitmap.
            val previous = staticLayerBitmap
            staticLayerBitmap = replacement
            staticLayerCanvas = replacementCanvas
            replacement = null
            isStaticLayerDirty = false
            staticLayerValid = true
            if (previous != null && previous !== staticLayerBitmap && !previous.isRecycled) {
                previous.recycle()
            }
        } catch (_: OutOfMemoryError) {
            replacement?.takeIf { !it.isRecycled }?.recycle()
            isStaticLayerDirty = true
            staticLayerValid = false
        } catch (_: RuntimeException) {
            replacement?.takeIf { !it.isRecycled }?.recycle()
            isStaticLayerDirty = true
            staticLayerValid = false
        }
    }

    private fun cacheTextMetrics(rows: List<List<KeySpec>>) {
        fun add(rawText: String) {
            val display = formatMyanmarDisplayText(rawText)
            if (cachedTextWidths.containsKey(display)) return
            val widths = FloatArray(5)
            val bounds = Array(5) { Rect() }
            val sizes = floatArrayOf(14f, 17f, 18f, 21f, 28f)
            textPaint.typeface = keyTypeface
            for (i in sizes.indices) {
                textPaint.textSize = sizes[i] * density
                widths[i] = textPaint.measureText(display)
                textPaint.getTextBounds(display, 0, display.length, bounds[i])
                if (rawText == "\u103B" || rawText == "\u103C") {
                    val verticalPadding = (2f * density).toInt().coerceAtLeast(1)
                    bounds[i].inset(0, -verticalPadding)
                }
            }
            cachedTextWidths[display] = widths
            cachedTextBounds[display] = bounds
        }
        for (row in rows) for (key in row) {
            if (!isShifted || !key.hideWhenShifted) {
                add(getDisplayLabel(key))
                key.shift?.let(::add)
                key.popup.forEach(::add)
            }
        }
    }

    private fun cacheKeyMetrics(rows: List<List<KeySpec>>) {
        cachedKeyMetrics.clear()
        for (row in rows) for (key in row) {
            if (isShifted && key.hideWhenShifted) continue
            val label = getDisplayLabel(key)
            val faceBottom = key.rect.bottom - shadowOffset
            faceRect.set(key.rect.left, key.rect.top, key.rect.right, faceBottom)
            val textKey = key.code != 32 && key.code != -1 && key.code != -4 &&
                key.code != 10 && !KeyIconRenderer.hasVectorIcon(key.code)
            var placement: TextPlacement? = null
            if (textKey) {
                val wideGlyph = label == "ဋ္ဌ" || label == "၎င်း" || label == "ဏ္ဍ" || label == "စ္စ" || label == "ဂ္ဂ"
                val longLabel = label.length > 2 && !wideGlyph
                val size = getKeyLabelTextSize(label, longLabel)
                textPaint.typeface = keyTypeface
                textPaint.textSize = size * density
                placement = buildTextPlacement(label, faceRect, textPaint)
            }
            val hintText = if (showKeyHints && key.popup.isNotEmpty() && !key.isSpecial && !isShifted) {
                formatMyanmarDisplayText(key.popup.first())
            } else null
            cachedKeyMetrics[key] = CachedKeyMetrics(
                displayText = placement?.displayText ?: formatMyanmarDisplayText(label),
                scaledTextSize = placement?.let { it.baseTextSize * it.scaleFactor } ?: 0f,
                drawX = placement?.drawX ?: 0f,
                drawY = placement?.drawY ?: 0f,
                hintDisplayText = hintText,
                hintX = faceRect.right - 3f * density,
                hintY = faceRect.top + 8.5f * density,
                placement = placement
            )
        }
    }

    private fun drawStaticKeyboardLayer(canvas: Canvas, rows: List<List<KeySpec>>) {
        drawKeyboardBackgroundAndHairline(canvas, width.toFloat(), height.toFloat())
        shadowPaint.color = theme.keyShadowColor
        textPaint.color = theme.textColor
        hintPaint.color = theme.textColor
        hintPaint.alpha = 130
        borderPaint.color = theme.keyBorderColor ?: Color.TRANSPARENT
        for (row in rows) for (key in row) {
            if (isShifted && key.hideWhenShifted) continue
            faceRect.set(key.rect.left, key.rect.top, key.rect.right, key.rect.bottom - shadowOffset)
            drawKeyCap(canvas, key, key.rect, false, isShifted || isCapsLock)
            when (key.code) {
                32 -> {
                    val label = if (isMyanmarLayout) "မြန်မာ" else "English"
                    textPaint.color = theme.textColor
                    textPaint.textSize = 15f * density
                    textPaint.textAlign = Paint.Align.CENTER
                    val baseline = faceRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                    canvas.drawText(label, faceRect.centerX(), baseline, textPaint)
                }
                -1 -> {
                    val iconColor = if (isShifted || isCapsLock) Color.BLACK else theme.iconColor
                    KeyIconRenderer.drawKeyIcon(canvas, -1, faceRect, iconColor, density, isShifted, isCapsLock)
                }
                -4 -> {
                    val label = if (isShifted) { if (isMyanmarLayout) "၁၂၃" else "123" } else "#+="
                    textPaint.color = theme.textColor
                    textPaint.textSize = 15f * density
                    textPaint.textAlign = Paint.Align.CENTER
                    val baseline = faceRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                    canvas.drawText(label, faceRect.centerX(), baseline, textPaint)
                }
                10 -> {
                    val iconColor = if (isActionReturnBlue()) theme.actionReturnTextColor else theme.iconColor
                    KeyIconRenderer.drawKeyIcon(canvas, 10, faceRect, iconColor, density)
                }
                else -> if (KeyIconRenderer.hasVectorIcon(key.code)) {
                    KeyIconRenderer.drawKeyIcon(canvas, key.code, faceRect, theme.textColor, density, isShifted)
                } else {
                    val label = getDisplayLabel(key)
                    val wideGlyph = label == "ဋ္ဌ" || label == "၎င်း" || label == "ဏ္ဍ" || label == "စ္စ" || label == "ဂ္ဂ"
                    val longLabel = label.length > 2 && !wideGlyph
                    val size = getKeyLabelTextSize(label, longLabel)
                    textPaint.typeface = keyTypeface
                    textPaint.textSize = size * density
                    drawKeyLabel(canvas, label, faceRect, theme.textColor, size * density)
                }
            }
            if (showKeyHints && key.popup.isNotEmpty() && !key.isSpecial && !isShifted) {
                hintPaint.textSize = 8.5f * density
                hintPaint.color = theme.textColor
                hintPaint.alpha = 190
                canvas.drawText(formatMyanmarDisplayText(key.popup.first()),
                    faceRect.right - 3f * density, faceRect.top + 8.5f * density, hintPaint)
            }
        }
    }

    // Keep background, key fills and glass highlights on separate Paint instances.
    // Sharing a shader Paint across these layers can cause stale shader/alpha state during rapid redraws.
    private val bgGradientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowRect = RectF()
    private val glassGlossRect = RectF()
    private val glassBorderRect = RectF()
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = null; alpha = 255 }
    private val glassSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x18FFFFFF }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }
    private val keyTypeface: Typeface by lazy(LazyThreadSafetyMode.NONE) {
        try {
            Typeface.createFromAsset(context.assets, "fonts/Pyidaungsu.ttf")
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 9f * density
    }

    private val longPressHandler = Handler(Looper.getMainLooper())
    private var isTrackpadMode = false
    private var lastTouchX = 0f
    private var trackpadRemainder = 0f
    private val trackpadStepPx = 12f * density
    private val backspaceRepeatRunnable: Runnable = object : Runnable {
        override fun run() {
            if (pressedKey?.code == -5) {
                didBackspaceRepeat = true
                onBackspaceRepeat?.invoke()
                longPressHandler.postDelayed(this, 55L)
            }
        }
    }
    private val spaceLongPressRunnable = Runnable {
        if (pressedKey?.code == 32) {
            isTrackpadMode = true
            trackpadRemainder = 0f
            invalidate()
        }
    }
    private var pressedKey: KeySpec? = null
    private val activePointerIds = IntArray(10) { MotionEvent.INVALID_POINTER_ID }
    private val activePointerKeys = arrayOfNulls<KeySpec>(10)
    private var primaryPointerId = MotionEvent.INVALID_POINTER_ID
    private var didBackspaceRepeat = false
    private var activePopupKey: KeySpec? = null
    private var previewKey: KeySpec? = null
    private val hidePreviewRunnable = Runnable {
        previewKey = null
        previewTextPlacement = null
        invalidate()
    }
    private var selectedPopupIndex: Int = 0
    private val previewRect = RectF()
    private val previewShadowRect = RectF()
    private val popupRect = RectF()
    private val popupShadowRect = RectF()
    private val formattedMarkCache = HashMap<String, String>(32)
    private val uppercaseLabelCache = HashMap<String, String>(32)
    private val popupItemRects = mutableListOf<RectF>()
    private val faceRect = RectF()
    private val glassSheenRect = RectF()

    private val longPressRunnable = Runnable {
        val key = pressedKey ?: return@Runnable
        if (key.popup.isNotEmpty()) {
            activePopupKey = key
            selectedPopupIndex = 0
            calculatePopupBounds(key)
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        try {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val rowCount = layoutSpec?.rows?.size ?: 4
            val baseRowHeight = if (rowCount >= 5) 44f else 50f
            val scaledRowHeight = (baseRowHeight * heightScale * density).toInt()
            var totalHeight = (rowCount * scaledRowHeight) + ((rowCount + 1) * vGap).toInt() + (8f * density).toInt()
            val screenHeight = resources.displayMetrics.heightPixels

            if (isLandscape && screenHeight > 0) {
                val targetTotalHeight = (screenHeight * 0.68f).toInt()
                totalHeight = (targetTotalHeight - topBarHeight.toInt()).coerceAtLeast(1)
            } else {
                val maxAllowedKeyboardHeight = (screenHeight * 0.44f).toInt()
                if (totalHeight > maxAllowedKeyboardHeight && maxAllowedKeyboardHeight > 0) {
                    totalHeight = maxAllowedKeyboardHeight
                }
            }

            setMeasuredDimension(width, topBarHeight.toInt() + totalHeight)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logLayout("Keyboard key bounds/layout measurement failed", error)
            ErrorDiagnostic.record(context, "LAYOUT_ON_MEASURE rows=${layoutSpec?.rows?.size ?: -1}", error)
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                topBarHeight.toInt() + (50f * density).toInt()
            )
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pressedShaderCache.clear()
        computeBounds(w.toFloat(), h.toFloat())
        pressedKey?.let(::preparePressedKeyShaders)
        pressedKey?.let(::preparePressedKeyTextPlacement)
        previewKey?.let(::preparePreviewBubble)
        activePopupKey?.let(::calculatePopupBounds)
        cachedGlassShader = if (h > 0 && theme.bgColor != theme.bgGradientEndColor) {
            LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(theme.bgColor, theme.bgGradientEndColor),
                null,
                Shader.TileMode.CLAMP
            )
        } else {
            null
        }
        invalidateStaticLayer()
        invalidateTopBarLayer()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        computeBounds((right - left).toFloat(), (bottom - top).toFloat())
        pressedKey?.let(::preparePressedKeyShaders)
        pressedKey?.let(::preparePressedKeyTextPlacement)
        previewKey?.let(::preparePreviewBubble)
        activePopupKey?.let(::calculatePopupBounds)
        if (isStaticLayerDirty) rebuildStaticLayer()
    }

    private fun computeBounds(totalW: Float, totalH: Float) {
        val rows = layoutSpec?.rows ?: return
        val bottomPadding = 8f * density
        val keysAreaH = totalH - topBarHeight - bottomPadding
        if (rows.isEmpty() || totalW <= 0f || keysAreaH <= 0f) return
        val rowHeight = (keysAreaH - vGap * (rows.size + 1)) / rows.size
        if (rowHitTops.size != rows.size) {
            rowHitTops = FloatArray(rows.size)
            rowHitBottoms = FloatArray(rows.size)
        }
        val english = currentLoadedLayoutId == "en_us_ios" && rows.size >= 3
        val gap = hGap
        val standardWidth = ((totalW - gap * 9f) / 10f).coerceAtLeast(1f)
        var y = topBarHeight + vGap
        for ((rowIndex, row) in rows.withIndex()) {
            rowHitTops[rowIndex] = y
            rowHitBottoms[rowIndex] = y + rowHeight
            val visible = if (isShifted) row.filterNot { it.hideWhenShifted } else row
            for (key in row) if (isShifted && key.hideWhenShifted) key.rect.setEmpty()
            if (visible.isEmpty()) { y += rowHeight + vGap; continue }
            when {
                english && rowIndex == 0 && visible.size == 10 -> {
                    var x = 0f
                    visible.forEach { key ->
                        key.rect.set(x, y, x + standardWidth, y + rowHeight)
                        x += standardWidth + gap
                    }
                }
                english && rowIndex == 1 && visible.size == 9 -> {
                    val groupWidth = standardWidth * 9f + gap * 8f
                    var x = (totalW - groupWidth) / 2f
                    visible.forEach { key ->
                        key.rect.set(x, y, x + standardWidth, y + rowHeight)
                        x += standardWidth + gap
                    }
                }
                english && rowIndex == 2 && visible.size == 9 -> {
                    val lettersWidth = standardWidth * 7f + gap * 6f
                    val lettersLeft = (totalW - lettersWidth) / 2f
                    val sideWidth = (lettersLeft - gap).coerceAtLeast(0f)
                    visible.first().rect.set(0f, y, sideWidth, y + rowHeight)
                    var x = lettersLeft
                    for (i in 1..7) {
                        visible[i].rect.set(x, y, x + standardWidth, y + rowHeight)
                        x += standardWidth + gap
                    }
                    visible.last().rect.set(x, y, totalW, y + rowHeight)
                }
                else -> {
                    val totalWeight = visible.sumOf {
                        (if (isShifted) it.shiftWeight ?: it.weight else it.weight).toDouble()
                    }.toFloat()
                    val margin = gap
                    val available = (totalW - margin * 2f - gap * (visible.size - 1)).coerceAtLeast(0f)
                    var x = margin
                    visible.forEach { key ->
                        val weight = if (isShifted) key.shiftWeight ?: key.weight else key.weight
                        val keyWidth = available / totalWeight * weight
                        key.rect.set(x, y, x + keyWidth, y + rowHeight)
                        x += keyWidth + gap
                    }
                }
            }
            y += rowHeight + vGap
        }
    }
    fun setImeActionType(action: Int, isMyanmar: Boolean) {
        imeActionType = action
        isMyanmarLayout = isMyanmar
        invalidateStaticLayer()
        invalidate()
    }

    private fun isActionReturnBlue(): Boolean {
        return imeActionType == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
            imeActionType == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
            imeActionType == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
            imeActionType == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    }

    private fun getReturnKeyLabel(): String {
        return when (imeActionType) {
            android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH -> if (AppStrings.isMyanmarUi(context)) "ရှာရန်" else "Search"
            android.view.inputmethod.EditorInfo.IME_ACTION_GO -> if (AppStrings.isMyanmarUi(context)) "သွားရန်" else "Go"
            android.view.inputmethod.EditorInfo.IME_ACTION_SEND -> if (AppStrings.isMyanmarUi(context)) "ပို့ရန်" else "Send"
            android.view.inputmethod.EditorInfo.IME_ACTION_DONE -> if (AppStrings.isMyanmarUi(context)) "ပြီးပါပြီ" else "Done"
            else -> ""
        }
    }

    /**
     * Myanmar combining marks have smaller visible ink bounds in Pyidaungsu
     * than consonant glyphs. Give the 13 dedicated mark keys a modest boost.
     */
    private fun isMyanmarSmallMarkLabel(label: String): Boolean = when (label) {
        "\u102E", "\u1032", "\u103E", "\u1004\u103A\u1039",
        "\u103D", "\u103D\u103E", "\u102D", "\u103A",
        "\u1037", "\u103C", "\u1036", "\u102F", "\u1030" -> true
        else -> false
    }

    private fun getKeyLabelTextSize(label: String, longLabel: Boolean): Float {
        // Keep ိ and ီ aligned with regular key labels instead of enlarging them as small marks.
        if (label == "\u102D" || label == "\u102E") return if (isLandscape) 20f else 23f
        if (isMyanmarSmallMarkLabel(label)) return if (isLandscape) 20f else 25f
        // ၎င်း is a long shifted label; keep it visually balanced in both orientations.
        if (label == "၎င်း") return if (isLandscape) 17f else 19f
        return if (isLandscape) {
            if (longLabel) 17f else 18f
        } else {
            if (longLabel) 14f else 21f
        }
    }

    private fun getDisplayLabel(key: KeySpec): String {
        return when {
            key.code == -4 && currentLoadedLayoutId == "symbols_ios" && isShifted ->
                if (isMyanmarLayout) "၁၂၃" else "123"
            key.isSpecial || key.code == 32 -> key.label
            isShifted && !key.shift.isNullOrEmpty() -> key.shift
            isShifted && key.commit != null -> {
                val source = key.commit
                uppercaseLabelCache[source] ?: source.uppercase().also {
                    uppercaseLabelCache[source] = it
                }
            }
            else -> key.label
        }
    }

    private val inkBounds = Rect()
    private val reusableFontMetrics = Paint.FontMetrics()

    /**
     * မြန်မာ သရ၊ ဗျည်းတွဲ၊ အသတ် နှင့် ကင်းစီး (င်္) ဟုတ်/မဟုတ် စစ်ဆေးခြင်း
     */
    private fun isMyanmarStandaloneMark(text: String): Boolean {
        if (text.isEmpty()) return false
        if (text == "\u1004\u103A\u1039" || text.endsWith("\u1039")) return true
        val first = text[0].code
        return (first in 0x102B..0x103E) ||
            (first in 0x1056..0x1060) ||
            (first in 0x1071..0x1074) ||
            (first in 0x1082..0x108D) ||
            first == 0x109D
    }

    /**
     * Dotted circle (◌) မပေါ်စေရန် Non-Breaking Space (\u00A0) ခံပေးခြင်း (Display Only)
     */
    private fun formatMyanmarDisplayText(rawText: String): String {
        // Display-only shaping is cached so the draw loop does not create new strings.
        if (!isMyanmarStandaloneMark(rawText)) return rawText
        formattedMarkCache[rawText]?.let { return it }
        val formatted = when {
            rawText == "\u1039" -> "\u00A0\u1039\u00A0"
            rawText.endsWith("\u1039") -> rawText + "\u00A0"
            else -> "\u00A0" + rawText
        }
        formattedMarkCache[rawText] = formatted
        return formatted
    }

    /**
     * သေးငယ်သော မြန်မာအမှတ်များကို Keycap၊ Preview နှင့် Popup တွင်
     * အပေါ်/အောက် နေရာခွဲပေးခြင်း။
     */
    private fun getMyanmarMarkVerticalBias(rawText: String): Float {
        if (rawText == "\u1004\u103A\u1039") return -0.08f
        return when (rawText.firstOrNull()?.code) {
            // Top marks: keep them just slightly above the keycap center.
            0x102D, 0x102E, 0x1032, 0x1036, 0x103A -> -0.08f
            // Bottom marks: keep them just slightly below the keycap center.
            0x102F, 0x1030, 0x1037, 0x103D, 0x103E, 0x1039 -> 0.08f
            // Full-height marks remain centered.
            0x102B, 0x102C, 0x1031, 0x1038, 0x103B, 0x103C -> 0f
            else -> 0f
        }
    }

    /**
     * Keycap၊ Floating Preview Bubble နှင့် Long-Press Popup အတွက်
     * မြန်မာစာသားကို အလယ်တည့်တည့်နှင့် သတ်မှတ်ထားသော ဒေါင်လိုက်နေရာတွင် ဆွဲပေးသည်။
     */
    private fun buildTextPlacement(
        rawText: String,
        targetRect: RectF,
        paint: Paint
    ): TextPlacement {
        val displayText = formatMyanmarDisplayText(rawText)
        val baseTextSize = paint.textSize
        val widths = cachedTextWidths[displayText]
        val boundsBySize = cachedTextBounds[displayText]
        val widthIndex = when {
            baseTextSize >= 27f * density -> 4
            baseTextSize >= 20f * density -> 3
            baseTextSize >= 17.5f * density -> 2
            baseTextSize >= 16f * density -> 1
            else -> 0
        }
        val measuredWidth = widths?.get(widthIndex) ?: 0f
        val ink = boundsBySize?.get(widthIndex) ?: this.inkBounds
        val prominentLabel = rawText == "၎င်း" || rawText == "ဏ္ဍ" || rawText == "ဋ္ဌ"
        val wideLabel = prominentLabel || rawText == "ဪ"
        val maxTextWidth = targetRect.width() * if (prominentLabel) 0.94f else if (wideLabel) 0.88f else 0.90f
        val scaleFloor = if (prominentLabel) 0.85f else if (wideLabel) 0.75f else 0.72f
        val widthScale = if (measuredWidth > maxTextWidth && measuredWidth > 0f) {
            (maxTextWidth / measuredWidth).coerceAtLeast(scaleFloor)
        } else 1f
        val isTallMedial = rawText == "\u103B" || rawText == "\u103C"
        val maxMarkInkHeight = targetRect.height() * if (rawText == "\u103C") 0.60f else 0.52f
        val heightScale = if (isTallMedial && ink.height() > maxMarkInkHeight && ink.height() > 0) {
            maxMarkInkHeight / ink.height().toFloat()
        } else 1f
        // Do not shrink ြ independently; let the glyph's measured bounds control fitting.
        val scaleFactor = min(widthScale, heightScale)
        val drawX = targetRect.centerX() - ink.exactCenterX() * scaleFactor
        val previousSize = paint.textSize
        paint.textSize = baseTextSize * scaleFactor
        val fm = paint.fontMetrics
        val drawY = if (rawText == "ဪ") {
            targetRect.centerY() - ink.exactCenterY() * scaleFactor
        } else {
            targetRect.centerY() - ((fm.ascent + fm.descent) / 2f)
        }
        paint.textSize = previousSize
        return TextPlacement(displayText, baseTextSize, scaleFactor, drawX, drawY)
    }

    private fun drawPrecomputedMyanmarText(
        canvas: Canvas,
        placement: TextPlacement,
        paint: Paint
    ) {
        val previousAlign = paint.textAlign
        val previousSize = paint.textSize
        paint.textAlign = Paint.Align.LEFT
        try {
            paint.textSize = placement.baseTextSize * placement.scaleFactor
            canvas.drawText(placement.displayText, placement.drawX, placement.drawY, paint)
        } finally {
            paint.textSize = previousSize
            paint.textAlign = previousAlign
        }
    }

    private fun drawCenteredMyanmarText(
        canvas: Canvas,
        rawText: String,
        targetRect: RectF,
        paint: Paint
    ) {
        if (rawText.isEmpty()) return
        val placement = buildTextPlacement(rawText, targetRect, paint)
        drawPrecomputedMyanmarText(canvas, placement, paint)
    }

    private fun drawKeyLabel(canvas: Canvas, label: String, rect: RectF, color: Int, textSizePx: Float) {
        textPaint.typeface = keyTypeface
        textPaint.color = color
        textPaint.textSize = textSizePx
        textPaint.textAlign = Paint.Align.CENTER

        drawCenteredMyanmarText(canvas, label, rect, textPaint)
    }

    override fun onDraw(canvas: Canvas) {
        android.os.Trace.beginSection("VELORA.keyboard.draw")
        try {
            super.onDraw(canvas)
            if (isStaticLayerDirty || !staticLayerValid || staticLayerBitmap == null) {
                rebuildStaticLayer()
            }
            val bitmap = staticLayerBitmap
            if (staticLayerValid && bitmap != null && !bitmap.isRecycled) {
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            } else {
                // Never leave the keyboard blank if bitmap allocation/rebuild fails.
                layoutSpec?.rows?.let { rows -> drawStaticKeyboardLayer(canvas, rows) }
            }
            ensureTopBarLayer()
            val topBarBitmap = topBarLayerBitmap
            if (topBarBitmap != null) canvas.drawBitmap(topBarBitmap, 0f, 0f, null)
            else drawTopBar(canvas)
            if (!isToolbarVisible) drawTopBarSuggestions(canvas)
            pressedKey?.let { key ->
                if (!isShifted || !key.hideWhenShifted) {
                    drawKeyCap(canvas, key, key.rect, true, isShifted || isCapsLock)
                    drawPressedKeyContent(canvas, key)
                }
            }
            for (slot in activePointerKeys.indices) {
                val key = activePointerKeys[slot]
                if (key != null && key !== pressedKey && (!isShifted || !key.hideWhenShifted)) {
                    drawSecondaryPressedKeyCap(canvas, key.rect)
                    drawPressedKeyContent(canvas, key, cachedKeyMetrics[key]?.placement)
                }
            }
            val popupKey = activePopupKey
            if (popupKey != null) {
                drawPopupOverlay(canvas, popupKey)
            } else {
                val currentPreview = previewKey
                if (currentPreview != null && !currentPreview.isSpecial && currentPreview.code != 32) {
                    drawKeyPreview(canvas)
                }
            }
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logUi("Canvas draw failure in IosKeyboardView", error)
        } finally {
            android.os.Trace.endSection()
        }
    }

    private fun drawPressedKeyContent(
        canvas: Canvas,
        key: KeySpec,
        textPlacement: TextPlacement? = pressedTextPlacement
    ) {
        faceRect.set(key.rect.left, key.rect.top, key.rect.right, key.rect.bottom - shadowOffset)
        when (key.code) {
            32 -> {
                val label = if (isTrackpadMode) "◀ trackpad ▶" else if (isMyanmarLayout) "မြန်မာ" else "English"
                textPaint.color = theme.textColor
                textPaint.textSize = 15f * density
                textPaint.textAlign = Paint.Align.CENTER
                val baseline = faceRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, faceRect.centerX(), baseline, textPaint)
            }
            -1 -> {
                val iconColor = if (isShifted || isCapsLock) Color.BLACK else theme.iconColor
                KeyIconRenderer.drawKeyIcon(canvas, -1, faceRect, iconColor, density, isShifted, isCapsLock)
            }
            -4 -> {
                val label = if (isShifted) { if (isMyanmarLayout) "၁၂၃" else "123" } else "#+="
                textPaint.color = theme.textColor
                textPaint.textSize = 15f * density
                textPaint.textAlign = Paint.Align.CENTER
                val baseline = faceRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, faceRect.centerX(), baseline, textPaint)
            }
            10 -> {
                val iconColor = if (isActionReturnBlue()) theme.actionReturnTextColor else theme.iconColor
                KeyIconRenderer.drawKeyIcon(canvas, 10, faceRect, iconColor, density)
            }
            else -> if (KeyIconRenderer.hasVectorIcon(key.code)) {
                KeyIconRenderer.drawKeyIcon(canvas, key.code, faceRect, theme.textColor, density, isShifted)
            } else {
                textPaint.typeface = keyTypeface
                textPaint.color = theme.textColor
                textPlacement?.let { placement ->
                    drawPrecomputedMyanmarText(canvas, placement, textPaint)
                }
            }
        }
        val cachedMetrics = cachedKeyMetrics[key]
        val hintText = cachedMetrics?.hintDisplayText
        if (showKeyHints && hintText != null) {
            hintPaint.textSize = 8.5f * density
            hintPaint.color = theme.textColor
            hintPaint.alpha = 190
            canvas.drawText(hintText, cachedMetrics.hintX, cachedMetrics.hintY, hintPaint)
        }
    }

    private fun drawKeyboardBackgroundAndHairline(canvas: Canvas, viewWidth: Float, viewHeight: Float) {
        if (theme.bgColor != theme.bgGradientEndColor) {
            bgGradientPaint.shader = cachedGlassShader
            canvas.drawRect(0f, 0f, viewWidth, viewHeight, bgGradientPaint)
            bgGradientPaint.shader = null
        } else {
            canvas.drawColor(theme.bgColor)
        }
        if (theme.isGlassStyle && theme.topBarHairlineColor != 0) {
            hairlinePaint.color = theme.topBarHairlineColor
            hairlinePaint.strokeWidth = 0.75f * density
            canvas.drawLine(0f, topBarHeight, viewWidth, topBarHeight, hairlinePaint)
        }
    }

    private fun preparePressedKeyShaders(key: KeySpec) {
        if (!theme.isGlassStyle) return
        val offset = 1f * density
        faceRect.set(key.rect.left, key.rect.top, key.rect.right, key.rect.bottom - offset)
        val fillTop: Int
        val fillBottom: Int
        when {
            key.code == 10 && isActionReturnBlue() -> {
                fillTop = theme.actionReturnBgColor
                fillBottom = theme.actionReturnBottomColor
            }
            key.code == -1 && currentLoadedLayoutId != "symbols_ios" && (isShifted || isCapsLock) -> {
                fillTop = Color.WHITE
                fillBottom = Color.WHITE
            }
            key.isSpecial -> {
                val pressedColor = pressedHighlightColor()
                fillTop = pressedColor
                fillBottom = pressedColor
            }
            else -> {
                val pressedColor = pressedHighlightColor()
                fillTop = pressedColor
                fillBottom = pressedColor
            }
        }
        ensurePressedKeyShaders(key, faceRect, fillTop, fillBottom)
    }

    private fun pressedHighlightColor(): Int = when {
        theme.isGlassStyle -> 0x55FFFFFF
        theme.isDark -> 0xFF5A5A5E.toInt()
        else -> 0xFFE5E5EA.toInt()
    }

    private fun drawSecondaryPressedKeyCap(canvas: Canvas, rect: RectF) {
        val radius = 5.5f * density
        val offset = 1f * density
        shadowRect.set(rect.left, rect.top + offset, rect.right, rect.bottom + offset)
        keyPaint.shader = null
        keyPaint.color = theme.keyShadowColor
        canvas.drawRoundRect(shadowRect, radius, radius, keyPaint)
        faceRect.set(rect.left, rect.top, rect.right, rect.bottom - offset)
        keyPaint.color = pressedHighlightColor()
        canvas.drawRoundRect(faceRect, radius, radius, keyPaint)
        if (theme.isGlassStyle) {
            rimPaint.color = theme.glassBorderMidColor
            rimPaint.strokeWidth = 0.75f * density
            canvas.drawRoundRect(faceRect, radius, radius, rimPaint)
        }
    }

    private fun drawKeyCap(canvas: Canvas, key: KeySpec, rect: RectF, isPressed: Boolean, isShifted: Boolean) {
        val radius = 5.5f * density
        val offset = 1f * density
        shadowRect.set(rect.left, rect.top + offset, rect.right, rect.bottom + offset)
        keyPaint.shader = null
        keyPaint.color = theme.keyShadowColor
        canvas.drawRoundRect(shadowRect, radius, radius, keyPaint)

        val fillTop: Int
        val fillBottom: Int
        when {
            key.code == 10 && isActionReturnBlue() -> {
                fillTop = theme.actionReturnBgColor
                fillBottom = if (theme.isGlassStyle) theme.actionReturnBottomColor else theme.actionReturnBgColor
            }
            key.code == -1 && currentLoadedLayoutId != "symbols_ios" && (isShifted || isCapsLock) -> {
                fillTop = Color.WHITE
                fillBottom = Color.WHITE
            }
            isPressed && key.isSpecial -> {
                val pressedColor = pressedHighlightColor()
                fillTop = pressedColor
                fillBottom = pressedColor
            }
            isPressed -> {
                val pressedColor = pressedHighlightColor()
                fillTop = pressedColor
                fillBottom = pressedColor
            }
            key.isSpecial -> {
                fillTop = theme.keySpecialColor
                fillBottom = if (theme.isGlassStyle) theme.keySpecialBottomColor else theme.keySpecialColor
            }
            else -> {
                fillTop = theme.keyNormalColor
                fillBottom = if (theme.isGlassStyle) theme.keyNormalBottomColor else theme.keyNormalColor
            }
        }
        faceRect.set(rect.left, rect.top, rect.right, rect.bottom - offset)
        if (!theme.isGlassStyle) {
            keyPaint.color = fillTop
            canvas.drawRoundRect(faceRect, radius, radius, keyPaint)
            return
        }

        if (isPressed) {
            ensurePressedKeyShaders(key, faceRect, fillTop, fillBottom)
            glassFillPaint.shader = pressedFillShader
        } else {
            glassFillPaint.shader = LinearGradient(0f, faceRect.top, 0f, faceRect.bottom,
                fillTop, fillBottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(faceRect, radius, radius, glassFillPaint)
        glassFillPaint.shader = null

        if (!key.isSpecial || isPressed) {
            val glossHeight = faceRect.height() * 0.45f
            glassGlossRect.set(faceRect.left + density, faceRect.top + density,
                faceRect.right - density, faceRect.top + glossHeight)
            innerGlossPaint.shader = if (isPressed) {
                pressedGlossShader
            } else {
                LinearGradient(0f, glassGlossRect.top, 0f, glassGlossRect.bottom,
                    theme.glassInnerGlossColor, 0x00FFFFFF, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(glassGlossRect, radius, radius, innerGlossPaint)
            innerGlossPaint.shader = null
        }

        val stroke = 0.75f * density
        glassBorderRect.set(faceRect.left + stroke / 2f, faceRect.top + stroke / 2f,
            faceRect.right - stroke / 2f, faceRect.bottom - stroke / 2f)
        val topRim = if (isPressed && theme.isDark) 0xE6FFFFFF.toInt() else theme.glassBorderTopColor
        glassStrokePaint.strokeWidth = stroke
        glassStrokePaint.shader = if (isPressed) {
            pressedBorderShader
        } else {
            LinearGradient(0f, glassBorderRect.top, 0f, glassBorderRect.bottom,
                intArrayOf(topRim, theme.glassBorderMidColor, theme.glassBorderBottomColor),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(glassBorderRect, radius, radius, glassStrokePaint)
        glassStrokePaint.shader = null
    }

    private fun ensurePressedKeyShaders(
        key: KeySpec,
        rect: RectF,
        fillTop: Int,
        fillBottom: Int
    ) {
        val topRim = if (theme.isDark) 0xE6FFFFFF.toInt() else theme.glassBorderTopColor
        val cached = pressedShaderCache[key]
        if (cached != null && cached.theme === theme &&
            cached.top == rect.top && cached.bottom == rect.bottom &&
            cached.fillTop == fillTop && cached.fillBottom == fillBottom &&
            cached.borderTop == topRim
        ) {
            pressedKeyShaderKey = key
            pressedKeyShaderTheme = theme
            pressedKeyShaderTop = rect.top
            pressedKeyShaderBottom = rect.bottom
            pressedKeyShaderFillTop = fillTop
            pressedKeyShaderFillBottom = fillBottom
            pressedKeyShaderBorderTop = topRim
            pressedFillShader = cached.fill
            pressedGlossShader = cached.gloss
            pressedBorderShader = cached.border
            return
        }

        pressedKeyShaderKey = key
        pressedKeyShaderTheme = theme
        pressedKeyShaderTop = rect.top
        pressedKeyShaderBottom = rect.bottom
        pressedKeyShaderFillTop = fillTop
        pressedKeyShaderFillBottom = fillBottom
        pressedKeyShaderBorderTop = topRim

        pressedFillShader = LinearGradient(
            0f, rect.top, 0f, rect.bottom, fillTop, fillBottom, Shader.TileMode.CLAMP
        )
        val glossTop = rect.top + density
        val glossBottom = rect.top + rect.height() * 0.45f
        pressedGlossShader = LinearGradient(
            0f, glossTop, 0f, glossBottom,
            theme.glassInnerGlossColor, 0x00FFFFFF, Shader.TileMode.CLAMP
        )
        val borderTop = rect.top + density / 2f
        val borderBottom = rect.bottom - density / 2f
        pressedBorderShader = LinearGradient(
            0f, borderTop, 0f, borderBottom,
            intArrayOf(topRim, theme.glassBorderMidColor, theme.glassBorderBottomColor),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        // Keep a small, view-lifetime cache so rapid typing across different keys
        // reuses each key's gradients instead of allocating three shaders per press.
        if (pressedShaderCache.size >= 64) pressedShaderCache.clear()
        pressedShaderCache[key] = PressedShaderBundle(
            theme, rect.top, rect.bottom, fillTop, fillBottom, topRim,
            pressedFillShader!!, pressedGlossShader!!, pressedBorderShader!!
        )
    }

    private fun ensurePopupBubbleShaders(rect: RectF) {
        if (popupShaderTheme === theme &&
            popupShaderTop == rect.top &&
            popupShaderBottom == rect.bottom
        ) return

        popupShaderTheme = theme
        popupShaderTop = rect.top
        popupShaderBottom = rect.bottom
        popupFillShader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            theme.popupTopBgColor, theme.popupBottomBgColor, Shader.TileMode.CLAMP
        )
        popupBorderShader = LinearGradient(
            0f, rect.top + density / 2f, 0f, rect.bottom - density / 2f,
            intArrayOf(theme.glassBorderTopColor, theme.glassBorderMidColor, theme.glassBorderBottomColor),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
    }

    private fun drawPopupBubble(canvas: Canvas, rect: RectF, radius: Float) {
        shadowRect.set(rect.left, rect.top + 2f * density, rect.right, rect.bottom + 2f * density)
        keyPaint.color = theme.keyShadowColor
        canvas.drawRoundRect(shadowRect, radius, radius, keyPaint)
        if (!theme.isGlassStyle) {
            keyPaint.color = theme.popupTopBgColor
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
            return
        }
        ensurePopupBubbleShaders(rect)
        glassFillPaint.shader = popupFillShader
        canvas.drawRoundRect(rect, radius, radius, glassFillPaint)
        glassFillPaint.shader = null
        val stroke = density
        glassBorderRect.set(rect.left + stroke / 2f, rect.top + stroke / 2f,
            rect.right - stroke / 2f, rect.bottom - stroke / 2f)
        glassStrokePaint.strokeWidth = stroke
        glassStrokePaint.shader = popupBorderShader
        canvas.drawRoundRect(glassBorderRect, radius, radius, glassStrokePaint)
        glassStrokePaint.shader = null
    }

    private fun drawTopBar(canvas: Canvas) {
        val barH = topBarHeight
        val viewW = width.toFloat()
        if (viewW <= 0f || barH <= 0f) return

        dividerPaint.color = theme.dividerColor
        backgroundPaint.color = theme.bgColor
        canvas.drawRect(0f, 0f, viewW, barH, backgroundPaint)
        if (theme.isGlassStyle && theme.topBarHairlineColor != 0) {
            hairlinePaint.color = theme.topBarHairlineColor
            hairlinePaint.strokeWidth = 0.75f * density
            canvas.drawLine(0f, barH, viewW, barH, hairlinePaint)
        }

        if (isToolbarVisible) {
            val horizontalPadding = 8f * density
            val availableWidth = (viewW - horizontalPadding * 2f).coerceAtLeast(0f)
            val itemWidth = availableWidth / toolCodes.size
            for (i in toolCodes.indices) {
                val centerX = horizontalPadding + itemWidth * i + itemWidth / 2f
                topBarIconRect.set(
                    centerX - 10f * density,
                    barH / 2f - 10f * density,
                    centerX + 10f * density,
                    barH / 2f + 10f * density
                )
                KeyIconRenderer.drawKeyIcon(
                    canvas = canvas,
                    code = toolCodes[i],
                    rect = topBarIconRect,
                    color = theme.iconColor,
                    density = density
                )
            }
        } else {
            val backWidth = 48f * density
            topBarIconRect.set(
                backWidth / 2f - 10f * density,
                barH / 2f - 10f * density,
                backWidth / 2f + 10f * density,
                barH / 2f + 10f * density
            )
            KeyIconRenderer.drawKeyIcon(
                canvas = canvas,
                code = -107,
                rect = topBarIconRect,
                color = theme.textColor,
                density = density
            )
            canvas.drawLine(backWidth, barH * 0.25f, backWidth, barH * 0.75f, dividerPaint)

            val contentWidth = (viewW - backWidth).coerceAtLeast(1f)
            val slotWidth = contentWidth / 3f
            for (i in 1 until 3) {
                val dividerX = backWidth + slotWidth * i
                canvas.drawLine(dividerX, barH * 0.25f, dividerX, barH * 0.75f, dividerPaint)
            }
        }
    }

    /**
     * Suggestions change on nearly every edit. Draw them on the live canvas so
     * updating candidates never invalidates and rerenders the stable toolbar layer.
     */
    private fun drawTopBarSuggestions(canvas: Canvas) {
        android.os.Trace.beginSection("VELORA.toolbar.suggestions")
        try {
            val barH = topBarHeight
            val viewW = width.toFloat()
            if (viewW <= 0f || barH <= 0f || isToolbarVisible) return

            val backWidth = 48f * density
            val contentWidth = (viewW - backWidth).coerceAtLeast(1f)
            val slotWidth = contentWidth / 3f
            val baseTextSize = 15f * density
            textPaint.color = theme.textColor
            textPaint.alpha = 255

            for (i in 0 until 3) {
                val word = currentWords.getOrNull(i).orEmpty()
                if (word.isEmpty()) continue

                val left = backWidth + slotWidth * i
                val right = left + slotWidth
                val maxWidth = (slotWidth - 10f * density).coerceAtLeast(1f)
                textPaint.textSize = baseTextSize
                val measuredWidth = textPaint.measureText(word)
                if (measuredWidth > maxWidth) {
                    textPaint.textSize = (baseTextSize * (maxWidth / measuredWidth))
                        .coerceAtLeast(10.5f * density)
                }
                val baseline = barH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                val saveCount = canvas.save()
                try {
                    canvas.clipRect(
                        left + 4f * density,
                        0f,
                        right - 4f * density,
                        barH
                    )
                    canvas.drawText(word, (left + right) / 2f, baseline, textPaint)
                } finally {
                    canvas.restoreToCount(saveCount)
                }
            }
            textPaint.alpha = 255
        } finally {
            android.os.Trace.endSection()
        }
    }

    fun showToolbar() {
        android.os.Trace.beginSection("VELORA.toolbar.show")
        try {
            isToolbarForced = true
            if (!isToolbarVisible) {
                isToolbarVisible = true
                invalidateTopBarLayer()
            }
            invalidate()
        } finally {
            android.os.Trace.endSection()
        }
    }

    fun showSuggestions(
        words: List<String>,
        hasActiveTyping: Boolean,
        forceSuggestions: Boolean = false
    ) {
        val nextWords = words.take(3)
        val wordsChanged = currentWords != nextWords
        if (wordsChanged) {
            // Candidate text is drawn live; keep the cached toolbar chrome intact.
            currentWords = nextWords
        }
        if (forceSuggestions) isToolbarForced = false
        val nextToolbarVisible = !(hasActiveTyping || forceSuggestions) || isToolbarForced
        val toolbarVisibilityChanged = isToolbarVisible != nextToolbarVisible
        if (toolbarVisibilityChanged) {
            isToolbarVisible = nextToolbarVisible
            invalidateTopBarLayer()
        }

        // Backspace/repeat can request the same suggestions many times.
        // Redraw only when visible pixels actually changed.
        if (toolbarVisibilityChanged || (wordsChanged && !nextToolbarVisible)) {
            invalidate()
        }
    }

    private fun invalidateTopBarLayer() {
        isTopBarLayerDirty = true
    }

    /** Cache top-bar text/icons separately from the frequently redrawn key layer. */
    private fun ensureTopBarLayer() {
        if (!isTopBarLayerDirty || width <= 0 || topBarHeight <= 0f) return
        android.os.Trace.beginSection("VELORA.toolbar.render")
        try {
            val bitmapWidth = width
            val bitmapHeight = topBarHeight.toInt().coerceAtLeast(1)
            try {
                var bitmap = topBarLayerBitmap
                if (bitmap == null || bitmap.isRecycled || bitmap.width != bitmapWidth || bitmap.height != bitmapHeight) {
                    android.os.Trace.beginSection("VELORA.toolbar.bitmap")
                    try {
                        bitmap?.recycle()
                        bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                        topBarLayerBitmap = bitmap
                        topBarLayerCanvas = Canvas(bitmap)
                    } finally {
                        android.os.Trace.endSection()
                    }
                }
                val readyBitmap = bitmap ?: return
                val layerCanvas = topBarLayerCanvas ?: Canvas(readyBitmap).also { topBarLayerCanvas = it }
                android.os.Trace.beginSection("VELORA.toolbar.draw")
                try {
                    drawTopBar(layerCanvas)
                } finally {
                    android.os.Trace.endSection()
                }
                isTopBarLayerDirty = false
            } catch (_: OutOfMemoryError) {
                topBarLayerBitmap?.recycle()
                topBarLayerBitmap = null
                topBarLayerCanvas = null
                isTopBarLayerDirty = true
            } catch (_: RuntimeException) {
                topBarLayerBitmap?.recycle()
                topBarLayerBitmap = null
                topBarLayerCanvas = null
                isTopBarLayerDirty = true
            }
        } finally {
            android.os.Trace.endSection()
        }
    }

    private fun findTopBarTarget(x: Float): Int {
        if (isToolbarVisible) {
            val horizontalPadding = 8f * density
            val availableWidth = (width.toFloat() - horizontalPadding * 2f).coerceAtLeast(1f)
            val itemWidth = availableWidth / toolCodes.size
            return ((x - horizontalPadding) / itemWidth).toInt()
                .takeIf { x >= horizontalPadding && x <= width - horizontalPadding }
                ?.coerceIn(0, toolCodes.lastIndex) ?: -1
        }

        val backWidth = 48f * density
        if (x <= backWidth) return 0
        val slotWidth = (width.toFloat() - backWidth).coerceAtLeast(1f) / 3f
        return (((x - backWidth) / slotWidth).toInt() + 1).coerceIn(1, 3)
    }

    private fun updatePreviewRect(key: KeySpec) {
        val previewW = (key.rect.width() * 1.45f).coerceAtMost((width - 4f * density).coerceAtLeast(1f))
        val previewH = (key.rect.height() * 1.15f).coerceAtMost((height - 4f * density).coerceAtLeast(1f))
        val margin = 3f * density
        val previewX = key.rect.centerX() - previewW / 2f
        val previewY = key.rect.top - previewH - margin
        val left = previewX.coerceIn(2f * density, (width - previewW - 2f * density).coerceAtLeast(2f * density))
        val top = previewY.coerceIn(2f * density, (height - previewH - 2f * density).coerceAtLeast(2f * density))
        previewRect.set(left, top, left + previewW, top + previewH)
    }

    private fun preparePreviewBubble(key: KeySpec) {
        updatePreviewRect(key)
        textPaint.typeface = keyTypeface
        textPaint.textSize = 28f * density
        previewTextPlacement = buildTextPlacement(getDisplayLabel(key), previewRect, textPaint)
        if (theme.isGlassStyle) ensurePopupBubbleShaders(previewRect)
    }

    private fun preparePressedKeyTextPlacement(key: KeySpec) {
        if (
            key.code == 32 || key.code == -1 || key.code == -4 || key.code == 10 ||
            KeyIconRenderer.hasVectorIcon(key.code)
        ) {
            pressedTextPlacement = null
            return
        }
        val label = getDisplayLabel(key)
        val longLabel = label.length > 2
        val size = if (isLandscape) {
            if (longLabel) 17f else 18f
        } else {
            if (longLabel) 14f else 21f
        }
        pressedTextRect.set(
            key.rect.left,
            key.rect.top,
            key.rect.right,
            key.rect.bottom - shadowOffset
        )
        textPaint.typeface = keyTypeface
        textPaint.textSize = size * density
        pressedTextPlacement = cachedKeyMetrics[key]?.placement
            ?: buildTextPlacement(label, pressedTextRect, textPaint)
    }

    private fun drawKeyPreview(canvas: Canvas) {
        val placement = previewTextPlacement ?: return
        previewShadowRect.set(
            previewRect.left,
            previewRect.top + 2f * density,
            previewRect.right,
            previewRect.bottom + 2f * density
        )
        shadowPaint.color = 0x55000000
        canvas.drawRoundRect(previewShadowRect, 8f * density, 8f * density, shadowPaint)

        drawPopupBubble(canvas, previewRect, 8f * density)

        textPaint.typeface = keyTypeface
        textPaint.color = theme.textColor
        drawPrecomputedMyanmarText(canvas, placement, textPaint)
    }

    private fun calculatePopupBounds(key: KeySpec) {
        popupItemRects.clear()
        popupTextPlacements.clear()
        val count = key.popup.size
        if (count == 0 || width <= 0 || height <= 0) {
            popupRect.setEmpty()
            return
        }
        val edge = (4f * density).coerceAtMost(width / 4f)
        val padding = (4f * density).coerceAtMost(height / 8f)
        val itemW = minOf(38f * density, ((width - edge * 2f - padding * 2f) / count).coerceAtLeast(1f))
        val itemH = minOf(44f * density, (height - padding * 2f - edge * 2f).coerceAtLeast(1f))
        val totalW = count * itemW + padding * 2f
        val totalH = itemH + padding * 2f
        val minLeft = edge
        val maxLeft = (width - totalW - edge).coerceAtLeast(minLeft)
        val left = (key.rect.centerX() - totalW / 2f).coerceIn(minLeft, maxLeft)

        val aboveBottom = key.rect.top - edge
        val proposedTop = if (aboveBottom - totalH >= edge) {
            aboveBottom - totalH
        } else {
            key.rect.bottom + edge
        }
        val top = proposedTop.coerceIn(edge, (height - totalH - edge).coerceAtLeast(edge))
        val bottom = (top + totalH).coerceAtMost(height - edge)
        popupRect.set(left, top, left + totalW, bottom)
        if (theme.isGlassStyle) ensurePopupBubbleShaders(popupRect)

        val actualItemHeight = ((bottom - top) - padding * 2f).coerceAtLeast(1f)
        for (i in 0 until count) {
            val itemLeft = left + padding + i * itemW
            val itemRect = RectF(itemLeft, top + padding, itemLeft + itemW, top + padding + actualItemHeight)
            popupItemRects.add(itemRect)
            textPaint.typeface = keyTypeface
            textPaint.textSize = 18f * density
            popupTextPlacements.add(buildTextPlacement(key.popup[i], itemRect, textPaint))
        }
    }

    private fun drawPopupOverlay(canvas: Canvas, key: KeySpec) {
        popupShadowRect.set(
            popupRect.left,
            popupRect.top + 2f * density,
            popupRect.right,
            popupRect.bottom + 2f * density
        )
        shadowPaint.color = 0x66000000
        canvas.drawRoundRect(popupShadowRect, 8f * density, 8f * density, shadowPaint)

        drawPopupBubble(canvas, popupRect, 8f * density)

        for (i in key.popup.indices) {
            val itemRect = popupItemRects[i]
            val isSelected = i == selectedPopupIndex

            if (isSelected) {
                keyPaint.color = theme.actionReturnBgColor
                canvas.drawRoundRect(itemRect, 6f * density, 6f * density, keyPaint)
                textPaint.color = 0xFFFFFFFF.toInt()
            } else {
                textPaint.color = theme.textColor
            }

            textPaint.typeface = keyTypeface
            val placement = popupTextPlacements.getOrNull(i) ?: continue
            drawPrecomputedMyanmarText(canvas, placement, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        android.os.Trace.beginSection("VELORA.touch.event")
        try {
            if (event.y <= topBarHeight || topBarPressedTarget >= 0) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        topBarPressedToolbar = isToolbarVisible
                        topBarPressedTarget = findTopBarTarget(event.x)
                    }
                    MotionEvent.ACTION_MOVE -> Unit
                    MotionEvent.ACTION_UP -> {
                        val target = findTopBarTarget(event.x)
                        if (target >= 0 && target == topBarPressedTarget &&
                            topBarPressedToolbar == isToolbarVisible
                        ) {
                            KeyFeedbackManager.performFeedback(this, 32)
                            if (isToolbarVisible) {
                                toolCodes.getOrNull(target)?.let { onToolbarAction?.invoke(it) }
                            } else if (target == 0) {
                                showToolbar()
                            } else {
                                currentWords.getOrNull(target - 1)
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { onCandidateSelected?.invoke(it) }
                            }
                        }
                        topBarPressedTarget = -1
                        performClick()
                    }
                    MotionEvent.ACTION_CANCEL -> topBarPressedTarget = -1
                }
                return true
            }

            when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findKey(event.x, event.y)
                pressedKey = hit
                primaryPointerId = event.getPointerId(0)
                storeActivePointer(primaryPointerId, hit)
                longPressHandler.removeCallbacks(hidePreviewRunnable)
                previewKey = if (hit != null && !hit.isSpecial && hit.code != 32) hit else null
                if (hit != null) {
                    preparePressedKeyShaders(hit)
                    preparePressedKeyTextPlacement(hit)
                } else {
                    pressedTextPlacement = null
                }
                previewKey?.let(::preparePreviewBubble) ?: run { previewTextPlacement = null }
                activePopupKey = null
                isTrackpadMode = false
                lastTouchX = event.x
                trackpadRemainder = 0f
                longPressHandler.removeCallbacks(longPressRunnable)
                longPressHandler.removeCallbacks(spaceLongPressRunnable)
                longPressHandler.removeCallbacks(backspaceRepeatRunnable)
                if (hit?.code == 32) longPressHandler.postDelayed(spaceLongPressRunnable, 280L)
                didBackspaceRepeat = false
                if (hit?.code == -5) {
                    longPressHandler.postDelayed(backspaceRepeatRunnable, 400L)
                }
                if (hit != null) {
                    KeyFeedbackManager.performFeedback(this, hit.code)
                    if (hit.popup.isNotEmpty()) {
                        longPressHandler.postDelayed(longPressRunnable, 260L)
                    }
                }
                invalidate()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                val pointerKey = findKey(event.getX(pointerIndex), event.getY(pointerIndex))
                storeActivePointer(pointerId, pointerKey)
                if (pointerKey != null) {
                    KeyFeedbackManager.performFeedback(this, pointerKey.code)
                }
                invalidate()
            }

            MotionEvent.ACTION_MOVE -> {
                for (pointerIndex in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(pointerIndex)
                    if (pointerId != primaryPointerId) {
                        val currentSlot = findActivePointerSlot(pointerId)
                        val currentKey = if (currentSlot >= 0) activePointerKeys[currentSlot] else null
                        storeActivePointer(
                            pointerId,
                            findKey(event.getX(pointerIndex), event.getY(pointerIndex), currentKey)
                        )
                    }
                }
                if (isTrackpadMode) {
                    trackpadRemainder += event.x - lastTouchX
                    lastTouchX = event.x
                    val steps = (trackpadRemainder / trackpadStepPx).toInt()
                    if (steps != 0) {
                        onCursorMove?.invoke(steps)
                        trackpadRemainder -= steps * trackpadStepPx
                    }
                    return true
                }
                if (pressedKey?.code == 32 && abs(event.x - lastTouchX) > 8f * density) {
                    longPressHandler.removeCallbacks(spaceLongPressRunnable)
                }
                lastTouchX = event.x
                val popupKey = activePopupKey
                if (popupKey != null) {
                    var closestIdx = 0
                    var minDist = Float.MAX_VALUE
                    for (i in popupItemRects.indices) {
                        val dist = abs(event.x - popupItemRects[i].centerX())
                        if (dist < minDist) {
                            minDist = dist
                            closestIdx = i
                        }
                    }
                    if (closestIdx != selectedPopupIndex) {
                        selectedPopupIndex = closestIdx
                        invalidate()
                    }
                } else {
                    val hit = findKey(event.x, event.y, pressedKey)
                    if (hit !== pressedKey) {
                        longPressHandler.removeCallbacks(longPressRunnable)
                        previewKey = if (hit != null && !hit.isSpecial && hit.code != 32) hit else null
                        pressedKey = hit
                        if (hit != null) {
                            preparePressedKeyShaders(hit)
                            preparePressedKeyTextPlacement(hit)
                        } else {
                            pressedTextPlacement = null
                        }
                        previewKey?.let(::preparePreviewBubble) ?: run { previewTextPlacement = null }
                        if (hit != null && hit.popup.isNotEmpty()) {
                            longPressHandler.postDelayed(longPressRunnable, 260L)
                        }
                        invalidate()
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                val slot = findActivePointerSlot(pointerId)
                val liftedKey = if (slot >= 0) activePointerKeys[slot]
                    else findKey(event.getX(pointerIndex), event.getY(pointerIndex))
                if (pointerId != primaryPointerId) {
                    if (activePopupKey == null && liftedKey != null) commitRolloverKey(liftedKey)
                    clearActivePointer(pointerId)
                } else {
                    longPressHandler.removeCallbacks(longPressRunnable)
                    longPressHandler.removeCallbacks(spaceLongPressRunnable)
                    longPressHandler.removeCallbacks(backspaceRepeatRunnable)
                    if (!isTrackpadMode && activePopupKey == null && pressedKey != null) {
                        commitRolloverKey(pressedKey!!)
                    }
                    clearActivePointer(pointerId)
                    var nextSlot = -1
                    for (i in activePointerIds.indices) {
                        if (activePointerIds[i] != MotionEvent.INVALID_POINTER_ID) {
                            nextSlot = i
                            break
                        }
                    }
                    primaryPointerId = if (nextSlot >= 0) activePointerIds[nextSlot] else MotionEvent.INVALID_POINTER_ID
                    pressedKey = if (nextSlot >= 0) activePointerKeys[nextSlot] else null
                    activePopupKey = null
                    pressedTextPlacement = null
                    previewKey = pressedKey?.takeIf { !it.isSpecial && it.code != 32 }
                    pressedKey?.let {
                        preparePressedKeyShaders(it)
                        preparePressedKeyTextPlacement(it)
                    }
                    previewKey?.let(::preparePreviewBubble) ?: run { previewTextPlacement = null }
                }
                invalidate()
            }

            MotionEvent.ACTION_UP -> {
                longPressHandler.removeCallbacks(longPressRunnable)
                longPressHandler.removeCallbacks(spaceLongPressRunnable)
                longPressHandler.removeCallbacks(backspaceRepeatRunnable)
                val wasTrackpad = isTrackpadMode
                isTrackpadMode = false
                val popupKey = activePopupKey
                if (popupKey != null) {
                    val chosen = popupKey.popup.getOrNull(selectedPopupIndex)
                    if (chosen != null) {
                        onPopupCommitted?.invoke(chosen)
                    }
                } else if (!wasTrackpad) {
                    pressedKey?.let { key ->
                        when (key.code) {
                            -100 -> {
                                val (_, resolvedTheme) = KeyboardPrefs.cycleNextThemeMode(context)
                                theme = resolvedTheme
                            }
                            -1 -> {
                                if (onShiftTapped != null) {
                                    onShiftTapped?.invoke()
                                } else {
                                    shiftState = if (shiftState == ShiftState.OFF) ShiftState.SHIFTED else ShiftState.OFF
                                }
                            }
                            -4 -> onKeyTriggered?.invoke(key, isShifted)
                            -5 -> {
                                if (!didBackspaceRepeat) {
                                    onKeyTriggered?.invoke(key, isShifted)
                                }
                                Unit
                            }
                            else -> {
                                onKeyTriggered?.invoke(key, isShifted)
                                if (!key.isSpecial && key.code != 32) {
                                    resetShiftAfterKeyPress()
                                }
                                Unit
                            }
                        }
                    }
                }
                pressedKey = null
                pressedTextPlacement = null
                clearAllActivePointers()
                didBackspaceRepeat = false
                longPressHandler.removeCallbacks(hidePreviewRunnable)
                longPressHandler.postDelayed(hidePreviewRunnable, 90L)
                activePopupKey = null
                invalidate()
            }

            MotionEvent.ACTION_CANCEL -> {
                longPressHandler.removeCallbacks(longPressRunnable)
                longPressHandler.removeCallbacks(spaceLongPressRunnable)
                longPressHandler.removeCallbacks(backspaceRepeatRunnable)
                isTrackpadMode = false
                pressedKey = null
                pressedTextPlacement = null
                clearAllActivePointers()
                didBackspaceRepeat = false
                longPressHandler.removeCallbacks(hidePreviewRunnable)
                longPressHandler.postDelayed(hidePreviewRunnable, 90L)
                activePopupKey = null
                invalidate()
            }
            }
            return true
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logTouch(
                "IosKeyboardView touch failure action=${event.actionMasked} key=${pressedKey?.label ?: "none"}",
                error
            )
            ErrorDiagnostic.record(
                context,
                "TOUCH action=${event.actionMasked} key=${pressedKey?.label ?: "none"}",
                error
            )
            pressedKey = null
            activePopupKey = null
            invalidate()
            return true
        } finally {
            android.os.Trace.endSection()
        }
    }

    private fun findActivePointerSlot(pointerId: Int): Int {
        for (i in activePointerIds.indices) if (activePointerIds[i] == pointerId) return i
        return -1
    }

    private fun storeActivePointer(pointerId: Int, key: KeySpec?) {
        var slot = findActivePointerSlot(pointerId)
        if (slot < 0) {
            for (i in activePointerIds.indices) {
                if (activePointerIds[i] == MotionEvent.INVALID_POINTER_ID) {
                    slot = i
                    break
                }
            }
        }
        if (slot >= 0) {
            activePointerIds[slot] = pointerId
            activePointerKeys[slot] = key
        }
    }

    private fun clearActivePointer(pointerId: Int) {
        val slot = findActivePointerSlot(pointerId)
        if (slot >= 0) {
            activePointerIds[slot] = MotionEvent.INVALID_POINTER_ID
            activePointerKeys[slot] = null
        }
    }

    private fun clearAllActivePointers() {
        for (i in activePointerIds.indices) {
            activePointerIds[i] = MotionEvent.INVALID_POINTER_ID
            activePointerKeys[i] = null
        }
        primaryPointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun commitRolloverKey(key: KeySpec) {
        when (key.code) {
            -100 -> {
                val (_, resolvedTheme) = KeyboardPrefs.cycleNextThemeMode(context)
                theme = resolvedTheme
            }
            -1 -> {
                if (onShiftTapped != null) onShiftTapped?.invoke()
                else shiftState = if (shiftState == ShiftState.OFF) ShiftState.SHIFTED else ShiftState.OFF
            }
            else -> {
                onKeyTriggered?.invoke(key, isShifted)
                if (!key.isSpecial && key.code != 32) resetShiftAfterKeyPress()
            }
        }
    }

    /**
     * Soft hit testing keeps the visible key geometry unchanged while accepting
     * light touches just inside the gaps. Expanded hit regions stay smaller than
     * half the normal key gap, so neighboring character keys do not overlap.
     */
    private fun findKey(x: Float, y: Float, preferredKey: KeySpec? = null): KeySpec? {
        android.os.Trace.beginSection("VELORA.touch.hit_test")
        try {
            return findKeyInternal(x, y, preferredKey)
        } finally {
            android.os.Trace.endSection()
        }
    }

    private fun findKeyInternal(
        x: Float,
        y: Float,
        preferredKey: KeySpec? = null
    ): KeySpec? {
        val rows = layoutSpec?.rows ?: return null

        // Rows occupy fixed vertical bands. Skip unrelated rows before inspecting
        // their keys, keeping the touch path allocation-free.
        for (rowIndex in rows.indices) {
            if (rowIndex >= rowHitTops.size || rowIndex >= rowHitBottoms.size) continue
            if (y < rowHitTops[rowIndex] || y > rowHitBottoms[rowIndex]) continue
            val row = rows[rowIndex]
            // A real key face always wins over any soft-touch or lock region.
            for (key in row) {
                if (isShifted && key.hideWhenShifted) continue
                if (key.rect.contains(x, y)) return key
            }
        }

        // Small movement around the currently pressed key should not cause
        // accidental rollover while the finger is still in the inter-key gap.
        val lockSlop = 2.5f * density
        if (preferredKey != null &&
            !(isShifted && preferredKey.hideWhenShifted) &&
            x >= preferredKey.rect.left - lockSlop &&
            x <= preferredKey.rect.right + lockSlop &&
            y >= preferredKey.rect.top - lockSlop &&
            y <= preferredKey.rect.bottom + lockSlop
        ) {
            return preferredKey
        }

        // Accept a gentle edge touch, but keep the expansion conservative so
        // adjacent keys remain separated. Choose the nearest eligible key.
        val hitSlop = 1.5f * density
        var bestKey: KeySpec? = null
        var bestDistance = Float.MAX_VALUE
        for (rowIndex in rows.indices) {
            if (rowIndex >= rowHitTops.size || rowIndex >= rowHitBottoms.size) continue
            if (y < rowHitTops[rowIndex] - hitSlop ||
                y > rowHitBottoms[rowIndex] + hitSlop
            ) continue
            val row = rows[rowIndex]
            for (key in row) {
                if (isShifted && key.hideWhenShifted) continue
                val rect = key.rect
                if (x < rect.left - hitSlop || x > rect.right + hitSlop ||
                    y < rect.top - hitSlop || y > rect.bottom + hitSlop
                ) continue

                val dx = when {
                    x < rect.left -> rect.left - x
                    x > rect.right -> x - rect.right
                    else -> 0f
                }
                val dy = when {
                    y < rect.top -> rect.top - y
                    y > rect.bottom -> y - rect.bottom
                    else -> 0f
                }
                val distance = dx * dx + dy * dy
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestKey = key
                }
            }
        }
        return bestKey
    }

    override fun onDetachedFromWindow() {
        longPressHandler.removeCallbacksAndMessages(null)
        staticLayerBitmap?.recycle()
        staticLayerBitmap = null
        staticLayerCanvas = null
        staticLayerValid = false
        pressedShaderCache.clear()
        topBarLayerBitmap?.recycle()
        topBarLayerBitmap = null
        topBarLayerCanvas = null
        isTopBarLayerDirty = true
        super.onDetachedFromWindow()
    }
}
