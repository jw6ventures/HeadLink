package com.jw6ventures.headlink

/** What a weather view has to show, before [WeatherSpace] says what there is room for. */
data class WeatherParts(
    /** An alert's strip along the top. */
    val strip: Boolean,
    /** The condition's line, and the one with the feels-like temperature and the day's high and low. */
    val condition: Boolean,
    val detail: Boolean,
    val hours: Boolean,
    /** Any hour has a rain line under its temperature. */
    val rain: Boolean,
    /** Lines the place and age want, and their size. */
    val placeLines: Int,
    val placeSize: Float,
    /** The height the place and age were designed to take, before the floor raised them. */
    val placeDesigned: Float,
) {
    val lines: Int get() = (if (condition) 1 else 0) + (if (detail) 1 else 0)

    /** The reading alone. */
    fun bare(): WeatherParts = copy(condition = false, detail = false, hours = false, placeLines = 0)
}

/**
 * How the weather view divides [height] pixels, with every line at the floor or above it.
 *
 * The temperature is far above any floor, so it keeps the size it was designed at, and the lines
 * the floor raised find their room elsewhere: first between them, then by showing less, the
 * feels-like line first ([of]). It is made smaller only before the hours would go.
 *
 * Pure Kotlin with no Android API, so it is host-tested.
 */
