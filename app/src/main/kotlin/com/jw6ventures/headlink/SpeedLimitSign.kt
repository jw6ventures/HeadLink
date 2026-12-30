package com.jw6ventures.headlink

import kotlin.math.hypot

/**
 * One line of a sign's black text, centred across it: its size and its baseline in frame
 * coordinates, and whether it is one of the sign's small words and not its number.
 */
data class SignLine(val text: String, val textSize: Float, val baseline: Float, val word: Boolean)

/**
 * The speed limit badge on one frame: the number on it, whose [unit] gives it its shape, and
 * where it goes. Plain JVM, so the host tests check that it fits.
 */
data class SpeedLimitSign(
    val limit: Int,
    val unit: SpeedUnit,
    val box: Box,
    /** The US sign's words, a line each; one size fills the width with the longer. */
    val legend: List<String>,
) {
    /** The black border of the US sign, or the red ring of the disc. */
    val border: Int
        get() = when (unit) {
            SpeedUnit.MPH -> maxOf(2, box.width / 28)
            SpeedUnit.KMH -> maxOf(3, box.width / 8)
        }

    /** The plate's white margin outside the border, as on the US sign. The disc's ring is its edge. */
    val margin: Int
        get() = when (unit) {
            SpeedUnit.MPH -> border
            SpeedUnit.KMH -> 0
        }

    /** What the border or the ring leaves for the text. */
    val inner: Box
        get() {
            val inset = margin + border
            return Box(box.x + inset, box.y + inset, box.width - 2 * inset, box.height - 2 * inset)
        }

    /** What the sign says, from the top: SPEED, LIMIT and the number in mph, the number alone in km/h. */
    val lines: List<SignLine>
        get() = when (unit) {
            SpeedUnit.MPH -> usLines()
            SpeedUnit.KMH -> listOf(discLine())
        }

    /** The number's text size. */
    val textSize: Float get() = lines.last().textSize

    /**
     * The words fill the width between the border's sides, and the number what is left under
     * them, or the width when its digits reach that first. The same gap goes above, between
     * and below the lines. Widths are by the generous [DashboardLayout.EM_PER_CHARACTER].
     */
    private fun usLines(): List<SignLine> {
        val width = inner.width - 2f * border
        val gap = inner.height / 14f
        val wordSize = width / legend.maxOf(::ems)
        val wordHeight = DIGIT_HEIGHT * wordSize
        val words = legend.mapIndexed { i, word -> SignLine(word, wordSize, inner.y + (i + 1) * (gap + wordHeight), word = true) }

        val roomTop = words.last().baseline + gap
        val room = inner.bottom - gap - roomTop
        val number = limit.toString()
        val numberSize = minOf(width / ems(number), room / DIGIT_HEIGHT)
        return words + SignLine(number, numberSize, roomTop + (room + DIGIT_HEIGHT * numberSize) / 2, word = false)
    }

    /** As large as fits inside the ring by the diagonal of the digits, whose corners reach it first. */
    private fun discLine(): SignLine {
        val number = limit.toString()
        val size = minOf(inner.width / hypot(ems(number), DIGIT_HEIGHT), box.height * 0.55f)
        return SignLine(number, size, box.y + (box.height + DIGIT_HEIGHT * size) / 2f, word = false)
    }

    private fun ems(text: String): Float = DashboardLayout.EM_PER_CHARACTER * text.length

    companion object {
        /** The height of a digit, and of a capital, in ems. */
        const val DIGIT_HEIGHT = 0.72f

        /**
         * The badge in the map pane's top-right corner with its top edge at [top], which is
         * under the turn card while one is drawn. Half as tall again as a map bubble: larger
         * than a control, because it is read and not pressed. Smaller where, under a lane
         * row, that would reach into the bubbles on the right: on a third-width map at 1080p.
         */
        fun of(layout: DashboardLayout, limit: Int, unit: SpeedUnit, top: Int, words: DashboardWords): SpeedLimitSign {
            val full = layout.bubbleSize * 3 / 2
            val fits = !layout.laneRow || top + full <= layout.mapExpand.y
            val height = if (fits) full else maxOf(layout.bubbleSize * 3 / 4, layout.mapExpand.y - layout.margin - top)
            val width = if (unit == SpeedUnit.MPH) layout.bubbleSize * 5 / 4 * height / full else height
            val legend = listOf(words[DashboardWord.SIGN_SPEED], words[DashboardWord.SIGN_LIMIT])
            return SpeedLimitSign(limit, unit, Box(layout.map.right - layout.margin - width, top, width, height), legend)
        }
    }
}
