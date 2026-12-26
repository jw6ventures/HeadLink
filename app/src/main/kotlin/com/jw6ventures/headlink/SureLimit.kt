package com.jw6ventures.headlink

/**
 * Which limit to show with no route to say which road the vehicle is on: one fix's nearby
 * roads at a time, nothing until it is sure (James, 25 December 2026).
 *
 * It works on limits, not on roads: roads that share a limit need no telling apart, so a
 * road split into many ways in the map, or two parallel roads with the same limit, are one
 * thing here. A road with no limit is a limit of its own, "none".
 */
class SureLimit {
    /** What one fix said: no road under it, roads that cannot be told apart, or one sure limit (or sure "none"). */
    enum class Verdict { NO_ROAD, UNSURE, SURE }

    /** The limit the last fix was sure of (null: sure there is none), and the fixes that have agreed on it. */
    private class Agreed(val limit: SpeedLimit?, val sinceMs: Long)

    private var agreed: Agreed? = null

    /** The limit to show now, or null for none. */
    var shown: SpeedLimit? = null
        private set

    /**
     * One fix's nearby [roads], which arrived at [atMs]: only one along its way within
     * [NearbyRoads.SNAP_M] may be the vehicle's, but all count against it.
     */
    fun onFix(roads: List<NearRoad>, atMs: Long): Verdict {
        val nearest = roads.filter { it.along }.minByOrNull { it.distanceM }?.takeIf { it.distanceM <= NearbyRoads.SNAP_M }
        val before = agreed
        if (nearest == null || !clear(nearest, roads, before != null && before.limit == nearest.limit)) {
            reset()
            return if (nearest == null) Verdict.NO_ROAD else Verdict.UNSURE
        }
        if (before == null || before.limit != nearest.limit) {
            agreed = Agreed(nearest.limit, atMs)
            shown = null
        } else if (atMs - before.sinceMs >= AGREE_MS) {
            shown = nearest.limit
        }
        return Verdict.SURE
    }

    /** Nothing is known of the road any more. */
    fun reset() {
        agreed = null
        shown = null
    }

    /**
     * Whether every road with another limit is clearly farther than [nearest], and none that
     * crosses is clearly nearer: at a crawl the way the vehicle travels is known late, and by
     * then it may be on that one. [held] when the limit was already the sure one.
     */
    private fun clear(nearest: NearRoad, roads: List<NearRoad>, held: Boolean): Boolean {
        val farther = if (held) CLEARLY_FARTHER_M - NOISE_M else CLEARLY_FARTHER_M
        val nearer = if (held) CLEARLY_FARTHER_M else CLEARLY_FARTHER_M - NOISE_M
        return roads.all {
            val beyond = it.distanceM - nearest.distanceM
            it.limit == nearest.limit || if (it.along) beyond >= farther else beyond > -nearer
        }
    }

    companion object {
        /** How much farther a road with another limit must be for the nearest to be sure, metres. */
        const val CLEARLY_FARTHER_M = 10.0

        /** How much of that a limit already sure may lose to the noise of the fixes, metres. */
        const val NOISE_M = 5.0

        /**
         * How long the fixes must agree on a limit before it is shown: James's one second,
         * less room for fixes sent once a second to arrive a little early, or it would take two.
         */
        const val AGREE_MS = 900L
    }
}
