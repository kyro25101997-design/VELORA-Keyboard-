package com.velora.keyboard.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

object KeyIconRenderer {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val path = Path()
    private val shiftPath = Path()
    private val iconRectA = RectF()
    private val iconRectB = RectF()
    private val iconRectC = RectF()
    private val iconRectD = RectF()
    private val keyboardPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun hasVectorIcon(code: Int): Boolean {
        return code == -1 || code == -5 || code == 10 ||
            code == -100 || code == -101 || code == -102 ||
            code == -103 || code == -104 || code == -105 ||
            code == -106 || code == -107 || code == -108
    }

    fun createIconDrawable(context: Context, code: Int, color: Int, sizeDp: Float = 22f): Drawable {
        val density = context.resources.displayMetrics.density
        val safeSize = (sizeDp * density).toInt().coerceAtLeast((24f * density).toInt())
        val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pad = 3f * density
        val bounds = RectF(pad, pad, safeSize - pad, safeSize - pad)
        drawKeyIcon(canvas, code, bounds, color, density)
        return BitmapDrawable(context.resources, bitmap)
    }

    fun drawKeyIcon(
        canvas: Canvas,
        code: Int,
        rect: RectF,
        color: Int,
        density: Float,
        isShifted: Boolean = false,
        isCapsLocked: Boolean = false
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val toolbarIcon = code == -100 || code == -102 || code == -104 || code == -108
        val s = if (toolbarIcon) minOf(10f * density, minOf(rect.width(), rect.height()) * 0.5f)
            else minOf(9.5f * density, minOf(rect.width(), rect.height()) * 0.38f)

        strokePaint.color = color
        strokePaint.strokeWidth = 1.75f * density
        fillPaint.color = color

        when (code) {
            -1 -> drawShiftIcon(canvas, rect, color, isShifted, isCapsLocked)
            -5 -> drawBackspaceIcon(canvas, rect, color, density)
            10 -> drawReturnIcon(canvas, rect, color, density)
            -100 -> drawThemeIcon(canvas, cx, cy, s)
            -101 -> drawGlobeIcon(canvas, cx, cy, s)
            -102 -> drawHandwritingIcon(canvas, cx, cy, s)
            -103 -> drawEmojiIcon(canvas, cx, cy, s)
            -104 -> drawClipboardIcon(canvas, cx, cy, s)
            -105 -> drawMicIcon(canvas, cx, cy, s)
            -106 -> drawKeyboardIcon(canvas, rect, color, density)
            -107 -> drawAppsGridIcon(canvas, cx, cy, s)
            -108 -> drawPaliConjunctIcon(canvas, rect, color, density)
        }
    }

    private fun drawShiftIcon(
        canvas: Canvas,
        rect: RectF,
        color: Int,
        isActive: Boolean,
        isCapsLocked: Boolean
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val size = minOf(rect.width(), rect.height()) * 0.22f
        val verticalOffset = if (isCapsLocked) -size * 0.22f else 0f

        shiftPath.reset()
        shiftPath.moveTo(cx, cy - size + verticalOffset)
        shiftPath.lineTo(cx + size, cy + verticalOffset)
        shiftPath.lineTo(cx + size * 0.45f, cy + verticalOffset)
        shiftPath.lineTo(cx + size * 0.45f, cy + size * 0.85f + verticalOffset)
        shiftPath.lineTo(cx - size * 0.45f, cy + size * 0.85f + verticalOffset)
        shiftPath.lineTo(cx - size * 0.45f, cy + verticalOffset)
        shiftPath.lineTo(cx - size, cy + verticalOffset)
        shiftPath.close()

        strokePaint.color = color
        strokePaint.style = if (isActive || isCapsLocked) {
            Paint.Style.FILL_AND_STROKE
        } else {
            Paint.Style.STROKE
        }
        canvas.drawPath(shiftPath, strokePaint)

        if (isCapsLocked) {
            val barY = cy + size * 1.18f + verticalOffset
            val barHalfWidth = size * 0.45f
            strokePaint.style = Paint.Style.STROKE
            canvas.drawLine(cx - barHalfWidth, barY, cx + barHalfWidth, barY, strokePaint)
        }
        strokePaint.style = Paint.Style.STROKE
    }

