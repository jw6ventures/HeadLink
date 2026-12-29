package com.jw6ventures.headlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/**
 * One other way to the destination, as the projected map shows it: its line, and a bubble
 * saying how much longer it is than the rest of the route being followed.
 */
class LiveAlternative(
    /** Distinct across every alternative shown, so a tap names this one and no other. */
    val id: Long,
    val route: Route,
    /**
     * Its time less the followed route's time still to go, from the same point: the engine's
     * seconds, and while live traffic is held each route's own traffic delay too (P9.6), so
     * a bubble and the offer never disagree about which is quicker.
     */
    val deltaSeconds: Int,
    /**
     * Where the bubble goes: a little way into the stretch it does not share with the followed
     * route, nor with any other alternative shown with it ([apart]).
     */
    val labelLat: Double,
    val labelLon: Double,
    /** The last point it shares with the followed route before leaving it. */
    val splitLat: Double,
    val splitLon: Double,
) {
    /** Whole minutes longer than the followed route; fewer than none when it is quicker. */
    private val minutes: Int get() = (deltaSeconds / 60.0).roundToInt()

    /** The bubble's words: "+6 min", "−2 min", or "same" within half a minute. */
    fun drawnLabel(words: DashboardWords): String = when {
        minutes > 0 -> words.format(DashboardWord.ALTERNATIVE_LONGER, minutes)
        minutes < 0 -> words.format(DashboardWord.ALTERNATIVE_SHORTER, -minutes)
        else -> words[DashboardWord.ALTERNATIVE_SAME]
    }

    /** The same for the session's notes, which are English whatever the dashboard's wording. */
    val label: String
        get() = when {
            minutes > 0 -> "+$minutes min"
            minutes < 0 -> "−${-minutes} min"
            else -> "same"
        }

    companion object {
        /**
         * [alternative] set against [ahead], the followed route from the same point on, or
         * null when there is nothing to show: it shares every point, or it is so much longer
         * ([worthShowing]) that it is not a choice anyone driving would make.
         * [extraSeconds] is its traffic delay less [ahead]'s (P9.6), 0 without traffic.
         */
        @JvmOverloads
        fun of(id: Long, ahead: Route, alternative: Route, extraSeconds: Int = 0): LiveAlternative? {
            val own = own(listOf(ahead), alternative)
            if (own.isEmpty()) return null
            val delta = alternative.seconds - ahead.seconds + extraSeconds
            if (!worthShowing(delta, ahead.seconds)) return null
            val split = (own.first() - 1).coerceAtLeast(0)
            val label = labelIndex(alternative, own)
            return LiveAlternative(
                id, alternative, delta,
                alternative.latitudes[label], alternative.longitudes[label],
                alternative.latitudes[split], alternative.longitudes[split],
            )
        }

        /**
         * [made], the alternatives of one look against [ahead], each bubble moved [LABEL_M]
         * into the stretch that is its own alone: not [ahead]'s nor any other's of [made].
         * Two ways off at the same exit that part 300 m on had their bubbles at one point,
         * one drawn over the other, and the one beneath took no tap at any zoom. Each split
         * stays where it leaves [ahead]. One with no road apart from the others keeps its
         * place: the others have moved off it.
         */
        fun apart(made: List<LiveAlternative>, ahead: Route): List<LiveAlternative> {
            if (made.size < 2) return made
            return made.map { alternative ->
                val others = ArrayList<Route>(made.size)
                others += ahead
                for (other in made) if (other !== alternative) others += other.route
                val own = own(others, alternative.route)
                if (own.isEmpty()) return@map alternative
                val label = labelIndex(alternative.route, own)
                LiveAlternative(
                    alternative.id, alternative.route, alternative.deltaSeconds,
                    alternative.route.latitudes[label], alternative.route.longitudes[label],
                    alternative.splitLat, alternative.splitLon,
                )
            }
        }

        /**
         * Where on [alternative] its bubble goes, given [own], its points that are its own:
         * near the turn that takes it, not the middle of it. At street zoom the middle of a
         * Boston alternative was 5 to 6 km off the pane, and a bubble is wanted most as the
         * vehicle comes up to where it would turn. [LABEL_M] into its own stretch.
         */
        private fun labelIndex(alternative: Route, own: List<Int>): Int {
            val ownSet = own.toHashSet()
            var label = own.first()
            var metres = 0.0
            while (label + 1 in ownSet && metres < LABEL_M) {
                metres += RouteFollower.distance(
                    alternative.latitudes[label], alternative.longitudes[label], alternative.latitudes[label + 1], alternative.longitudes[label + 1],
                )
                label++
            }
            return label
        }

        /**
         * The points of [alternative] that are its own, on none of [others], in order.
         *
         * A route's first and last points are the ends snapped onto the road, between two of
         * its nodes, so they are never points of the other route even where the two are one
         * road. Counted as the alternative's own, they made every alternative "leave" where
         * the vehicle already was, and it was gone on the next fix (the first lab drive).
         * Points that near either end are left out of the comparison.
         */
        private fun own(others: List<Route>, alternative: Route): List<Int> {
            val shared = HashSet<Long>(others.sumOf { it.points } * 2)
            for (other in others) for (i in 0 until other.points) shared += key(other.latitudes[i], other.longitudes[i])
            val n = alternative.points
            return (0 until n).filter { i ->
                key(alternative.latitudes[i], alternative.longitudes[i]) !in shared &&
                    RouteFollower.distance(alternative.latitudes[i], alternative.longitudes[i], alternative.latitudes[0], alternative.longitudes[0]) > END_M &&
                    RouteFollower.distance(alternative.latitudes[i], alternative.longitudes[i], alternative.latitudes[n - 1], alternative.longitudes[n - 1]) > END_M
            }
        }

        /**
         * The index in [alternative] of the last point it shares with [ahead] before leaving
         * it, as [of] finds it; null when it never leaves. The traffic offer's split (P9.6).
         */
        fun splitIndex(ahead: Route, alternative: Route): Int? =
            own(listOf(ahead), alternative).firstOrNull()?.let { (it - 1).coerceAtLeast(0) }

        /**
         * [shown] less any bubble that is [offered]'s way: the same split and mostly the same
         * route ([TrafficFeed.sameWay]), [offered] laid against [ahead] as the offer is. A
         * way round is the offer on the turn card or a bubble with its grey line, never both.
         */
        fun withoutOffered(shown: List<LiveAlternative>, ahead: Route, offered: Route): List<LiveAlternative> {
            val split = splitIndex(ahead, offered) ?: return shown
            val lat = offered.latitudes[split]
            val lon = offered.longitudes[split]
            return shown.filter { !TrafficFeed.sameWay(it.splitLat, it.splitLon, it.route, lat, lon, offered) }
        }

        /**
         * [alternative] made to pass through the middle of its own stretch: a via point for
         * one found with no via of its own (live traffic's way round, [AlternativeSearch]),
         * so that following it from the vehicle keeps to it as a bubble's alternative does
         * ([LiveAlternatives.choose]). [alternative] itself when it has a via point already or
         * never leaves [ahead].
         */
        fun throughOwn(ahead: Route, alternative: Route): Route {
            if (alternative.via != null) return alternative
            val own = own(listOf(ahead), alternative)
            if (own.isEmpty()) return alternative
            val middle = own[own.size / 2]
            return Route(
                alternative.latitudes, alternative.longitudes, alternative.distanceM, alternative.seconds,
                alternative.maneuverIndices, alternative.exitNumbers, alternative.commands, alternative.pointSeconds,
                alternative.roadStarts, alternative.roadNames, alternative.topSpeedKmh,
                doubleArrayOf(alternative.latitudes[middle], alternative.longitudes[middle]),
                alternative.nogoCount, alternative.closuresOpened, alternative.exitSigns,
                alternative.paceClasses, alternative.timeScale, alternative.endClosures,
                speedLimits = alternative.speedLimits, lanes = alternative.lanes,
            )
        }

        /**
         * No more than ten minutes longer, or a quarter of the time still to go when that is
         * more: "+45 min" on a half-hour trip is noise on the map, not a choice.
         */
        fun worthShowing(deltaSeconds: Int, aheadSeconds: Int): Boolean =
            deltaSeconds <= maxOf(MAX_DELTA_S, aheadSeconds / 4)

        private fun key(lat: Double, lon: Double): Long =
            (Math.round(lat * 1e6) shl 32) xor (Math.round(lon * 1e6) and 0xFFFFFFFFL)

        const val MAX_DELTA_S = 600

        /** How near either end a point is the snapped end rather than the road itself. */
        const val END_M = 50.0

        /** How far into its own stretch an alternative's bubble goes. */
        const val LABEL_M = 300.0

        /**
         * The point of [fromVehicle] to look for alternatives from: [LEAD_S] of the route's own
         * time ahead and at least [LEAD_M], or its last point but one on a route shorter than
         * that.
         */
        fun leadIndex(fromVehicle: Route): Int {
            var metres = 0.0
            for (i in 1 until fromVehicle.points) {
                metres += RouteFollower.distance(
                    fromVehicle.latitudes[i - 1], fromVehicle.longitudes[i - 1], fromVehicle.latitudes[i], fromVehicle.longitudes[i],
                )
                val seconds = fromVehicle.pointSeconds.getOrElse(i) { (metres / FALLBACK_MPS).toFloat() }
                if (metres >= LEAD_M && seconds >= LEAD_S) return i
            }
            return (fromVehicle.points - 2).coerceAtLeast(0)
        }

        /** How far ahead alternatives are looked for from: time enough to read a bubble and choose. */
        const val LEAD_S = 45f
        const val LEAD_M = 400.0

        /** The pace a route with no point times is taken at, for [leadIndex] only. */
        private const val FALLBACK_MPS = 13.0
    }
}

