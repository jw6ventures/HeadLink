package com.jw6ventures.headlink

import kotlin.math.hypot

/**
 * The speed limit badge on one frame: the number on it, whose [unit] gives it its shape, and
 * where it goes. Plain JVM, so the host tests check that it fits.
 */
data class SpeedLimitSign(val limit: Int, val unit: SpeedUnit, val box: Box) {
    /** The black border of the rectangle, or the red ring of the disc. */
    val border: Int
        get() = when (unit) {
            SpeedUnit.MPH -> maxOf(2, box.width / 14)
            SpeedUnit.KMH -> maxOf(3, box.width / 8)
        }

    /**
     * The number's text size: as large as fits inside the border, by the generous
     * [DashboardLayout.EM_PER_CHARACTER] width, and in the disc by the diagonal of the digits,
     * whose corners reach the ring first.
     */
    val textSize: Float
        get() {
            val ems = DashboardLayout.EM_PER_CHARACTER * limit.toString().length
            val fitted = when (unit) {
                SpeedUnit.MPH -> (box.width - 4 * border) / ems
                SpeedUnit.KMH -> (box.width - 2 * border) / hypot(ems, DIGIT_HEIGHT)
            }
            return minOf(fitted, box.height * 0.55f)
        }

    companion object {
        /** A digit's height, in ems. */
        const val DIGIT_HEIGHT = 0.72f

        /**
         * The badge in the map pane's top-right corner with its top edge at [top], which is
         * under the turn card while one is drawn. Half as tall again as a map bubble: larger
         * than a control, because it is read and not pressed, and still clear of the zoom
         * bubbles under the divided card at 726x480.
         */
        fun of(layout: DashboardLayout, limit: Int, unit: SpeedUnit, top: Int): SpeedLimitSign {
            val height = layout.bubbleSize * 3 / 2
            val width = if (unit == SpeedUnit.MPH) layout.bubbleSize * 5 / 4 else height
            return SpeedLimitSign(limit, unit, Box(layout.map.right - layout.margin - width, top, width, height))
        }
    }
}
