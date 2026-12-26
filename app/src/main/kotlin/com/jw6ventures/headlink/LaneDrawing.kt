package com.jw6ventures.headlink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paints the turn card's lane row: a cell for each lane, its arrows branching from one stem.
 * The way the route takes is in the accent, everything else is dimmed, so a lane it does not
 * use is dim throughout. Where the cells go is [DashboardLayout.laneCell]'s.
 *
 * Strokes in the vocabulary of the maneuver icon beside it, and for its reason: no font has
 * to have the glyph.
 */
object LaneDrawing {
    fun draw(canvas: Canvas, paint: Paint, lanes: List<Lane>, cells: List<Box>, palette: DashboardPalette) {
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        lanes.forEachIndexed { i, lane ->
            if (i > 0) drawLine(canvas, paint, cells[i], palette.bubbleRim)
            drawLane(canvas, paint, lane, cells[i], palette)
        }
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
    }

    /** The line between [cell] and the lane to its left. */
    private fun drawLine(canvas: Canvas, paint: Paint, cell: Box, colour: Int) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        val half = maxOf(1f, cell.height / 40f) / 2
        val inset = cell.height * 0.12f
        canvas.drawRect(cell.x - half, cell.y + inset, cell.x + half, cell.bottom - inset, paint)
    }

    private fun drawLane(canvas: Canvas, paint: Paint, lane: Lane, cell: Box, palette: DashboardPalette) {
        val size = minOf(cell.width, cell.height).toFloat()
        // The stem moves away from the side the arrows reach to, so the lane stays in the middle of its cell.
        val reaches = lane.directions.map(::reach) + 0f
        val stem = cell.x + cell.width / 2f - (reaches.min() + reaches.max()) / 2 * size
        val arrow = Arrow(canvas, paint, stem, cell.y + cell.height / 2f, size)
        // The route's own last, over the stem it shares with the others.
        for (direction in lane.directions) if (direction != lane.taken) arrow.draw(direction, lowered(lane, direction), palette.dim)
        lane.taken?.let { arrow.draw(it, lowered(lane, it), palette.accent) }
    }

    /**
     * How far below its usual place [direction] leaves the stem of [lane], in sizes: arrows to
     * the same side are spread down it, the sharper the lower, so they stay apart.
     */
    private fun lowered(lane: Lane, direction: LaneDirection): Float {
        val side = lane.directions.filter { it.degrees * direction.degrees > 0 }.sortedBy { abs(it.degrees) }
        return if (side.size < 2) 0f else (side.indexOf(direction) - (side.size - 1) / 2f) * SPREAD
    }

    /** How far to the right of its stem [direction]'s arrow gets, in sizes. */
    private fun reach(direction: LaneDirection): Float = when (direction) {
        LaneDirection.U_TURN_LEFT -> -2 * U_RADIUS
        LaneDirection.U_TURN_RIGHT -> 2 * U_RADIUS
        else -> (BRANCH + HEAD_LENGTH) * sin(Math.toRadians(direction.degrees.toDouble())).toFloat()
    }

    /** One lane's arrows, from a stem at [x] in a square of [size] centred on [y]. */
    private class Arrow(val canvas: Canvas, val paint: Paint, val x: Float, val y: Float, val size: Float) {
        private val foot = y + size * 0.42f

        /** Draws [direction], leaving the stem [lowered] sizes below where it does alone. */
        fun draw(direction: LaneDirection, lowered: Float, colour: Int) {
            paint.color = colour
            paint.strokeWidth = size * 0.1f
            when (direction) {
                LaneDirection.U_TURN_LEFT -> drawUTurn(-1, lowered)
                LaneDirection.U_TURN_RIGHT -> drawUTurn(1, lowered)
                else -> drawBranch(direction.degrees, lowered)
            }
        }

        private fun drawBranch(degrees: Int, lowered: Float) {
            val radians = Math.toRadians(degrees.toDouble())
            val dx = sin(radians).toFloat()
            val dy = -cos(radians).toFloat()
            // Straight on runs up to its head; a turn leaves the stem where its arrow comes out in the middle.
            val alone = when (abs(degrees)) {
                0 -> 0f
                45 -> 0.14f
                90 -> -0.02f
                else -> -0.12f
            }
            val fork = y + size * (alone + lowered)
            val branch = if (degrees == 0) size * 0.24f else size * BRANCH
            val endX = x + dx * branch
            val endY = fork + dy * branch
            stroke(Path().apply { moveTo(x, foot); lineTo(x, fork); lineTo(endX, endY) })
            head(endX, endY, dx, dy)
        }

        /** Up the stem, over the top and down on the [side] it turns to. */
        private fun drawUTurn(side: Int, lowered: Float) {
            val radius = size * U_RADIUS
            val top = y + size * (lowered * 2 - 0.14f)
            // Lowered, it has less room to come back down in.
            val end = y + size * (lowered + 0.02f)
            val farX = x + side * 2 * radius
            val centre = x + side * radius
            stroke(
                Path().apply {
                    moveTo(x, foot)
                    lineTo(x, top)
                    arcTo(RectF(centre - radius, top - radius, centre + radius, top + radius), if (side < 0) 0f else 180f, side * 180f)
                    lineTo(farX, end)
                },
            )
            head(farX, end, 0f, 1f)
        }

        private fun stroke(path: Path) {
            paint.style = Paint.Style.STROKE
            canvas.drawPath(path, paint)
        }

        /** The arrowhead, its base centred on ([baseX], [baseY]), pointing along ([dx], [dy]). */
        private fun head(baseX: Float, baseY: Float, dx: Float, dy: Float) {
            val length = size * HEAD_LENGTH
            val half = size * 0.15f
            paint.style = Paint.Style.FILL
            canvas.drawPath(
                Path().apply {
                    moveTo(baseX + dx * length, baseY + dy * length)
                    lineTo(baseX - dy * half, baseY + dx * half)
                    lineTo(baseX + dy * half, baseY - dx * half)
                    close()
                },
                paint,
            )
        }
    }

    /** Shares of the lane's square: a turn's branch, an arrowhead, a U-turn's bend, and the gap [lowered] leaves. */
    private const val BRANCH = 0.26f
    private const val HEAD_LENGTH = 0.2f
    private const val U_RADIUS = 0.13f
    private const val SPREAD = 0.28f
}
