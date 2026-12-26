package com.jw6ventures.headlink

import kotlin.math.min

/**
 * The way the vehicle travels, from its fixes: the bearing to the newest from the latest one
 * at least [BASE_M] behind it. [Guide]'s own heading is measured over 15 m and only once every
 * 15 m, which after a turn is a fix or two later than this: too late for the new road's limit
 * to be shown in the time asked for it.
 *
 * Over so short a distance the fixes of a standing vehicle, which wander, would pass for
 * travel, along a crossing street as easily as any. So the distance is the least of what the
 * fixes moved and what the vehicle drove by its own speed, and a standing vehicle's heading
 * stays what it was. A crawl adds up, stops and all, but gives the fixes longer to wander: its
 * [BASE_M] can only take a heading away that it contradicts, and [CRAWL_BASE_M] gives the new
 * one, measured from there on: a line from before a corner cuts it, and halfway round fits the
 * old road as well as the new. With no speed to go by, only fixes that moved [BASE_M] at [MOVING_MPS] count: enough
 * against 3 m of wandering, but not against 5 m.
 *
 * At [TURNING_MPS] to about 9 m/s, [BASE_M] takes more than a second to drive, so just after a
 * corner it still reaches back before it, and the new road's limit would come a second late.
 * There the last [TURN_S] alone can say that the vehicle has turned ([turned]).
 */
class TravelHeading {
    /** A fix, and how far the vehicle had driven by then. */
    private class Behind(val lat: Double, val lon: Double, val atMs: Long, val speedMps: Double?, val drivenM: Double)

    private val behind = ArrayDeque<Behind>()

    /** [Behind.drivenM] where the vehicle last stood, or null when it has not since its position was last lost. */
    private var stoodM: Double? = null

    /** Degrees, or null until the vehicle has moved far enough to say. Kept while it stands still. */
    var degrees: Double? = null
        private set

    /** The vehicle is at ([lat], [lon]), at [speedMps] or null when nothing says; [afterGap] when its position was lost before. */
    fun onFix(lat: Double, lon: Double, speedMps: Double?, atMs: Long, afterGap: Boolean) {
        val last = behind.lastOrNull()
        if (last != null && afterGap) {
            // A vehicle that has moved since may have turned.
            if (metres(last, lat, lon) >= BASE_M) degrees = null
            behind.clear()
            stoodM = null
        }
        val drivenM = behind.lastOrNull()?.let { it.drivenM + driven(it, lat, lon, speedMps, atMs) } ?: 0.0
        val now = Behind(lat, lon, atMs, speedMps, drivenM)
        if (standing(speedMps)) stoodM = drivenM else measure(now)
        // Standing, only the newest fix is kept, so a long stop fills nothing.
        if (behind.lastOrNull()?.drivenM == drivenM) behind.removeLast()
        behind.addLast(now)
        while (drivenM - behind.first().drivenM > KEPT_M) behind.removeFirst()
    }

    /** The vehicle stands where its last fix was, so the time until the next one is not driven. */
    fun onStanding() {
        val last = behind.removeLastOrNull() ?: return
        behind.addLast(Behind(last.lat, last.lon, last.atMs, 0.0, last.drivenM))
        stoodM = last.drivenM
    }

    /** Metres driven since [last]: by the lower of the two speeds, so that pulling up or away adds no more than was driven. */
    private fun driven(last: Behind, lat: Double, lon: Double, speedMps: Double?, atMs: Long): Double {
        if (speedMps == null || last.speedMps == null) return metres(last, lat, lon)
        val speed = min(speedMps, last.speedMps)
        return if (standing(speed)) 0.0 else speed * (atMs - last.atMs) / 1_000.0
    }

    private fun measure(now: Behind) {
        turned(now)?.let {
            forgetBefore(it.from)
            degrees = it.degrees
            return
        }
        val near = bearing(BASE_M, now) ?: return
        if (near.moving) {
            if (contradicts(near)) forgetBefore(near.from)
            degrees = near.degrees
        } else if (now.speedMps != null) {
            endIfContradicted(near)
            bearing(CRAWL_BASE_M, now)?.let { degrees = it.degrees }
            endIfContradicted(near)
        }
    }