/**
 * The live alternatives' search (P6.6's [AlternativeFinder]) with live traffic's no-go
 * points (P9.5, P9.6). Pure JVM over a [RouteEngine], so the host test runs it on real maps.
 */
object AlternativeSearch {
    /**
     * Alternatives to [trip]'s route. [trip]'s points go into every search ([PreviewRequest.nogos]).
     *
     * With [aroundTraffic], the first search is the engine's own best route over the same trip
     * with the points: the way round the traffic that the engine would take, which the finder's
     * corridors, built to differ from the route on show, may not include. Used when it leaves
     * the route at all ([LiveAlternative.splitIndex]): a way round a jam on a long trip shares
     * most of the route's points and is still the way round. It is made to pass
     * through its own stretch ([LiveAlternative.throughOwn]) so that taking it from the
     * vehicle keeps to it, and given to [wayRound] the moment it is found, so the traffic offer
     * can be decided on it without waiting for the finder's searches (a dozen or more, each
     * as slow as this one). One search more, asked only when the traffic ahead is heavy enough
     * for a way round to be offered ([Traffic.worthLooking]).
     *
     * Then [AlternativeFinder]'s alternatives, each given to [found], chosen with the way round
     * as one already on offer ([AlternativeFinder.choose]) and not filtered again; with
     * [aroundTraffic] only while the bubbles are on ([RouteOptions.showAlternatives]), since
     * nothing else shows them. Returns the last failure, or null.
     */
    fun find(
        router: RouteEngine,
        trip: PreviewRequest,
        aroundTraffic: Boolean,
        maxRunningMs: Long,
        started: (SearchHandle) -> Unit,
        cancelled: () -> Boolean,
        wayRound: (Route) -> Unit,
        found: (Route) -> Unit,
    ): String? {
        val offered = ArrayList<Route>(1)
        var failure: String? = null
        if (aroundTraffic && trip.nogos.isNotEmpty() && !cancelled()) {
            try {
                val around = router.compute(trip.best(), maxRunningMs, started)
                if (LiveAlternative.splitIndex(trip.route, around) != null) {
                    offered += around
                    wayRound(LiveAlternative.throughOwn(trip.route, around))
                }
            } catch (e: RoutingException) {
                failure = e.message
            }
        }
        if (cancelled() || (aroundTraffic && !trip.options.showAlternatives)) return failure
        val finderFailure = AlternativeFinder(router, trip, maxRunningMs, started, cancelled, offered).find(found)
        return finderFailure ?: failure
    }
}