    private fun drawBackspaceIcon(canvas: Canvas, bounds: RectF, color: Int, density: Float) {
        val w = 20f * density
        val h = 14f * density
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val left = cx - w / 2f
        val right = cx + w / 2f
        val top = cy - h / 2f
        val bottom = cy + h / 2f
        val tipW = 6.5f * density
        val r = 2.5f * density

        strokePaint.color = color
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.8f * density
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND

        path.reset()
        path.moveTo(left + tipW, top)
        path.lineTo(right - r, top)
        path.quadTo(right, top, right, top + r)
        path.lineTo(right, bottom - r)
        path.quadTo(right, bottom, right - r, bottom)
        path.lineTo(left + tipW, bottom)
        path.lineTo(left + (1.2f * density), cy + (1.2f * density))
        path.quadTo(left, cy, left + (1.2f * density), cy - (1.2f * density))
        path.close()
        canvas.drawPath(path, strokePaint)

        val bodyCenterX = left + tipW + (right - (left + tipW)) * 0.48f
        val crossR = 2.6f * density
        canvas.drawLine(bodyCenterX - crossR, cy - crossR, bodyCenterX + crossR, cy + crossR, strokePaint)
        canvas.drawLine(bodyCenterX + crossR, cy - crossR, bodyCenterX - crossR, cy + crossR, strokePaint)
    }

    private fun drawReturnIcon(canvas: Canvas, bounds: RectF, color: Int, density: Float) {
        val w = 18f * density
        val h = 11f * density
        val left = bounds.centerX() - w / 2f
        val right = bounds.centerX() + w / 2f
        val top = bounds.centerY() - h / 2f
        val bottom = bounds.centerY() + h / 2f
        val elbowY = bottom - h * 0.22f
        val cornerR = 3.5f * density

        strokePaint.color = color
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.85f * density
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND

        path.reset()
        path.moveTo(right, top)
        path.lineTo(right, elbowY - cornerR)
        path.quadTo(right, elbowY, right - cornerR, elbowY)
        path.lineTo(left, elbowY)
        canvas.drawPath(path, strokePaint)

        val arrowSize = h * 0.34f
        path.reset()
        path.moveTo(left + arrowSize, elbowY - arrowSize)
        path.lineTo(left, elbowY)
        path.lineTo(left + arrowSize, elbowY + arrowSize)
        canvas.drawPath(path, strokePaint)
    }

