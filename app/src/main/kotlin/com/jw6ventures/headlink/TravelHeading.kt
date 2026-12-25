package com.jw6ventures.headlink

/**
 * The way the vehicle travels, from its fixes: the bearing to the newest from the latest one
 * at least [BASE_M] behind it. [Guide]'s own heading is measured over 15 m and only once
 * every 15 m, which after a turn is a fix or two later than this: too late for the new
 * road's limit to be shown in the time asked for it.
 *
 * Over so short a distance the fixes of a standing vehicle, which wander, would pass for
 * travel, along a crossing street as easily as any. So while the vehicle's own speed is under
 * [MOVING_MPS] the heading stays what it was, and is measured afresh from where it drives
 * off. With no speed to go by, the fixes themselves must have covered the distance at
 * [MOVING_MPS]: enough against 3 m of wandering, but not against 5 m.
 */
class TravelHeading {
    private class Behind(val lat: Double, val lon: Double, val atMs: Long)

    private val behind = ArrayDeque<Behind>()

    /** Degrees, or null until the vehicle has moved far enough to say. Kept while it stands still. */
    var degrees: Double? = null
        private set

    /** The vehicle is at ([lat], [lon]), at [speedMps] or null when nothing says. */
    fun onFix(lat: Double, lon: Double, speedMps: Double?, atMs: Long) {
        while (behind.isNotEmpty() && atMs - behind.first().atMs >= SpeedLimitLookup.LOST_MS) {
            val old = behind.removeFirst()
            // The fixes stopped for a while: a vehicle that has moved since may have turned.
            if (behind.isEmpty() && metres(old, lat, lon) >= BASE_M) degrees = null
        }
        if (speedMps != null && speedMps < MOVING_MPS) behind.clear()
        val from = behind.lastOrNull { metres(it, lat, lon) >= BASE_M }
        if (from != null && metres(from, lat, lon) >= MOVING_MPS * (atMs - from.atMs) / 1_000.0) {
            degrees = RouteFollower.bearing(from.lat, from.lon, lat, lon)
        }
        behind.addLast(Behind(lat, lon, atMs))
    }

    private fun metres(from: Behind, lat: Double, lon: Double): Double = RouteFollower.distance(from.lat, from.lon, lat, lon)

    companion object {
        /** Metres a heading is measured over. At one fix a second it follows a turn driven at 13 mph within a second. */
        const val BASE_M = 8.0

        /** Slower than this the vehicle counts as standing, metres a second. */
        const val MOVING_MPS = 2.0
    }
}