class WeatherSpace private constructor(
    private val text: TextSize.Scale,
    private val height: Int,
    /** The height sizes are a share of: a view too short for its hours is sized as in a taller one. */
    private val h: Float,
    private val parts: WeatherParts,
    /** The "Now" block's height before the floor. */
    private val designedNow: Float,
    /** The air around the raised lines: 1 as designed, 0 as close as their letters allow. */
    private val air: Float,
) {
    val hours: Boolean get() = parts.hours
    val rain: Boolean get() = parts.rain
    val placeLines: Int get() = parts.placeLines
    val condition: Boolean get() = parts.condition
    val detail: Boolean get() = parts.detail

    /** From one of the view's lines to the next, in ems. */
    val pitch: Float = 1f + 0.2f * air

    val lineSize: TextSize = text.of(h * LINE)
    val lineStep: Float = lineSize.px * pitch

    val stripHeight: Float = if (parts.strip) maxOf(h * STRIP, if (text.raises(h * STRIP * STRIP_TEXT)) text.least * (1.1f + 0.2f * air) else 0f) else 0f
    val stripSize: TextSize = text.of(stripHeight * STRIP_TEXT)

    private val hoursShare: Float = h * rowShare(parts.rain)
    val hourSize: TextSize = text.of(hoursShare * (if (parts.rain) 0.2f else 0.24f))
    val hourTemperatureSize: TextSize = text.of(hoursShare * (if (parts.rain) 0.23f else 0.27f))
    val rainSize: TextSize = text.of(hoursShare * 0.18f)
    private val hoursRaised: Boolean = text.raises(hoursShare * (if (parts.rain) 0.2f else 0.24f))

    /** An hour's lines, each from what is over it to its baseline and on to what is under it, in pixels. */
    val hourBaseline: Float = hourSize.px * (0.75f + 0.2f * air)
    val hourHeight: Float = hourSize.px * (0.8f + 0.4f * air)
    val hourTemperatureAscent: Float = hourTemperatureSize.px * (0.76f + 0.22f * air)
    val hourTemperatureDescent: Float = hourTemperatureSize.px * (0.02f + 0.2f * air)
    val rainDescent: Float = rainSize.px * (0.02f + 0.18f * air)
    val rainHeight: Float = if (parts.rain) rainSize.px * (0.8f + 0.3f * air) else 0f

    /** The hour row: the fixed share it was designed as, or its lines and a glyph where they need more or air is short. */
    val hoursHeight: Float = if (!hours) {
        0f
    } else {
        val close = hourSize.px * 0.8f + hourTemperatureSize.px * 0.78f + (if (parts.rain) rainSize.px * 0.8f else 0f) + text.least * 0.42f
        val airy = (hourSize.px + hourTemperatureSize.px) * 1.2f + (if (parts.rain) rainSize.px * 1.1f else 0f) + text.least * 0.9f
        close + (maxOf(hoursShare, airy) - close) * air
    }

    /** From the view's bottom to the place's last baseline, in ems. */
    val placeDescent: Float = 0.22f + 0.08f * air
    private val placeHeight: Float = if (parts.placeLines == 0) 0f else parts.placeSize * (parts.placeLines * pitch + 0.1f * air)

    /** Where each part starts or ends, from the view's top. The gaps between them close to half. */
    private val gap: Float = h * (0.5f + 0.5f * air)
    val hoursBottom: Float = height - placeHeight - gap * PLACE_GAP
    val hoursTop: Float = hoursBottom - hoursHeight
    val nowTop: Float = if (parts.strip) stripHeight + gap * STRIP_GAP else 0f

    private val nowRoom: Float = hoursTop - gap * HOURS_GAP - parts.lines * lineStep - nowTop

    /** The glyph's and the temperature's height: as designed, or what is left where that is less. */
    val nowHeight: Float = nowRoom.coerceIn(0f, designedNow)

    /**
     * How many of [count] hour cells go across [width] when the widest text of one is
     * [widest]: fewer where the floor raised them so far that two hours' texts would meet or
     * be cut, and all of them where it raised neither.
     */
    fun hoursShown(count: Int, width: Float, widest: Float): Int =
        if (hoursRaised) (width / widest).toInt().coerceIn(1, count) else count

    companion object {
        /** The temperature's share of the "Now" block's height. */
        const val NOW_TEXT = 0.78f
        private const val STRIP_TEXT = 0.62f

        /** The parts' shares of the height, and those of the gaps between them. */
        private const val NOW = 0.34f
        private const val LINE = 0.085f
        private const val STRIP = 0.12f
        private const val STRIP_GAP = 0.025f
        private const val HOURS_GAP = 0.03f
        private const val PLACE_GAP = 0.02f

        /** The view is full with less air than this: its lines are close and an hour's glyph too small to make out. */
        private const val FULL = 0.25f

        /** Lines of [DashboardLayout.tileLineHeight] a view needs before it has room for its hours. */
        private const val HOURS_LINES = 3.6f

        /** The hours' share of the height, larger when any hour has a rain line. */
        private fun rowShare(rain: Boolean): Float = if (rain) 0.36f else 0.3f

        /** The height a view's sizes are a share of. */
        fun sizedBy(layout: DashboardLayout, box: Box, hours: Boolean): Float =
            if (hours && !hoursFit(layout, box)) box.height * 1.6f else box.height.toFloat()

        private fun hoursFit(layout: DashboardLayout, box: Box): Boolean = box.height >= layout.tileLineHeight * HOURS_LINES

        fun of(layout: DashboardLayout, box: Box, parts: WeatherParts): WeatherSpace {
            val h = sizedBy(layout, box, parts.hours)
            val least = layout.text.least / NOW_TEXT
            val designed = maxOf(designedNow(box, h, parts, hoursFit(layout, box)), least)
            fun space(shown: WeatherParts, air: Float) = WeatherSpace(layout.text, box.height, h, shown, designed, air)
            /** [shown] with the "Now" block as designed and as much air as that leaves, or null where that is under [leastAir]. */
            fun whole(shown: WeatherParts, leastAir: Float = 0f): WeatherSpace? {
                val airy = space(shown, 1f)
                if (airy.nowRoom >= designed) return airy
                val close = space(shown, 0f)
                if (close.nowRoom < designed) return null
                // The room falls evenly with the air.
                val air = (close.nowRoom - designed) / (close.nowRoom - airy.nowRoom)
                return if (air < leastAir) null else space(shown, air)
            }
            val short = parts.copy(hours = parts.hours && hoursFit(layout, box), placeLines = minOf(parts.placeLines, 1))
            val still = short.copy(hours = false)
            if (!short.hours) return withoutHours(still.copy(placeLines = parts.placeLines), still).firstNotNullOfOrNull(::whole) ?: space(still.bare(), 0f)

            // At the default step the view shows all that it did before there was a floor.
            val leastAir = if (layout.textFloor == TextFloor.STANDARD) 0f else FULL
            val plain = short.copy(detail = false)
            val dry = plain.copy(rain = false)
            return whole(short.copy(placeLines = parts.placeLines), leastAir) ?: whole(short, leastAir) ?: whole(plain) ?: whole(dry)
                ?: space(dry, 0f).takeIf { it.nowRoom >= least }
                ?: withoutHours(still).firstNotNullOfOrNull(::whole) ?: space(still.bare(), 0f)
        }

        /** [first], each showing less than the one before, and then with the feels-like line and the condition gone. */
        private fun withoutHours(vararg first: WeatherParts): List<WeatherParts> {
            val plain = first.last().copy(detail = false)
            return first.toList() + plain + plain.copy(condition = false)
        }

        /** The "Now" block's height before the floor: what every other part left it, up to a third of the view. */
        private fun designedNow(box: Box, h: Float, parts: WeatherParts, hoursFit: Boolean): Float {
            // A view with no hours to show keeps their row empty.
            val row = if (parts.hours && !hoursFit) 0f else rowShare(parts.hours && parts.rain)
            val strip = if (parts.strip) STRIP + STRIP_GAP else 0f
            val others = row + strip + PLACE_GAP + HOURS_GAP + parts.lines * LINE * 1.2f
            return (box.height - parts.placeDesigned - h * others).coerceIn(0f, h * NOW)
        }
    }
}
