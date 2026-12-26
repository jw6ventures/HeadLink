package com.jw6ventures.headlink

/**
 * A way a lane's arrow points, declared from the left to the right.
 *
 * [code] is what [RoutePreview] saves, so it never changes once shipped. [clusterShape] is the
 * head unit's `LaneShape` value (oaa.proto.enums.LaneShape), which has no keep: a keep goes
 * out as the slight turn it looks like. [degrees] is the arrow's angle clockwise from straight
 * ahead, for the drawing.
 */
enum class LaneDirection(val code: Int, val clusterShape: Int, val degrees: Int) {
    U_TURN_LEFT(1, 8, -180),
    SHARP_LEFT(2, 6, -135),
    LEFT(3, 4, -90),
    SLIGHT_LEFT(4, 2, -45),
    KEEP_LEFT(5, 2, -45),
    STRAIGHT(6, 1, 0),
    KEEP_RIGHT(7, 3, 45),
    SLIGHT_RIGHT(8, 3, 45),
    RIGHT(9, 5, 90),
    SHARP_RIGHT(10, 7, 135),
    U_TURN_RIGHT(11, 9, 180),
    ;

    companion object {
        /** The direction saved as [code], or null for one this build does not know. */
        fun of(code: Int): LaneDirection? = entries.firstOrNull { it.code == code }
    }
}

/** One lane of the road before a maneuver: every way its arrows point, and the one the route takes from it. */
data class Lane(
    /** One to [MAX_DIRECTIONS] different directions, from the left to the right. */
    val directions: List<LaneDirection>,
    /** The one of [directions] the route takes, or null when it does not use this lane. */
    val taken: LaneDirection? = null,
) {
    init {
        require(directions.size in 1..MAX_DIRECTIONS) { "a lane has 1 to $MAX_DIRECTIONS directions" }
        require(directions.zipWithNext().all { (a, b) -> a < b }) { "directions run from the left to the right" }
        require(taken == null || taken in directions) { "the route takes a direction the lane has" }
    }

    /** Whether the route uses this lane. */
    val used: Boolean get() = taken != null

    companion object {
        const val MAX_DIRECTIONS = 3
    }
}

/**
 * The lanes of a [Route]: what its maneuvers have, and which stretches are fast enough to be
 * shown them early. Both empty when not known: a route saved before lanes were kept.
 */
class RouteLanes(
    /** The lanes from the left to the right for the maneuver at the same position in [Route.maneuverIndices], or null where there are none. */
    val maneuvers: List<List<Lane>?>,
    /** Whether the stretch from each point to the next is a motorway, a trunk road or a link of either. */
    val fastRoads: BooleanArray,
) {
    init {
        require(maneuvers.all { it == null || valid(it) }) { "1 to $MAX_LANES lanes, at least one of them used" }
    }

    /** How many maneuvers have lanes, for the report. */
    val known: Int get() = maneuvers.count { it != null }

    /** The lanes of the maneuver at position [k], or null when it has none. */
    fun at(k: Int): List<Lane>? = maneuvers.getOrNull(k)

    /** How far before a maneuver its lanes are shown to a vehicle on the stretch from point [index], metres. */
    fun shownWithinM(index: Int): Double = if (fastRoads.getOrElse(index) { false }) SHOWN_FAST_M else SHOWN_M

    /** These lanes for the rest of the route from point [start] on, with only the maneuvers at the positions in [kept]. */
    fun from(start: Int, kept: List<Int>): RouteLanes = RouteLanes(
        if (maneuvers.isEmpty()) maneuvers else kept.map(::at),
        if (fastRoads.isEmpty()) fastRoads else fastRoads.copyOfRange(start, fastRoads.size),
    )

    companion object {
        /** More lanes than any road has before a junction: a longer list is a mistake in the map or a broken file. */
        const val MAX_LANES = 16

        /** A mile, on motorways, trunk roads and their links: at speed, lane changes start early. */
        const val SHOWN_FAST_M = 1609.0

        /** A quarter mile, on every other road. */
        const val SHOWN_M = 402.0

        /** Whether [lanes] can be a maneuver's: a count in range, and at least one the route uses. */
        fun valid(lanes: List<Lane>): Boolean = lanes.size in 1..MAX_LANES && lanes.any { it.used }

        /** A route whose lanes are not known: one saved before they were kept. */
        val NONE = RouteLanes(emptyList(), BooleanArray(0))
    }
}
