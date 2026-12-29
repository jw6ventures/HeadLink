package com.jw6ventures.headlink

/** What a weather view has to show, before [WeatherSpace] says what there is room for. */
data class WeatherParts(
    /** An alert's strip along the top. */
    val strip: Boolean,
    /** The condition and the feels-like line, those there are. */
    val lines: Int,
    val hours: Boolean,
    /** Any hour has a rain line under its temperature. */
    val rain: Boolean,
    /** Lines the place and age want, and their size. */
    val placeLines: Int,
    val placeSize: Float,
)

/**
 * How the weather view divides [height] pixels, with every line at the floor or above it.
 *
 * The bottom is laid out first and the "Now" block takes what is left. Where the floor leaves
 * that less than its temperature needs, the view shows less ([lesser]).
 *
 * Pure Kotlin with no Android API, so it is host-tested.
 */
class WeatherSpace private constructor(
    private val text: TextSize.Scale,
    private val height: Int,
    /** The height sizes are a share of: a view too short for its hours is sized as in a taller one. */
    private val h: Float,
    private val parts: WeatherParts,
) {
    val hours: Boolean get() = parts.hours
    val placeLines: Int get() = parts.placeLines
    val lines: Int get() = parts.lines

    val lineSize: TextSize = text.of(h * 0.085f)
    val lineStep: Float = lineSize.px * 1.2f

    val stripHeight: Float = if (parts.strip) maxOf(h * 0.12f, if (text.raises(h * 0.12f * STRIP_TEXT)) text.least * 1.3f else 0f) else 0f
    val stripSize: TextSize = text.of(stripHeight * STRIP_TEXT)

    private val hoursShare: Float = h * (if (parts.rain) ROW_SHARE_RAIN else ROW_SHARE)
    val hourSize: TextSize = text.of(hoursShare * (if (parts.rain) 0.2f else 0.24f))
    val hourTemperatureSize: TextSize = text.of(hoursShare * (if (parts.rain) 0.23f else 0.27f))
    val rainSize: TextSize = text.of(hoursShare * 0.18f)
    private val hoursRaised: Boolean = text.raises(hoursShare * (if (parts.rain) 0.2f else 0.24f))

    /** The hour row: a fixed share, or its lines and a glyph as tall as one of them. */
    val hoursHeight: Float = if (!hours) {
        0f
    } else {
        maxOf(hoursShare, (hourSize.px + hourTemperatureSize.px) * 1.2f + (if (parts.rain) rainSize.px * 1.1f else 0f) + GLYPH * text.least)
    }

    private val placeHeight: Float = if (parts.placeLines == 0) 0f else parts.placeSize * (parts.placeLines * 1.2f + 0.1f)

    /** Where each part starts or ends, from the view's top. */
    val hoursBottom: Float = height - placeHeight - h * 0.02f
    val hoursTop: Float = hoursBottom - hoursHeight
    val nowTop: Float = if (parts.strip) stripHeight + h * 0.025f else 0f

    private val nowRoom: Float = hoursTop - h * 0.03f - parts.lines * lineStep - nowTop

    /** The glyph's and the temperature's height: what is left, up to a third of the view. */
    val nowHeight: Float = nowRoom.coerceIn(0f, h * 0.34f)

    /**
     * How many of [count] hour cells go across [width] when the widest text of one is
     * [widest]: fewer where the floor raised them so far that two hours' texts would meet or
     * be cut, and all of them where it raised neither.
     */
    fun hoursShown(count: Int, width: Float, widest: Float): Int =
        if (hoursRaised) (width / widest).toInt().coerceIn(1, count) else count

    private val fits: Boolean get() = nowRoom * NOW_TEXT >= text.least

    companion object {
        /** The temperature's share of the "Now" block's height. */
        const val NOW_TEXT = 0.78f
        private const val STRIP_TEXT = 0.62f

        /** The hours' share of the height, and the larger one when any hour has a rain line. */
        private const val ROW_SHARE = 0.3f
        private const val ROW_SHARE_RAIN = 0.36f

        /** An hour's glyph is drawn at least this share of the floor tall. */
        private const val GLYPH = 0.9f

        /** Lines of [DashboardLayout.tileLineHeight] a view needs before it has room for its hours. */
        private const val HOURS_LINES = 3.6f

        /** The height a view's sizes are a share of. */
        fun sizedBy(layout: DashboardLayout, box: Box, hours: Boolean): Float =
            if (hours && !hoursFit(layout, box)) box.height * 1.6f else box.height.toFloat()

        private fun hoursFit(layout: DashboardLayout, box: Box): Boolean = box.height >= layout.tileLineHeight * HOURS_LINES

        fun of(layout: DashboardLayout, box: Box, parts: WeatherParts): WeatherSpace {
            val h = sizedBy(layout, box, parts.hours)
            val spaces = lesser(parts.copy(hours = parts.hours && hoursFit(layout, box))).map { WeatherSpace(layout.text, box.height, h, it) }
            return spaces.firstOrNull { it.fits } ?: spaces.last()
        }

        /**
         * [parts], then with less and less: the place on one line, the condition left out (the
         * glyph says it too), the hours instead of either, and then without them one by one.
         */
        private fun lesser(parts: WeatherParts): List<WeatherParts> {
            fun cut(from: WeatherParts) = listOf(from, from.copy(placeLines = minOf(from.placeLines, 1)))
            val short = parts.copy(placeLines = minOf(parts.placeLines, 1))
            val still = short.copy(hours = false)
            return cut(parts) + short.copy(lines = minOf(parts.lines, 1)) + cut(parts.copy(hours = false)) +
                still.copy(lines = minOf(parts.lines, 1)) + still.copy(lines = 0) + still.copy(lines = 0, placeLines = 0)
        }
    }
}