/**
 * Stops one look's searches ([LiveAlternatives]) once a newer traffic update supersedes it:
 * the search running is terminated at once, and every search the look starts after that is
 * terminated as its handle arrives, the further searches inside one engine request too (a
 * request can be more than one search, each handing out its own). Local to its look,
 * so stopping it never touches the look that follows. Any thread.
 */
class LookStop {
    private var running: SearchHandle? = null

    /** Whether [stop] was called; the look's `cancelled`. */
    @Volatile
    var stopped = false
        private set

    /** Whether the look's searches ran to their end ([ended]). */
    @Volatile
    private var whole = false

    /**
     * Whether the look's answer may be used, asked on the main thread when it arrives: its
     * searches ran to their end, and it was not stopped since. A newer traffic update may
     * stop it after its searches end but before their answer reaches the main thread
     * ([LiveAlternatives.lookNow]), and then what it found is the old points' and decides
     * nothing.
     */
    val complete: Boolean get() = whole && !stopped

    /** The look's `started`: [handle] is the search running now. */
    fun started(handle: SearchHandle) {
        val stop = synchronized(this) {
            running = handle
            stopped
        }
        if (stop) handle.terminate()
    }

    /** The routing thread is done with the look: [whole] when nothing cut its searches short. */
    fun ended(whole: Boolean) {
        this.whole = whole
    }

