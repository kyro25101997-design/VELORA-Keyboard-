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

    fun hasVectorIcon(code: Int): Boolean {
        return code in listOf(-1, -5, 10, -100, -101, -102, -103, -104, -105, -106, -107)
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
        isShifted: Boolean = false
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val s = minOf(9.5f * density, minOf(rect.width(), rect.height()) * 0.38f)

        strokePaint.color = color
        strokePaint.strokeWidth = 1.75f * density
        fillPaint.color = color

        when (code) {
            -1 -> drawShiftIcon(canvas, cx, cy, s, isShifted)
            -5 -> drawBackspaceIcon(canvas, rect, density)
            10 -> drawReturnIcon(canvas, cx, cy, s)
            -100 -> drawThemeIcon(canvas, cx, cy, s)
            -101 -> drawGlobeIcon(canvas, cx, cy, s)
            -102 -> drawHandwritingIcon(canvas, cx, cy, s)
            -103 -> drawEmojiIcon(canvas, cx, cy, s)
            -104 -> drawClipboardIcon(canvas, cx, cy, s)
            -105 -> drawMicIcon(canvas, cx, cy, s)
            -106 -> drawKeyboardIcon(canvas, cx, cy, s, density)
            -107 -> drawAppsGridIcon(canvas, cx, cy, s)
        }
    }

    private fun drawShiftIcon(canvas: Canvas, cx: Float, cy: Float, s: Float, filled: Boolean) {
        path.reset()
        path.moveTo(cx, cy - s)
        path.lineTo(cx + s * 0.95f, cy + s * 0.05f)
        path.lineTo(cx + s * 0.42f, cy + s * 0.05f)
        path.lineTo(cx + s * 0.42f, cy + s * 0.85f)
        path.lineTo(cx - s * 0.42f, cy + s * 0.85f)
        path.lineTo(cx - s * 0.42f, cy + s * 0.05f)
        path.lineTo(cx - s * 0.95f, cy + s * 0.05f)
        path.close()
        if (filled) canvas.drawPath(path, fillPaint) else canvas.drawPath(path, strokePaint)
    }

    private fun drawBackspaceIcon(canvas: Canvas, bounds: RectF, density: Float) {
        val w = bounds.width()
        val h = bounds.height()
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val iconW = w * 0.64f
        val iconH = h * 0.46f
        val left = cx - iconW / 2f
        val right = cx + iconW / 2f
        val top = cy - iconH / 2f
        val bottom = cy + iconH / 2f
        val tipWidth = iconH * 0.55f
        val cornerR = 2.5f * density

        path.reset()
        path.moveTo(left + tipWidth, top)
        path.lineTo(right - cornerR, top)
        path.quadTo(right, top, right, top + cornerR)
        path.lineTo(right, bottom - cornerR)
        path.quadTo(right, bottom, right - cornerR, bottom)
        path.lineTo(left + tipWidth, bottom)
        path.lineTo(left, cy)
        path.close()
        canvas.drawPath(path, strokePaint)

        val crossCenterX = left + tipWidth + ((right - (left + tipWidth)) * 0.48f)
        val crossRadius = iconH * 0.22f
        canvas.drawLine(
            crossCenterX - crossRadius, cy - crossRadius,
            crossCenterX + crossRadius, cy + crossRadius,
            strokePaint
        )
        canvas.drawLine(
            crossCenterX + crossRadius, cy - crossRadius,
            crossCenterX - crossRadius, cy + crossRadius,
            strokePaint
        )
    }

    private fun drawReturnIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val leftX = cx - s * 0.85f
        val rightX = cx + s * 0.85f
        val topY = cy - s * 0.45f
        val botY = cy + s * 0.25f
        path.reset()
        path.moveTo(rightX, topY)
        path.lineTo(rightX, botY)
        path.lineTo(leftX, botY)
        canvas.drawPath(path, strokePaint)
        val arrowSize = s * 0.36f
        path.reset()
        path.moveTo(leftX + arrowSize, botY - arrowSize)
        path.lineTo(leftX, botY)
        path.lineTo(leftX + arrowSize, botY + arrowSize)
        canvas.drawPath(path, strokePaint)
    }

    private fun drawThemeIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.88f
        canvas.drawCircle(cx, cy, r, strokePaint)
        val arcRect = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(arcRect, -90f, 180f, true, fillPaint)
    }

    private fun drawGlobeIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.92f
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawOval(RectF(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r), strokePaint)
        canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
    }

    private fun drawEmojiIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.92f
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawCircle(cx - r * 0.34f, cy - r * 0.22f, r * 0.1f, fillPaint)
        canvas.drawCircle(cx + r * 0.34f, cy - r * 0.22f, r * 0.1f, fillPaint)
        val smileRect = RectF(cx - r * 0.48f, cy - r * 0.35f, cx + r * 0.48f, cy + r * 0.52f)
        canvas.drawArc(smileRect, 20f, 140f, false, strokePaint)
    }

    private fun drawClipboardIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val w = s * 0.72f
        val h = s * 0.92f
        val board = RectF(cx - w, cy - h * 0.8f, cx + w, cy + h)
        canvas.drawRoundRect(board, s * 0.22f, s * 0.22f, strokePaint)
        val clip = RectF(cx - w * 0.45f, cy - h, cx + w * 0.45f, cy - h * 0.58f)
        canvas.drawRoundRect(clip, s * 0.12f, s * 0.12f, strokePaint)
        canvas.drawLine(cx - w * 0.45f, cy + h * 0.05f, cx + w * 0.45f, cy + h * 0.05f, strokePaint)
        canvas.drawLine(cx - w * 0.45f, cy + h * 0.45f, cx + w * 0.25f, cy + h * 0.45f, strokePaint)
    }

    private fun drawHandwritingIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s * 0.85f, cy + s * 0.75f)
        path.cubicTo(
            cx - s * 0.4f, cy + s * 0.25f,
            cx - s * 0.1f, cy + s * 0.95f,
            cx + s * 0.35f, cy + s * 0.55f
        )
        canvas.drawPath(path, strokePaint)
        path.reset()
        path.moveTo(cx - s * 0.2f, cy + s * 0.25f)
        path.lineTo(cx + s * 0.55f, cy - s * 0.85f)
        path.lineTo(cx + s * 0.85f, cy - s * 0.55f)
        path.lineTo(cx + s * 0.1f, cy + s * 0.55f)
        path.close()
        canvas.drawPath(path, strokePaint)
    }

    private fun drawMicIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val capW = s * 0.36f
        val capH = s * 0.58f
        val capsule = RectF(cx - capW, cy - s * 0.9f, cx + capW, cy + capH * 0.35f)
        canvas.drawRoundRect(capsule, capW, capW, strokePaint)
        val arcRect = RectF(cx - s * 0.65f, cy - s * 0.45f, cx + s * 0.65f, cy + s * 0.52f)
        canvas.drawArc(arcRect, 0f, 180f, false, strokePaint)
        canvas.drawLine(cx, cy + s * 0.52f, cx, cy + s * 0.9f, strokePaint)
        canvas.drawLine(cx - s * 0.38f, cy + s * 0.9f, cx + s * 0.38f, cy + s * 0.9f, strokePaint)
    }

    private fun drawKeyboardIcon(canvas: Canvas, cx: Float, cy: Float, s: Float, density: Float) {
        val bounds = RectF(cx - s * 1.15f, cy - s * 0.78f, cx + s * 1.15f, cy + s * 0.78f)
        val w = bounds.width() * 0.78f
        val h = bounds.height() * 0.56f
        val left = bounds.centerX() - (w / 2f)
        val top = bounds.centerY() - (h / 2f)
        val rect = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(rect, 3f * density, 3f * density, strokePaint)

        val dotY1 = top + h * 0.34f
        val dotY2 = top + h * 0.68f
        val stepX = w / 5f
        for (i in 1..4) {
            val dx = left + i * stepX
            canvas.drawPoint(dx, dotY1, strokePaint)
        }
        canvas.drawLine(left + w * 0.28f, dotY2, left + w * 0.72f, dotY2, strokePaint)
    }
    // Toolbar / Apps 4-Square Rounded Grid Icon (⊞)
    private fun drawAppsGridIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val gap = s * 0.16f
        val box = s * 0.58f
        val r = s * 0.16f

        canvas.drawRoundRect(RectF(cx - gap - box, cy - gap - box, cx - gap, cy - gap), r, r, strokePaint)
        canvas.drawRoundRect(RectF(cx + gap, cy - gap - box, cx + gap + box, cy - gap), r, r, strokePaint)
        canvas.drawRoundRect(RectF(cx - gap - box, cy + gap, cx - gap, cy + gap + box), r, r, strokePaint)
        canvas.drawRoundRect(RectF(cx + gap, cy + gap, cx + gap + box, cy + gap + box), r, r, strokePaint)
    }

}