    private fun drawThemeIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.92f
        iconRectA.set(cx - r, cy - r, cx + r, cy + r)
        fillPaint.style = Paint.Style.FILL
        canvas.drawArc(iconRectA, -90f, 180f, true, fillPaint)
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.75f * (s / 10f)
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawLine(cx, cy - r + strokePaint.strokeWidth * 0.5f,
            cx, cy + r - strokePaint.strokeWidth * 0.5f, strokePaint)
    }

    private fun drawGlobeIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.92f
        canvas.drawCircle(cx, cy, r, strokePaint)
        iconRectA.set(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r)
        canvas.drawOval(iconRectA, strokePaint)
        canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
    }

    private fun drawEmojiIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.92f
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawCircle(cx - r * 0.34f, cy - r * 0.22f, r * 0.1f, fillPaint)
        canvas.drawCircle(cx + r * 0.34f, cy - r * 0.22f, r * 0.1f, fillPaint)
        iconRectA.set(cx - r * 0.48f, cy - r * 0.35f, cx + r * 0.48f, cy + r * 0.52f)
        canvas.drawArc(iconRectA, 20f, 140f, false, strokePaint)
    }

    private fun drawClipboardIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val w = s * 0.70f
        val h = s * 0.92f
        iconRectA.set(cx - w, cy - h, cx + w, cy + h)
        canvas.drawRoundRect(iconRectA, s * 0.20f, s * 0.20f, strokePaint)
        iconRectB.set(cx - w * 0.42f, cy - h - s * 0.04f, cx + w * 0.42f, cy - h * 0.52f)
        canvas.drawRoundRect(iconRectB, s * 0.16f, s * 0.16f, strokePaint)
        canvas.drawLine(cx - w * 0.43f, cy + h * 0.08f, cx + w * 0.43f, cy + h * 0.08f, strokePaint)
        canvas.drawLine(cx - w * 0.43f, cy + h * 0.48f, cx + w * 0.22f, cy + h * 0.48f, strokePaint)
    }

    private fun drawHandwritingIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s * 0.85f, cy + s * 0.82f)
        path.cubicTo(
            cx - s * 0.4f, cy + s * 0.30f,
            cx - s * 0.1f, cy + s * 0.98f,
            cx + s * 0.35f, cy + s * 0.72f
        )
        canvas.drawPath(path, strokePaint)
        path.reset()
        path.moveTo(cx - s * 0.2f, cy + s * 0.25f)
        path.lineTo(cx + s * 0.55f, cy - s * 0.95f)
        path.lineTo(cx + s * 0.85f, cy - s * 0.65f)
        path.lineTo(cx + s * 0.1f, cy + s * 0.75f)
        path.close()
        canvas.drawPath(path, strokePaint)
    }

    private fun drawMicIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val capW = s * 0.36f
        val capH = s * 0.58f
        iconRectA.set(cx - capW, cy - s * 0.9f, cx + capW, cy + capH * 0.35f)
        canvas.drawRoundRect(iconRectA, capW, capW, strokePaint)
        iconRectB.set(cx - s * 0.65f, cy - s * 0.45f, cx + s * 0.65f, cy + s * 0.52f)
        canvas.drawArc(iconRectB, 0f, 180f, false, strokePaint)
        canvas.drawLine(cx, cy + s * 0.52f, cx, cy + s * 0.9f, strokePaint)
        canvas.drawLine(cx - s * 0.38f, cy + s * 0.9f, cx + s * 0.38f, cy + s * 0.9f, strokePaint)
    }

    private fun drawKeyboardIcon(canvas: Canvas, bounds: RectF, color: Int, density: Float) {
        val w = 22f * density
        val h = 15f * density
        val left = bounds.centerX() - w / 2f
        val top = bounds.centerY() - h / 2f
        iconRectA.set(left, top, left + w, top + h)

        strokePaint.color = color
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.75f * density
        canvas.drawRoundRect(iconRectA, 3.5f * density, 3.5f * density, strokePaint)
        keyboardPillPaint.color = color
        val keyH = 1.7f * density
        val keyR = keyH / 2f

        val row1Y = top + h * 0.25f
        val r1W = w * 0.13f
        val r1Gap = (w - (r1W * 4f)) / 5f
        for (i in 0 until 4) {
            val kl = left + r1Gap + i * (r1W + r1Gap)
            iconRectB.set(kl, row1Y, kl + r1W, row1Y + keyH)
            canvas.drawRoundRect(iconRectB, keyR, keyR, keyboardPillPaint)
        }

        val row2Y = top + h * 0.48f
        val r2W = w * 0.15f
        val r2Gap = (w - (r2W * 3f)) / 4f
        for (i in 0 until 3) {
            val kl = left + r2Gap + i * (r2W + r2Gap)
            iconRectB.set(kl, row2Y, kl + r2W, row2Y + keyH)
            canvas.drawRoundRect(iconRectB, keyR, keyR, keyboardPillPaint)
        }

        val row3Y = top + h * 0.71f
        iconRectB.set(left + w * 0.24f, row3Y, left + w * 0.76f, row3Y + keyH)
        canvas.drawRoundRect(iconRectB, keyR, keyR, keyboardPillPaint)
    }


    private const val PALI_LABEL = "\u100B\u1039\u100C"
    private const val PALI_BASE_TEXT_SIZE = 100f
    private val paliPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT
        textSize = PALI_BASE_TEXT_SIZE
    }
    private val paliInkBounds = android.graphics.Rect().apply {
        paliPaint.getTextBounds(PALI_LABEL, 0, PALI_LABEL.length, this)
    }

    private fun drawPaliConjunctIcon(canvas: Canvas, bounds: RectF, color: Int, density: Float) {
        val size = minOf(bounds.width(), bounds.height()) * 0.9676f
        iconRectD.set(
            bounds.centerX() - size / 2f,
            bounds.centerY() - size / 2f,
            bounds.centerX() + size / 2f,
            bounds.centerY() + size / 2f
        )
        strokePaint.color = color
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.75f * density
        canvas.drawRoundRect(iconRectD, 4f * density, 4f * density, strokePaint)

        paliPaint.color = color
        paliPaint.textSize = size * 0.68f
        val inkScale = paliPaint.textSize / PALI_BASE_TEXT_SIZE
        canvas.drawText(
            PALI_LABEL,
            iconRectD.centerX() - paliInkBounds.exactCenterX() * inkScale,
            iconRectD.centerY() - paliInkBounds.exactCenterY() * inkScale,
            paliPaint
        )
    }

    // Toolbar / Apps 4-Square Rounded Grid Icon (⊞)
    private fun drawAppsGridIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val gap = s * 0.16f
        val box = s * 0.58f
        val r = s * 0.16f

        iconRectA.set(cx - gap - box, cy - gap - box, cx - gap, cy - gap)
        canvas.drawRoundRect(iconRectA, r, r, strokePaint)
        iconRectA.set(cx + gap, cy - gap - box, cx + gap + box, cy - gap)
        canvas.drawRoundRect(iconRectA, r, r, strokePaint)
        iconRectA.set(cx - gap - box, cy + gap, cx - gap, cy + gap + box)
        canvas.drawRoundRect(iconRectA, r, r, strokePaint)
        iconRectA.set(cx + gap, cy + gap, cx + gap + box, cy + gap + box)
        canvas.drawRoundRect(iconRectA, r, r, strokePaint)
    }

}