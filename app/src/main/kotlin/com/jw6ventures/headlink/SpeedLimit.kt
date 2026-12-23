package com.jw6ventures.headlink

/** A road's speed limit as it is signed: [value] in [unit]. */
data class SpeedLimit(val value: Int, val unit: SpeedUnit) {
    init {
        require(value in SIGNED) { "speed limit out of range" }
    }

    /** The limit in the driver's unit: the signed number itself, or the other unit's rounded to the nearest whole one. */
    fun shownIn(driver: SpeedUnit): Int =
        if (driver == unit) value else Math.round(value * driver.perMetrePerSecond / unit.perMetrePerSecond).toInt()

    companion object {
        /** What a sign can say, in either unit. Anything else is a mistake in the map, and three digits at most in both units. */
        val SIGNED = 1..300
    }
}

/**
 * The speed limits along a [Route]: stretch k runs from point index [starts]`[k]`, ascending,
 * to the next one, and [limits]`[k]` is its limit, or null where the map has none.
 */
class RouteLimits(val starts: IntArray, val limits: Array<SpeedLimit?>) {
    init {
        require(starts.size == limits.size) { "a limit or null for every stretch" }
    }

    /** How many stretches have a limit, for the report. */
    val known: Int get() = limits.count { it != null }

    /** The limit of the stretch containing point [index], or null when it has none. */
    fun at(index: Int): SpeedLimit? = limits.getOrNull(starts.indexOfLast { it <= index })

    /** These limits for the rest of the route from point [start] on, counted from there. */
    fun from(start: Int): RouteLimits {
        val ahead = starts.indices.filter { k -> k + 1 >= starts.size || starts[k + 1] > start }
        return RouteLimits(IntArray(ahead.size) { maxOf(0, starts[ahead[it]] - start) }, Array(ahead.size) { limits[ahead[it]] })
    }

    companion object {
        /** A route whose limits are not known: one saved before they were kept. */
        val NONE = RouteLimits(IntArray(0), emptyArray())
    }
}

/**
 * How far over the limit the header's speed must be before it is tinted: a fixed number of
 * the driver's own speed unit, or a share of the limit.
 *
 * [key] is what [AppSettings] stores, so it never changes once shipped.
 */
enum class SpeedLimitMargin(val key: String, private val amount: Int, private val percent: Boolean) {
    FIXED_0("0", 0, false),
    FIXED_5("5", 5, false),
    FIXED_10("10", 10, false),
    PERCENT_5("5%", 5, true),
    PERCENT_10("10%", 10, true),
    PERCENT_15("15%", 15, true),
    ;

    /** Whether [speed] is over [limit] by more than this, both the whole numbers on screen. */
    fun isOver(speed: Long, limit: Int): Boolean =
        // Hundredths in whole numbers, so a speed exactly on the threshold is never over it.
        if (percent) speed * 100 > limit.toLong() * (100 + amount) else speed > limit + amount

    /** The settings screen's words: "5 mph", "5 km/h" or "5%". A fixed margin keeps its number in either unit. */
    fun label(unit: SpeedUnit): String = if (percent) "$amount%" else "$amount ${unit.label}"

    companion object {
        val DEFAULT = PERCENT_10

        /** The margin a stored [key] names, or [DEFAULT] for none or one this build does not know. */
        fun of(key: String?): SpeedLimitMargin = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** Settings → Dashboard: whether the limit's badge and the speed's tint are drawn, and when the tint is. */
data class SpeedLimitSettings(
    val shown: Boolean = true,
    val margin: SpeedLimitMargin = SpeedLimitMargin.DEFAULT,
)
