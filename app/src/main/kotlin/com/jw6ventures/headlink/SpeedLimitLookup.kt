package com.jw6ventures.headlink

import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicReference

/**
 * The speed limit of the road under the vehicle, for when no route says which road that is
 * (docs/navigation.md, "Speed limits"): each fix is looked up among [roads] on [executor], one
 * thread that whoever made it ends, and [limit] is the latest answer. Pure JVM, so the host tests run it.
 *
 * It follows every fix, on a route too, so the limit is ready when the vehicle leaves the
 * route. Whether the route's own limit is shown instead is [Dashboard]'s to say.
 *
 * **One at a time.** A fix that arrives during a lookup replaces any still waiting, so at
 * most one waits, and fixes are answered in the order they came.
 *
 * **Standing still.** A vehicle that stands cannot change road, only its fixes wander. So a fix
 * while its speed says it stands is not looked up: what was shown before stays, nothing too.
 * A speed that says so while the fixes go [STUCK_M] away is not believed.
 *
 * **How old a fix is** is counted in time the vehicle was not known to stand ([MovingClock]),
 * so at a red light its limit stays (James, 26 December 2026), though the head unit, which
 * sends only what changes, may send nothing at all. Only the car's own speed says so here: the
 * phone's and the GPS's come with a position, and when that is lost their last one stays 0.
 *
 * **What counts as a fix.** Only a position that differs from the last. The head unit's
 * events and the phone's snapshots carry the last position along with every other change,
 * speed or battery, and in a tunnel that would pass for a position still arriving.
 */