    fun stop() {
        val handle = synchronized(this) {
            stopped = true
            running
        }
        handle?.terminate()
    }
}

/**
 * Other routes to the destination, looked for now and then while driving, for the projected
 * map: grey lines under the route with a "+6 min" bubble each, and a tap on a bubble takes
 * that route.
 *
 * **When.** Only while a dashboard projects, a destination is set, guidance is on the route
 * and not re-routing, more than [MIN_AHEAD_M] is left, and Routing → Show alternatives is on.
 * The first look is [FIRST_DELAY_MS] after a route starts being followed; then every
 * [INTERVAL_MS]. A new route (re-route, new destination, a choice) drops what is shown and
 * starts the clock again.
 *
 * **How.** [AlternativeFinder] over the rest of the followed route from a point
 * [LiveAlternative.LEAD_S] and at least [LiveAlternative.LEAD_M] ahead of the vehicle
 * ([LiveAlternative.leadIndex]), so an alternative leaves the route far enough ahead to be
 * read and chosen. On the routing thread through [Routing.explore],
 * so any route request stops it at once. Each is set against the followed route's own
 * time from the same point.
 *
 * **Live traffic (P9.5, P9.6).** While traffic is held, every search carries its no-go
 * points ([AlternativeSearch]), and each alternative is laid on the traffic too
 * ([Traffic.assess], off the main thread) before it is shown: its bubble's "+N min" counts
 * both routes' delays, and one that saves enough becomes the traffic offer on the divided
 * turn card, and is then not also a bubble. A traffic update heavy enough to be worth it
 * asks for one look at once ([lookNow]), whether or not the bubbles are on, in place of
 * the next timed one; that is the only extra search traffic makes. Such a look searches
 * the engine's own way round first and lays it on the traffic as soon as it is found, so
 * the offer comes after one search, not after the bubbles' dozen or more. With the bubbles on
 * that is provisional ([Traffic.assessWayRound]: it never swaps or takes down a different
 * offer up) until the look's bubbles decide again. With them off those are not searched at
 * all, and the way round alone is the look's whole decision ([Traffic.assess]): it keeps,
 * replaces or withdraws the offer up, and a look that finds no way round withdraws it. A
 * look carries the points it searched with, and its routes decide nothing once newer ones
 * are held; one a newer traffic update supersedes is stopped ([LookStop]) and decides
 * nothing at all, even when the stop lands after its searches ended.
 *
 * **Expiry.** An alternative goes once the vehicle is past the point where it leaves the
 * followed route: it is no longer a way the driver can go.
 *
 * **Asked for.** The dashboard's Routes button asks ([ask]): the bubbles show whatever the
 * setting says until it closes ([unask]) or the route changes, and a look runs now if none
 * are on show. The listener hears whether that look is still running, for "Finding routes…".
 *
 * Main-thread state, like [Guide]. [shown] is read by the scene thread.
 */
object LiveAlternatives {
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** What the map draws now. Replaced whole, never changed in place. */
    @Volatile
    var shown: List<LiveAlternative> = emptyList()
        private set

    /**
     * Told whenever [shown] changes, or whether the routes the driver asked for are still
     * being looked for ([ask]); installed by [ProjectionService] for the dashboard's bubbles
     * and its Routes button.
     */
    var listener: ((List<LiveAlternative>, Boolean) -> Unit)? = null

