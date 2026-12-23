package com.jw6ventures.headlink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Paints the speed limit badge over the map pane: a US speed limit sign's white rectangle
 * with a black border in mph, the red-ringed white disc in km/h. A sign is the same by day
 * and by night, so it takes no palette.
 */
object SpeedLimitDrawing {
    private const val RING_RED = 0xFFC8102E.toInt()

    fun draw(canvas: Canvas, paint: Paint, sign: SpeedLimitSign) {
        val box = sign.box
        paint.style = Paint.Style.FILL
        when (sign.unit) {
            SpeedUnit.MPH -> drawRectangle(canvas, paint, box, sign.border.toFloat())
            SpeedUnit.KMH -> drawDisc(canvas, paint, box, sign.border.toFloat())
        }
        val typeface = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.BLACK
        paint.textSize = sign.textSize
        val baseline = box.y + (box.height + SpeedLimitSign.DIGIT_HEIGHT * sign.textSize) / 2f
        canvas.drawText(sign.limit.toString(), box.x + box.width / 2f, baseline, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    private fun drawRectangle(canvas: Canvas, paint: Paint, box: Box, border: Float) {
        val corner = box.width / 10f
        paint.color = Color.BLACK
        canvas.drawRoundRect(box.x.toFloat(), box.y.toFloat(), box.right.toFloat(), box.bottom.toFloat(), corner, corner, paint)
        paint.color = Color.WHITE
        val inner = maxOf(0f, corner - border)
        canvas.drawRoundRect(box.x + border, box.y + border, box.right - border, box.bottom - border, inner, inner, paint)
    }

    private fun drawDisc(canvas: Canvas, paint: Paint, box: Box, ring: Float) {
        val radius = box.width / 2f
        paint.color = RING_RED
        canvas.drawCircle(box.x + radius, box.y + radius, radius, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(box.x + radius, box.y + radius, radius - ring, paint)
    }
}
