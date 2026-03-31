package com.smartvision.app.ml

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

class BoundingBoxOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var detections: List<DetectionResult> = emptyList()

    // Color per object category
    private fun colorForLabel(label: String): Int = when (label) {
        "person"                          -> Color.CYAN
        "car", "truck", "bus"             -> Color.RED
        "motorcycle", "bicycle"           -> Color.YELLOW
        "dog", "cat", "horse", "cow"      -> Color.GREEN
        "stairs", "door"                  -> Color.parseColor("#FF9800")  // orange
        "chair","couch","bed"             -> Color.parseColor("#9C27B0")  // purple
        "cell phone","laptop","tv"        -> Color.parseColor("#2196F3")  // blue
        else                              -> Color.WHITE
    }

    private val boxPaint = Paint().apply {
        style      = Paint.Style.STROKE
        strokeWidth = 5f
        isAntiAlias = true
    }

    private val fillPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint().apply {
        color      = Color.WHITE
        textSize   = 38f
        typeface   = Typeface.DEFAULT_BOLD
        isAntiAlias = true
        setShadowLayer(3f, 1f, 1f, Color.BLACK)
    }

    private val bgPaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    fun setDetections(results: List<DetectionResult>) {
        detections = results
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        val w = width.toFloat()
        val h = height.toFloat()

        for (det in detections) {
            val color = colorForLabel(det.label)
            val box   = det.boundingBox

            val left   = box.left   * w
            val top    = box.top    * h
            val right  = box.right  * w
            val bottom = box.bottom * h

            val bw = right - left
            val bh = bottom - top

            // 1. Semi-transparent filled rect
            fillPaint.color = Color.argb(30,
                Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRect(left, top, right, bottom, fillPaint)

            // 2. Full border rect
            boxPaint.color = color
            boxPaint.strokeWidth = 4f
            canvas.drawRect(left, top, right, bottom, boxPaint)

            // 3. Corner brackets — drawn thicker on top of the border
            val cornerLen = minOf(bw, bh) * 0.20f
            boxPaint.strokeWidth = 9f

            // Top-left
            canvas.drawLine(left,              top,              left + cornerLen, top,              boxPaint)
            canvas.drawLine(left,              top,              left,             top + cornerLen,  boxPaint)
            // Top-right
            canvas.drawLine(right - cornerLen, top,              right,            top,              boxPaint)
            canvas.drawLine(right,             top,              right,            top + cornerLen,  boxPaint)
            // Bottom-left
            canvas.drawLine(left,              bottom - cornerLen, left,           bottom,           boxPaint)
            canvas.drawLine(left,              bottom,           left + cornerLen, bottom,           boxPaint)
            // Bottom-right
            canvas.drawLine(right - cornerLen, bottom,           right,            bottom,           boxPaint)
            canvas.drawLine(right,             bottom - cornerLen, right,          bottom,           boxPaint)

            // 4. Label pill at top of box
            val conf  = (det.confidence * 100).toInt()
            val label = "${det.label}  $conf%"
            val tw    = labelPaint.measureText(label)
            val th    = labelPaint.textSize
            val padH  = 10f
            val padV  = 6f

            val pillLeft   = left
            val pillTop    = maxOf(top - th - padV * 2, 0f)
            val pillRight  = left + tw + padH * 2
            val pillBottom = pillTop + th + padV * 2

            bgPaint.color = Color.argb(200,
                Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRoundRect(pillLeft, pillTop, pillRight, pillBottom, 8f, 8f, bgPaint)

            // Label text — black on colored pill
            labelPaint.color = if (color == Color.YELLOW || color == Color.WHITE || color == Color.CYAN)
                Color.BLACK else Color.WHITE
            canvas.drawText(label, pillLeft + padH, pillBottom - padV, labelPaint)
            labelPaint.color = Color.WHITE // reset
        }
    }
}