    private var token = -1L
    private var followedSince = 0L
    private var lastLookMs = 0L
    private var looking = false
    /** A traffic look was asked for while one was running: look again when it ends. */
    private var lookAgain = false
    /** The running look's own stop ([lookNow]), or null. */
    private var running: LookStop? = null
    /** Whether the running look shows bubbles, not only the way round the traffic. */
    private var runningBubbles = false
    /**
     * The driver asked for the other routes (the dashboard's Routes button, [ask]): bubbles
     * are shown whatever Show other routes on the map says, until [unask] or a new route.
     */
    private var asked = false
    /** A look the driver asked for is running, or its answer is being laid on the traffic. */
    private var finding = false
    /** The driver asked while a look without bubbles ran: look for them when it ends. */
    private var askAgain = false
    /**
     * A traffic look was asked for before it could run: no fix had yet placed the vehicle on
     * the route it was asked for (the first fetch often lands while joining), or that route
     * was newer than the last fix here. Taken at the next fix on the route, bubbles on or off.
     */
    private var trafficPending = false
    private var nextId = 1L
    /** Metres along the followed route to each shown alternative's split point, by id. */
    private val splitAlong = HashMap<Long, Double>()

    var looks = 0
        private set
    /** Looks asked for by a traffic update (P9.6) rather than by the clock. */
    var trafficLooks = 0
        private set
    var found = 0
        private set
    var chosen = 0
        private set
    var lastLookMsTaken = 0L
        private set
    /** Times the driver asked for the other routes ([ask]). */
    var asks = 0
        private set

    /** Every fix [Guide] follows, after it has placed it. Main thread. */
    fun onFix(context: Context, result: FollowResult, nowMs: Long) {
        if (Routing.token != token) adopt(nowMs)
        if (shown.isNotEmpty()) {
            val left = shown.filter { alternative -> result.alongM <= (splitAlong[alternative.id] ?: Double.MAX_VALUE) + PASSED_M }
            if (left.size != shown.size) publish(left)
        }
        if (looking || Navigation.vehicleFix == null || Navigation.destination == null) return
        if (trafficPending && result.state == FollowState.ON_ROUTE) {
            trafficPending = false
            // Still worth it: the traffic may have eased, or gone, while waiting for this fix.
            if (Traffic.worthLooking()) {
                val (follower, onRoute) = Guide.position() ?: return
                if (follower.totalM - onRoute.alongM >= MIN_AHEAD_M) {
                    look(context, follower, onRoute, nowMs, traffic = true)
                    return
                }
            }
        }
        if (!AppSettings.load(context).routing.showAlternatives) {
            // Those the driver asked for stay until Routes closes; no timed look for more.
            if (!asked && shown.isNotEmpty()) publish(emptyList())
            return
        }
        if (nowMs - followedSince < FIRST_DELAY_MS) return
        if (lastLookMs != 0L && nowMs - lastLookMs < INTERVAL_MS) return
        val (follower, onRoute) = Guide.position() ?: return
        if (follower.totalM - onRoute.alongM < MIN_AHEAD_M) return
        look(context, follower, onRoute, nowMs, traffic = false)
    }

    /**
     * A traffic update found enough delay ahead to be worth a way round (P9.6): look now,
     * with the new points, bubbles on or off, and put the next timed look an interval off.
     * One already running is stopped at once, its search terminated ([LookStop]), and this
     * one follows when it has unwound: otherwise the new way round waits for every bubble
     * search of the old look (over a minute and a half in the lab). What the old one found
     * was searched with the old points, so it is dropped ([finished]). Main thread.
     */
    fun lookNow(context: Context) {
        if (Navigation.destination == null) return
        if (looking && token == Routing.token) {
            lookAgain = true
            running?.stop()
            return
        }
        // Guide follows the route now requested (a vehicle stopped in a queue sends no new
        // fix, so the one it placed on the route may be the only one): take it up here too.
        // With no fix placing the vehicle on it yet, look at the next that does.
        val position = Guide.position()
        if (position == null) {
            trafficPending = true
            return
        }
        if (token != Routing.token) adopt(android.os.SystemClock.elapsedRealtime())
        val (follower, onRoute) = position
        if (follower.totalM - onRoute.alongM < MIN_AHEAD_M) return
        look(context, follower, onRoute, android.os.SystemClock.elapsedRealtime(), traffic = true)
    }