    /**
     * The new way of a vehicle that has just turned, by what it drove in the last [TURN_S], or null.
     * So short a line strays more, so it must differ by [TURN_DEG]. It says nothing while the
     * vehicle brakes, when its speed can lag and it may be about to stop and wander, nor until it
     * has driven [PULLED_AWAY_M] from a stop: its way is not yet clear of the wandering there.
     */
    private fun turned(now: Behind): Bearing? {
        val speed = now.speedMps ?: return null
        val was = degrees ?: return null
        if (stoodM?.let { now.drivenM - it < PULLED_AWAY_M } == true) return null
        // By the lower speed, as [driven] counts: a vehicle speeding up out of a turn has not yet driven the newest one's metres.
        val steady = min(speed, behind.lastOrNull()?.speedMps ?: return null)
        if (steady < TURNING_MPS) return null
        val last = bearing(min(BASE_M, steady * TURN_S), now) ?: return null
        val braking = last.from.speedMps == null || last.from.speedMps - speed > BRAKED_MPS
        return last.takeIf { it.moving && !braking && NearbyRoads.turn(was, it.degrees) > TURN_DEG }
    }

    private fun endIfContradicted(near: Bearing) {
        if (!contradicts(near)) return
        degrees = null
        forgetBefore(near.from)
    }

    private fun contradicts(near: Bearing): Boolean = degrees?.let { NearbyRoads.turn(it, near.degrees) > NearbyRoads.HEADING_DEG } ?: false

    private fun forgetBefore(from: Behind) {
        while (behind.first() !== from) behind.removeFirst()
    }

    /** The way to a fix, where it was measured from, and whether it was driven at [MOVING_MPS] or more. */
    private class Bearing(val from: Behind, val degrees: Double, val moving: Boolean)

    /** The way to [now] from the latest fix at least [base] metres behind it, or null for none. */
    private fun bearing(base: Double, now: Behind): Bearing? {
        val from = behind.lastOrNull { travelled(it, now) >= base } ?: return null
        val moving = travelled(from, now) >= MOVING_MPS * (now.atMs - from.atMs) / 1_000.0
        return Bearing(from, RouteFollower.bearing(from.lat, from.lon, now.lat, now.lon), moving)
    }

    private fun travelled(from: Behind, now: Behind): Double = min(metres(from, now.lat, now.lon), now.drivenM - from.drivenM)

    private fun metres(from: Behind, lat: Double, lon: Double): Double = RouteFollower.distance(from.lat, from.lon, lat, lon)

    companion object {
        /** Metres a heading is measured over. */
        const val BASE_M = 8.0

        /** Metres a new heading is measured over at a crawl: far enough that 3 m of wandering over a long stop does not turn it. */
        const val CRAWL_BASE_M = 24.0

        /** Slower than this over [BASE_M], stops included, is a crawl, metres a second. */
        const val MOVING_MPS = 3.0

        /** From this speed a turn is noticed by [TURN_S] alone, metres a second: just under 8 mph, since slower turns may take longer (James, 26 December 2026). */
        const val TURNING_MPS = 3.5

        /** Seconds of driving that show a turn: one, less room for fixes sent once a second to arrive a little early. */
        const val TURN_S = 0.9

        /** Degrees by which they must differ from the way before: past [NearbyRoads.HEADING_DEG], for the noise in so short a line. */
        const val TURN_DEG = 55.0

        /** Speed lost over them by a vehicle that brakes, metres a second. */
        const val BRAKED_MPS = 1.0

        /** Metres driven from a stop before [TURN_S] alone can show a turn. */
        const val PULLED_AWAY_M = 12.0

        /** A speed below this is a standing vehicle's, metres a second: a phone's is seldom quite 0. */
        const val STANDING_MPS = 0.5

        /** How far back fixes are kept, metres driven: past [CRAWL_BASE_M], since round a turn the fixes move less than that. */
        private const val KEPT_M = 2 * CRAWL_BASE_M

        /** Whether [speedMps] says the vehicle stands still; with no speed it is not known to. */
        fun standing(speedMps: Double?): Boolean = speedMps != null && speedMps < STANDING_MPS
    }
}