class SpeedLimitLookup(
    private val roads: NearbyRoads,
    private val executor: Executor,
    /** Milliseconds that only ever go forward (`SystemClock.elapsedRealtime`). */
    private val clock: () -> Long,
) {
    private class Fix(val lat: Double, val lon: Double, val heading: Double?, val atMs: Long, val movingMs: Long, val standing: Boolean, val afterGap: Boolean)

    private class Answer(val limit: SpeedLimit?, val movingMs: Long)

    // The caller's thread.
    private val heading = TravelHeading()
    private var last: Fix? = null

    /** The first fix whose speed said the vehicle stands, while they say so, and whether the fixes have since gone too far for that. */
    private var stoodAt: Fix? = null
    private var stuck = false

    private val moving = MovingClock(clock)

    private val waiting = AtomicReference<Fix?>()

    // The lookup's thread.
    private val sure = SureLimit()

    @Volatile
    private var answer: Answer? = null

    @Volatile
    private var stopped = false

    private val counts = Counts()

    /** The vehicle is at ([lat], [lon]), at [speedMps] or null when nothing says. Always the same thread; returns at once. */
    fun onFix(lat: Double, lon: Double, speedMps: Double?) {
        if (stopped) return
        val saysStanding = TravelHeading.standing(speedMps)
        if (!saysStanding) believeAgain()
        val previous = last
        if (previous != null && previous.lat == lat && previous.lon == lon) {
            if (saysStanding) heading.onStanding()
            return
        }
        if (stoodAt?.let { RouteFollower.distance(it.lat, it.lon, lat, lon) >= STUCK_M } == true) {
            stuck = true
            moving.resume()
        }
        val now = clock()
        val gap = previous != null && lost(previous.movingMs)
        val speed = if (stuck) null else speedMps
        heading.onFix(lat, lon, speed, now, gap)
        val fix = Fix(lat, lon, heading.degrees, now, moving.ms(), TravelHeading.standing(speed), gap)
        if (saysStanding && stoodAt == null) stoodAt = fix
        counts.fix(if (previous == null || gap) null else now - previous.atMs)
        last = fix
        // A fix still waiting is replaced, but not the gap it came after.
        val replaced = waiting.getAndUpdate { if (it?.afterGap == true) Fix(lat, lon, fix.heading, now, fix.movingMs, fix.standing, true) else fix }
        if (replaced == null) executor.execute(::lookUp)
    }

    /**
     * The car's own speed is [speedMps], or null when it says none: with every reading, before
     * its [onFix] if it has a position. Same thread as [onFix].
     */
    fun onCarSpeed(speedMps: Double?) {
        if (!TravelHeading.standing(speedMps)) {
            believeAgain()
            moving.resume()
        } else if (!stuck) {
            heading.onStanding()
            moving.pause()
        }
    }

    private fun believeAgain() {
        stoodAt = null
        stuck = false
    }

    /** Whether a fix that came at [movingMs] is too old to say where the vehicle is. */
    private fun lost(movingMs: Long): Boolean = moving.ms() - movingMs >= LOST_MS

    /** The limit to show now, or null for none: nothing once [LOST_MS] of moving have passed since the last fix. Any thread; never waits. */
    fun limit(): SpeedLimit? = answer?.takeIf { !stopped && !lost(it.movingMs) }?.limit

    /** Milliseconds that pass only while the vehicle is not known to stand. Paused and run by one thread, read by any. */
    private class MovingClock(private val clock: () -> Long) {
        /** [pausedMs] in all before now, and when it was last paused, or null while it runs. */
        private class State(val pausedMs: Long, val sinceMs: Long?)

        @Volatile
        private var state = State(0, null)

        fun ms(): Long = state.let { (it.sinceMs ?: clock()) - it.pausedMs }

        fun pause() {
            if (state.sinceMs == null) state = State(state.pausedMs, clock())
        }

        fun resume() {
            val since = state.sinceMs ?: return
            state = State(state.pausedMs + clock() - since, null)
        }
    }

    /** No more lookups, and the maps are closed once one under way is done. Same thread as [onFix]. */
    fun stop() {
        if (stopped) return
        stopped = true
        executor.execute(roads::close)
    }

    private fun lookUp() {
        val fix = waiting.getAndSet(null) ?: return
        if (stopped) return
        if (fix.afterGap) sure.reset()
        if (fix.standing) {
            counts.standing()
            answer = Answer(sure.shown, fix.movingMs)
            return
        }
        val began = System.nanoTime()
        val tilesBefore = roads.tilesRead
        val verdict = try {
            // With no heading yet there is no telling which way a road is driven.
            sure.onFix(fix.heading?.let { roads.near(fix.lat, fix.lon, it) } ?: emptyList(), fix.atMs)
        } catch (e: IOException) {
            failed()
        } catch (e: RuntimeException) {
            // OsmAnd's reader wraps a tile it cannot decode in one of these.
            failed()
        } catch (e: OutOfMemoryError) {
            // The tile being read is garbage once this unwinds; let the others go too.
            roads.close()
            failed()
        }
        counts.lookup(verdict, sure.shown != null, roads.tilesRead - tilesBefore, System.nanoTime() - began)
        answer = Answer(sure.shown, fix.movingMs)
    }

    /** A map would not read: no limit now, and the next fix tries again. */
    private fun failed(): SureLimit.Verdict? {
        sure.reset()
        return null
    }

    /** `key=value` lines of counts and times only: never a place, a road or a limit. */
    fun report(): String = counts.report()

    /** What the report says, written by both threads. */
    private class Counts {
        private var fixes = 0L
        private var gaps = 0L
        private var gapMs = 0L
        private var standing = 0L
        private var lookups = 0L
        private var found = 0L
        private var unsure = 0L
        private var noRoad = 0L
        private var failures = 0L
        private var tiles = 0L
        private var keptNs = 0L
        private var kept = 0L
        private var keptMaxNs = 0L
        private var readNs = 0L
        private var read = 0L
        private var readMaxNs = 0L

        /** A fix [sinceMs] after the one before, or null for the first after a gap. */
        @Synchronized
        fun fix(sinceMs: Long?) {
            fixes++
            if (sinceMs == null) return
            gaps++
            gapMs += sinceMs
        }

        /** A fix not looked up, the vehicle standing. */
        @Synchronized
        fun standing() {
            standing++
        }

        /** One lookup: its [verdict], null for a failure, whether a limit [shows], the tiles it read and how long it took. */
        @Synchronized
        fun lookup(verdict: SureLimit.Verdict?, shows: Boolean, tilesRead: Int, ns: Long) {
            lookups++
            if (shows) found++
            when (verdict) {
                SureLimit.Verdict.UNSURE -> unsure++
                SureLimit.Verdict.NO_ROAD -> noRoad++
                SureLimit.Verdict.SURE -> {}
                null -> failures++
            }
            tiles += tilesRead
            if (tilesRead == 0) {
                kept++
                keptNs += ns
                keptMaxNs = maxOf(keptMaxNs, ns)
            } else {
                read++
                readNs += ns
                readMaxNs = maxOf(readMaxNs, ns)
            }
        }

        @Synchronized
        fun report(): String =
            "limit_lookup_fixes=$fixes limit_lookup_fix_interval_ms=${if (gaps == 0L) "-" else gapMs / gaps} " +
                "limit_lookup_standing=$standing limit_lookups=$lookups limit_lookup_shown=$found limit_lookup_unsure=$unsure " +
                "limit_lookup_no_road=$noRoad limit_lookup_failures=$failures limit_lookup_tiles_read=$tiles\n" +
                "limit_lookup_us=${mean(keptNs, kept)} limit_lookup_max_us=${keptMaxNs / 1_000} " +
                "limit_lookup_reading=$read limit_lookup_reading_us=${mean(readNs, read)} " +
                "limit_lookup_reading_max_us=${readMaxNs / 1_000}\n"

        private fun mean(ns: Long, of: Long): Any = if (of == 0L) "-" else ns / of / 1_000
    }

    companion object {
        /** How long the vehicle may move with no fix before the limit goes: about 10 seconds (James, 25 December 2026). */
        const val LOST_MS = 10_000L

        /** How far the fixes of a standing vehicle may be from where it stopped, metres: far more than they wander. */
        const val STUCK_M = 30.0
    }
}