    /**
     * The driver pressed Routes on the dashboard: show the other ways to the destination,
     * Show other routes on the map on or off. Those on show already are the answer at once,
     * at most an interval old and still ahead. With none, a look now, or, while one without
     * bubbles runs (a traffic look with the setting off), one when it ends; while it runs
     * the dashboard says "Finding routes…". Main thread.
     */
    fun ask(context: Context) {
        if (Routing.token != token) adopt(android.os.SystemClock.elapsedRealtime())
        asked = true
        asks++
        when {
            shown.isNotEmpty() -> publish(shown)
            looking -> {
                if (!runningBubbles) askAgain = true
                finding = true
                publish(shown)
            }
            else -> askLook(context)
        }
    }

    /**
     * Routes closed: the bubbles go again unless the setting shows them anyway. A look still
     * running carries on, and shows what it finds only as the setting says.
     */
    fun unask(context: Context) {
        if (!asked) return
        asked = false
        askAgain = false
        finding = false
        publish(if (AppSettings.load(context).routing.showAlternatives) shown else emptyList())
    }

    /**
     * A look for the driver now, if there is a route ahead long enough to have others
     * ([MIN_AHEAD_M]); with none, the dashboard is told nothing is being looked for, and
     * says there are no other routes.
     */
    private fun askLook(context: Context) {
        val position = Guide.position()
        if (Navigation.destination != null && position != null) {
            val (follower, onRoute) = position
            if (follower.totalM - onRoute.alongM >= MIN_AHEAD_M) {
                look(context, follower, onRoute, android.os.SystemClock.elapsedRealtime(), traffic = false)
            }
        }
        publish(shown)
    }

    /** A new route: what was shown or asked for was about the last one. */
    private fun adopt(nowMs: Long) {
        // A route request is what changes the token, and it stops or skips any look in
        // flight (RoutePlanner.explore); that look's answer is for a route now gone.
        token = Routing.token
        followedSince = nowMs
        lastLookMs = 0L
        looking = false
        lookAgain = false
        asked = false
        finding = false
        askAgain = false
        publish(emptyList())
    }

    private fun look(context: Context, follower: RouteFollower, onRoute: FollowResult, nowMs: Long, traffic: Boolean) {
        val destination = Navigation.destination ?: return
        // The driver's ask shows bubbles whatever the setting says.
        val options = Routing.options(context).let { if (asked) it.copy(showAlternatives = true) else it }
        val aroundTraffic = Traffic.worthLooking()
        // With the bubbles off a look is only for the way round, and only worth it while
        // the traffic is (a look asked again after the old one ends may find it eased).
        if (!options.showAlternatives && !aroundTraffic) return
        // From a point a little way ahead, not from the vehicle: an alternative that leaves
        // at the very next junction is behind the vehicle before the search has finished.
        // The first lab drive's two both did, and were gone as soon as they were shown.
        val fromVehicle = follower.route.remainder(follower.indexAt(onRoute.alongM) + 1)
        val ahead = fromVehicle.remainder(LiveAlternative.leadIndex(fromVehicle))
        val aheadAlongM = follower.alongNearest(ahead.latitudes[0], ahead.longitudes[0])
        val bearing = Guide.fix()?.second
        // The points and which response they came from, taken together: the routes found
        // with them decide the offer only while they are still the points held.
        val revision = Traffic.pointsRevision()
        val trip = PreviewRequest(
            token, ahead.latitudes[0], ahead.longitudes[0], destination.latitude, destination.longitude,
            bearing, options, ahead, Traffic.nogos(),
        )
        val stop = LookStop()
        running = stop
        looking = true
        lookAgain = false
        runningBubbles = options.showAlternatives
        // A look with bubbles is the one the driver asked for, whichever started it.
        if (asked) {
            finding = true
            askAgain = false
        }
        lastLookMs = nowMs
        looks++
        if (traffic) trafficLooks++
        val look = Look(looks, token, stop, revision, options.showAlternatives, follower, ahead, aheadAlongM)
        val app = context.applicationContext
        // Answered in done, which runs even when the planner skips the look for a route
        // request: a re-route that fails keeps the token, and nothing else would clear
        // looking for it.
        val routes = ArrayList<Route>()
        var begun = System.nanoTime()
        var ran = false
        Routing.explore(
            context,
            done = {
                val took = (System.nanoTime() - begun) / 1_000_000L
                val looked = ran
                main.post { finished(app, look, routes, took, looked) }
            },
        ) { router, started, cancelled ->
            ran = true
            begun = System.nanoTime()
            AlternativeSearch.find(
                router, trip, aroundTraffic, RoutePlanner.MAX_RUNNING_MS,
                { handle ->
                    started(handle)
                    stop.started(handle)
                },
                { cancelled() || stop.stopped },
                wayRound = { route ->
                    routes += route
                    // The offer is decided on the way round now: with the bubbles on, again
                    // with them once the finder is done; with them off, for good.
                    val took = (System.nanoTime() - begun) / 1_000_000L
                    main.post { wayRoundFound(look, route, took) }
                },
                found = { routes += it },
            )
            // Stopped part way (a route request; a newer traffic update stops the look
            // itself, then or later): what it found is not the look asked for.
            stop.ended(!cancelled())
        }
    }

