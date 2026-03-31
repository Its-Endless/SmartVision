package com.smartvision.app.face

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.smartvision.app.viewmodels.FaceResult

/**
 * Draws face bounding boxes on top of the CameraX PreviewView.
 * Uses normalized coordinates (0-1) from FaceRecognitionViewModel so that
 * boxes align correctly regardless of device resolution or camera rotation.
 *
 * Green with corner brackets = known person
 * Red with corner brackets   = unknown person
 */
class FaceOverlay @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var faces: List<FaceResult> = emptyList()

    private val GREEN = Color.parseColor("#00E676")
    private val RED   = Color.parseColor("#FF5252")

    private val boxPaint = Paint().apply {
        style       = Paint.Style.STROKE
        strokeWidth = 5f
        isAntiAlias = true
    }

    private val cornerPaint = Paint().apply {
        style       = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap   = Paint.Cap.SQUARE
        isAntiAlias = true
    }

    private val fillPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint().apply {
        textSize    = 38f
        typeface    = Typeface.DEFAULT_BOLD
        isAntiAlias = true
    }

    private val pillPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    fun setFaces(faceResults: List<FaceResult>) {
        faces = faceResults
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0 || faces.isEmpty()) return

        val W = width.toFloat()
        val H = height.toFloat()

        for (face in faces) {
            val left   = face.boxLeft   * W
            val top    = face.boxTop    * H
            val right  = face.boxRight  * W
            val bottom = face.boxBottom * H

            if (right <= left || bottom <= top) continue

            val color    = if (face.name != null) GREEN else RED
            val faceW    = right - left
            val faceH    = bottom - top
            val cornerLen= minOf(faceW, faceH) * 0.22f

            // Subtle fill
            fillPaint.color = Color.argb(35, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRect(left, top, right, bottom, fillPaint)

            // Thin border
            boxPaint.color = Color.argb(160, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRect(left, top, right, bottom, boxPaint)

            // Corner brackets (thick)
            cornerPaint.color = color

            // Top-left
            canvas.drawLine(left, top, left + cornerLen, top, cornerPaint)
            canvas.drawLine(left, top, left, top + cornerLen, cornerPaint)
            // Top-right
            canvas.drawLine(right - cornerLen, top, right, top, cornerPaint)
            canvas.drawLine(right, top, right, top + cornerLen, cornerPaint)
            // Bottom-left
            canvas.drawLine(left, bottom - cornerLen, left, bottom, cornerPaint)
            canvas.drawLine(left, bottom, left + cornerLen, bottom, cornerPaint)
            // Bottom-right
            canvas.drawLine(right - cornerLen, bottom, right, bottom, cornerPaint)
            canvas.drawLine(right, bottom - cornerLen, right, bottom, cornerPaint)

            // Label pill above the box
            val label = buildString {
                append(face.name ?: "Unknown")
                if (face.confidence > 0f) append("  ${(face.confidence * 100).toInt()}%")
            }
            val textW  = labelPaint.measureText(label)
            val textH  = labelPaint.textSize
            val padH   = 14f; val padV = 6f
            val pillL  = left
            val pillT  = (top - textH - padV * 2 - 6f).coerceAtLeast(0f)
            val pillR  = (pillL + textW + padH * 2).coerceAtMost(W)
            val pillB  = pillT + textH + padV * 2

            pillPaint.color = Color.argb(210, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRoundRect(pillL, pillT, pillR, pillB, 12f, 12f, pillPaint)

            labelPaint.color = if (face.name != null) Color.BLACK else Color.WHITE
            canvas.drawText(label, pillL + padH, pillB - padV, labelPaint)
        }
    }
}