/**
 * The road-limit lookup of one projection, there only while *Show speed limit* is on: the
 * driver may switch it on the phone mid-session, and each time on is a new lookup from
 * [create]. At most one runs, and none once [end]ed.
 *
 * **One thread for them all**, [executor], which this owns. A map being read cannot be
 * interrupted, so a lookup switched off may still be reading: the next one waits behind it,
 * and behind the closing of its maps, instead of reading beside it.
 *
 * Main thread, but [limit] is any thread's. Nothing here waits.
 */
class RoadLimits(private val executor: ExecutorService, private val create: (Executor) -> SpeedLimitLookup) {
    @Volatile
    private var lookup: SpeedLimitLookup? = null
    private var ended = false

    /** *Show speed limit* is [on] now; saying so again changes nothing. */
    fun show(on: Boolean) {
        if (ended || on == (lookup != null)) return
        val before = lookup
        lookup = if (on) create(executor) else null
        before?.stop()
    }

    /** [SpeedLimitLookup.onFix]. */
    fun onFix(lat: Double, lon: Double, speedMps: Double?) {
        lookup?.onFix(lat, lon, speedMps)
    }

    /** [SpeedLimitLookup.onCarSpeed]. */
    fun onCarSpeed(speedMps: Double?) {
        lookup?.onCarSpeed(speedMps)
    }

    /** [SpeedLimitLookup.limit], or null while off. */
    fun limit(): SpeedLimit? = lookup?.limit()

    /** The running lookup's [SpeedLimitLookup.report], or nothing while off. */
    fun report(): String = lookup?.report().orEmpty()

    /** Projection is ending: nothing starts after this, and the thread ends once a read under way is done and its maps closed. */
    fun end() {
        show(false)
        ended = true
        executor.shutdown()
    }
}