    /** One look, as its answers need it: which, for what route and points, and from where. */
    private class Look(
        val number: Int,
        val token: Long,
        val stop: LookStop,
        val revision: Long,
        val bubbles: Boolean,
        val follower: RouteFollower,
        val ahead: Route,
        val aheadAlongM: Double,
    )

    /**
     * A traffic look's way round ([AlternativeSearch.find]), found [tookMs] after the look
     * began: laid on the traffic and offered if it saves enough. With the bubbles on it is
     * provisional ([Traffic.assessWayRound]) and [finished] lays it again with them; with
     * them off it is the look's whole decision ([Traffic.assess]), keeping, replacing or
     * withdrawing the offer up. A bubble already on the map for the way now offered goes at
     * once, grey line and all ([LiveAlternative.withoutOffered]).
     */
    private fun wayRoundFound(look: Look, route: Route, tookMs: Long) {
        if (!looking || running !== look.stop || look.stop.stopped || look.token != token || look.token != Routing.token) return
        val answered: (Route?) -> Unit = { offered ->
            if (look.token == token && look.token == Routing.token) {
                if (offered != null) {
                    val left = LiveAlternative.withoutOffered(shown, look.ahead, offered)
                    if (left.size != shown.size) publish(left)
                }
                SessionController.note("way round the traffic found in $tookMs ms (look ${look.number})" + if (offered != null) "; offered" else "; not offered")
            }
        }
        if (look.bubbles) {
            Traffic.assessWayRound(look.revision, look.follower.route, look.ahead, look.aheadAlongM, route, answered)
        } else {
            Traffic.assess(look.revision, look.follower.route, look.ahead, look.aheadAlongM, listOf(route)) { _, offered -> answered(offered) }
        }
    }

    private fun finished(context: Context, look: Look, routes: List<Route>, tookMs: Long, looked: Boolean) {
        looking = false
        if (running === look.stop) running = null
        if (!looked) {
            // Skipped for a route request: what is on show stays, and the next fix may look.
            // One owed (a traffic look, or the driver's) is asked again while the route stands.
            if (look.token == token && look.token == Routing.token) next(context)
            return
        }
        lastLookMsTaken = tookMs
        // The same token is the same route, so the follower that was asked about is still the one following it.
        if (look.token != token || look.token != Routing.token) return
        // Read here, on the main thread: a newer traffic update may have stopped the look
        // after its searches ended, while this answer waited to be run.
        if (!look.stop.complete) {
            // Stopped part way, or since: its routes so far decide nothing and replace no
            // bubbles. The look that stopped it follows ([lookNow]).
            SessionController.note("looked for other routes for $tookMs ms (look ${look.number}): stopped")
            next(context)
            return
        }
        if (!look.bubbles) {
            // Only the way round was looked for, and [wayRoundFound] decided on it. None
            // found is a decision too: the offer up, if any, has no way round now.
            if (routes.isEmpty()) {
                SessionController.note("looked for other routes in $tookMs ms (look ${look.number}): no way round")
                Traffic.assess(look.revision, look.follower.route, look.ahead, look.aheadAlongM, emptyList()) { _, _ -> }
            }
            if (!asked && shown.isNotEmpty()) publish(emptyList())
            next(context)
            return
        }
        // Laid on the traffic held, if any, before anything is shown; the offer is decided there.
        Traffic.assess(look.revision, look.follower.route, look.ahead, look.aheadAlongM, routes) { extras, offered ->
            if (look.token != token || look.token != Routing.token) return@assess
            val made = LiveAlternative.apart(
                routes.indices
                    .filter { routes[it] !== offered }
                    .mapNotNull { LiveAlternative.of(nextId++, look.ahead, routes[it], extras[it]) },
                look.ahead,
            )
            splitAlong.clear()
            for (alternative in made) splitAlong[alternative.id] = look.follower.alongNearest(alternative.splitLat, alternative.splitLon)
            found += made.size
            // How many and how much longer, never where: the event log is part of the report.
            SessionController.note(
                "looked for other routes in $tookMs ms (look ${look.number}): ${made.size} shown" +
                    made.joinToString("") { " ${it.label}" } + if (offered != null) "; one offered for traffic" else "",
            )
            finding = false
            publish(if (asked || AppSettings.load(context).routing.showAlternatives) made else emptyList())
            next(context)
        }
    }

