package com.jw6ventures.headlink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Paints the speed limit badge over the map pane: a US speed limit sign in mph, the
 * red-ringed white disc in km/h. A sign is the same by day and by night, so it takes no
 * palette. Where everything on it goes is [SpeedLimitSign]'s.
 */
object SpeedLimitDrawing {
    private const val RING_RED = 0xFFC8102E.toInt()

    fun draw(canvas: Canvas, paint: Paint, text: TextSize.Scale, sign: SpeedLimitSign) {
        paint.style = Paint.Style.FILL
        when (sign.unit) {
            SpeedUnit.MPH -> drawPlate(canvas, paint, sign)
            SpeedUnit.KMH -> drawDisc(canvas, paint, sign.box, sign.border.toFloat())
        }
        val typeface = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.BLACK
        for (line in sign.lines) {
            paint.use(if (line.word) text.exempt(ExemptText.SIGN_WORDS, line.textSize) else text.of(line.textSize))
            canvas.drawText(line.text, sign.box.x + sign.box.width / 2f, line.baseline, paint)
        }
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    /** The white plate, the black border a margin inside its edge, and white again inside that. */
    private fun drawPlate(canvas: Canvas, paint: Paint, sign: SpeedLimitSign) {
        val box = sign.box
        val corner = box.width / 10f
        drawRounded(canvas, paint, box, 0, corner, Color.WHITE)
        drawRounded(canvas, paint, box, sign.margin, corner, Color.BLACK)
        drawRounded(canvas, paint, box, sign.margin + sign.border, corner, Color.WHITE)
    }

    /** [box] less [inset] on every side, its corners concentric with those of radius [corner] on the box itself. */
    private fun drawRounded(canvas: Canvas, paint: Paint, box: Box, inset: Int, corner: Float, colour: Int) {
        val radius = maxOf(0f, corner - inset)
        paint.color = colour
        canvas.drawRoundRect(
            (box.x + inset).toFloat(), (box.y + inset).toFloat(),
            (box.right - inset).toFloat(), (box.bottom - inset).toFloat(), radius, radius, paint,
        )
    }

    private fun drawDisc(canvas: Canvas, paint: Paint, box: Box, ring: Float) {
        val radius = box.width / 2f
        paint.color = RING_RED
        canvas.drawCircle(box.x + radius, box.y + radius, radius, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(box.x + radius, box.y + radius, radius - ring, paint)
    }
}
