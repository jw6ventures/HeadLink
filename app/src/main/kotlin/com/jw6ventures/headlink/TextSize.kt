package com.jw6ventures.headlink

/** The only text on the dashboard the floor leaves alone (docs/dashboard.md, "Minimum text size"). */
enum class ExemptText {
    /** The map data's credit in the map pane's corner. */
    MAP_CREDIT,

    /** The traffic provider's credit over it. */
    TRAFFIC_CREDIT,

    /** SPEED and LIMIT on the US speed limit sign; its number is held to the floor. */
    SIGN_WORDS,
}

/**
 * A size the dashboard's text may be drawn at. Only a [Scale] makes one, so whatever a
 * drawing sets has been held to the floor; `DashboardTextTest` fails the build for a drawing
 * that sets a paint's text size any other way. Pure Kotlin, so host-tested.
 */
class TextSize private constructor(
    val px: Float,
    /** The text the floor does not apply to that this size is for, if it is for one. */
    val exempt: ExemptText? = null,
) {

    /** The sizes for a content rectangle [contentHeight] tall with the floor at [floor]. */
    class Scale(contentHeight: Int, floor: TextFloor) {
        /** The floor in pixels. */
        val least: Float = floor.pixels(contentHeight)

        /** [wanted], or the floor where that is larger. */
        fun of(wanted: Float): TextSize = TextSize(maxOf(wanted, least))

        /** Whether text designed at [wanted] is drawn larger than that. */
        fun raises(wanted: Float): Boolean = wanted < least

        /**
         * What text [measured] wide at [from] is brought down to for [room]: to [slack] of the
         * exact ratio, since width does not scale quite linearly with size, and to no less than
         * [share] of [from] nor the floor. What is still too wide is the caller's to cut.
         */
        @JvmOverloads
        fun shrunk(from: Float, measured: Float, room: Float, slack: Float = 0.95f, share: Float = 0f): TextSize =
            if (measured <= room || measured <= 0f) of(from) else of(from * maxOf(share, room / measured * slack))

        /** [px] as it is, for one of the texts the floor does not apply to. */
        fun exempt(text: ExemptText, px: Float): TextSize = TextSize(px, text)

        /**
         * [lines], from the top, between [top] and [bottom]: where they were designed to be
         * unless the floor made them collide or leave the space, and then moved no more than that takes.
         * Lines with no room at all are left out from the last, but never the first.
         */
        fun stack(top: Float, bottom: Float, vararg lines: TextLine): List<PlacedLine> {
            val designed = lines.map { PlacedLine(of(it.wanted), it.baseline) }
            if (lines.none { raises(it.wanted) } || clear(top, bottom, designed)) return designed
            var shown = designed
            while (shown.size > 1 && shown.sumOf { heightOf(it.size).toDouble() } > bottom - top) shown = shown.dropLast(1)
            return raisedInto(bottom, loweredClear(top, shown))
        }

        /** [lines] with each lowered as far as clears the one over it, the first under [top]. */
        private fun loweredClear(top: Float, lines: List<PlacedLine>): List<PlacedLine> {
            var free = top
            return lines.map { line ->
                val baseline = maxOf(line.baseline, free + ASCENT * line.size.px)
                free = baseline + DESCENT * line.size.px
                PlacedLine(line.size, baseline)
            }
        }

        /** [lines] with each raised as far as clears the one under it, the last over [bottom]. */
        private fun raisedInto(bottom: Float, lines: List<PlacedLine>): List<PlacedLine> {
            var free = bottom
            return lines.asReversed().map { line ->
                val baseline = minOf(line.baseline, free - DESCENT * line.size.px)
                free = baseline - ASCENT * line.size.px
                PlacedLine(line.size, baseline)
            }.asReversed()
        }

        private fun clear(top: Float, bottom: Float, lines: List<PlacedLine>): Boolean {
            var free = top
            for (line in lines) {
                if (line.baseline - ASCENT * line.size.px < free) return false
                free = line.baseline + DESCENT * line.size.px
            }
            return free <= bottom
        }
    }

    companion object {
        /** How far letters reach over and under the baseline, in ems of the platform's sans-serif. */
        const val ASCENT = 0.75f
        const val DESCENT = 0.22f

        /** The height a line of [size] cannot do without. */
        fun heightOf(size: TextSize): Float = (ASCENT + DESCENT) * size.px
    }
}

/** A line as designed: its size before the floor, and its baseline. */
class TextLine(val wanted: Float, val baseline: Float)

/** A line as [TextSize.Scale.stack] placed it. */
class PlacedLine(val size: TextSize, val baseline: Float)