    /**
     * A look is over and nothing of it is still to come: the look owed next, if any. A
     * traffic look asked for while it ran ([lookNow]) comes first, and shows bubbles if the
     * driver has asked; otherwise the driver's ask, if it came while a look without bubbles
     * ran. Anything else the driver was waiting on is over, found or not (a look skipped
     * for a route request is not asked again: a closed planner skips every one), and the
     * dashboard hears so.
     */
    private fun next(context: Context) {
        val wasFinding = finding
        finding = false
        if (lookAgain) {
            lookNow(context)
        } else if (asked && askAgain) {
            askAgain = false
            askLook(context)
            return
        }
        if (wasFinding != finding) publish(shown)
    }

    /**
     * A bubble was tapped on the dashboard: take that way, if it is still on show.
     *
     * The alternative starts a little ahead of where the vehicle now is, so it is not
     * followed as it is. Its via point becomes the chosen route's ([Navigation.via]) and a
     * route is asked for from the vehicle through it: the road ahead and then the
     * alternative. Every alternative has a via point: the finder's are routed through one, and
     * the way round the traffic is given one ([LiveAlternative.throughOwn]). One without would
     * be taken as it is, and the follower would join it or re-route.
     */
    fun choose(context: Context, id: Long) {
        val alternative = shown.firstOrNull { it.id == id } ?: return
        chosen++
        SessionController.note("dashboard alternative chosen: ${alternative.label}")
        follow(context, alternative.route)
    }

    /**
     * **Take** on the traffic offer (P9.6): follow its route exactly as a tapped
     * bubble's ([choose]). Every offered route has a via point ([AlternativeSearch]), so the
     * route is asked for from the vehicle through it, with the traffic's points.
     */
    fun take(context: Context, offer: TrafficOffer) {
        follow(context, offer.route)
    }

    private fun follow(context: Context, route: Route) {
        if (route.via != null) {
            Navigation.chose(route)
            Navigation.route(context, reroute = false, bearing = Guide.fix()?.second)
        } else {
            Routing.adopt(route, Routing.token)
        }
    }

    /** No route any more. */
    fun clear() {
        token = -1L
        looking = false
        lookAgain = false
        trafficPending = false
        asked = false
        finding = false
        askAgain = false
        splitAlong.clear()
        publish(emptyList())
    }

    private fun publish(list: List<LiveAlternative>) {
        shown = list
        listener?.invoke(list, finding)
    }

    /** The report's line: counts and a time, no places. */
    fun report(): String =
        "live_alternatives_looks=$looks live_alternatives_traffic_looks=$trafficLooks live_alternatives_found=$found " +
            "live_alternatives_chosen=$chosen live_alternatives_shown=${shown.size} live_alternatives_last_ms=$lastLookMsTaken " +
            "live_alternatives_asks=$asks live_alternatives_asked=$asked\n"

    const val FIRST_DELAY_MS = 30_000L
    const val INTERVAL_MS = 5 * 60_000L
    const val MIN_AHEAD_M = 3_000.0

    /** How far past the split point counts as past it, so a fix jittering at it does not. */
    const val PASSED_M = 30.0
}
