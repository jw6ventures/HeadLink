package com.jw6ventures.headlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The guidance loop (P6.5): follows the route [Routing] computed, turns each fix into the
 * next maneuver for the vehicle's own cluster, re-routes when the vehicle leaves the route,
 * and says when it has arrived.
 *
 * Main-thread state, like [Routing] and [Navigation]: vehicle fixes and route results both
 * arrive there. The work per fix is one snap over a window of the route, so it stays off
 * the routing thread and never waits for it; a re-route is a request to that thread like
 * any other, and the vehicle is told `REROUTING` until the answer comes back.
 *
 * What it publishes goes to the session through [NativeBridge.submitGuidance] and is sent
 * on the `navigation` channel only when that channel is route-driven and the head unit
 * gave this source its cluster. With no projection it still follows and counts, so a
 * drive's report says what guidance did even when the cluster showed nothing.
 *
 * **Nothing about where the vehicle is or is going reaches the report or the event log**
 * (P6): no coordinates, no instruction text. Offsets and distances are how far,
 * not where.
 *
 * **Spoken prompts (P8.2).** Everything published also goes through [VoicePrompts], which
 * decides whether this moment gets a prompt; one it returns goes to [Speaker.guide], whose
 * gate (the trip panel's toggle, a call, the engine, Bluetooth) decides whether it is
 * heard. The speed each fix came with is for that timing only and is never reported.
 *
 * **Live traffic (P9.4, P9.5).** Every route followed and every fix placed goes to
 * [Traffic] too. The time to the destination, everywhere it is shown, is the router's time
 * ahead with the pace, plus the traffic delay ahead ([ArrivalTime]); the pace keeps
 * learning from the router's own estimate only. A closure on the route ahead re-routes as
 * leaving the route does ([rerouteForClosure]).
 */
object Guide {
    /** How long a re-route may take before another is asked for, if still off the route. */
    private const val REROUTE_RETRY_MS = 15_000L
    /**
     * Metres of travel a heading is measured over. The direction of travel comes from the
     * fixes themselves rather than the head unit's bearing field, whose scale is still
     * inferred ([ScaleRule.BEARING]); over this distance GPS noise of a few metres moves
     * it by a few degrees at most.
     */
    private const val HEADING_BASE_M = 15.0

    /**
     * How long "You have arrived" stays on the dashboard before the route ends itself
     * (P7.4). The favourites are to come back when a trip is ended **or reached**
     * and the turn card to go away with the route, while End route is never
     * hidden while a route exists; ending the route a little after arrival is what makes
     * all three true. Long enough to read while pulling in and parking; the cluster
     * already went `INACTIVE` at arrival, so ending the route changes nothing on the wire.
     */
    const val ARRIVAL_HOLD_MS = 30_000L

    /** Seconds of driving learned between saves of the learned pace mid-route. */
    private const val SAVE_EVERY_S = 300.0

    /**
     * Told what the dashboard's turn card and trip panel should say about the route each
     * time guidance publishes (P7.4): installed by [ProjectionService] while a dashboard
     * projects. It is the driver's own screen, so it carries the instruction the cluster
     * gets, road names and all; the report still never does.
     */
    var turnListener: ((UpcomingTurn?) -> Unit)? = null

    /**
     * Told when the phone's Voice guidance switch turns guidance on or off (P8.3), so the
     * trip panel's toggle shows the same saved value: installed by [ProjectionService]
     * while a dashboard projects, like [turnListener].
     */
    var voiceListener: ((Boolean) -> Unit)? = null

    /** Session to publish to while one projects; 0 for none. */
    private var handle = 0L

    /** Whether a session is listening now: a projection is up (P9: traffic keeps a parked vehicle's route followed). */
    val attached: Boolean get() = handle > 0L
    private var follower: RouteFollower? = null
    private var generation = 0L
    private var rerouting = false
    private var rerouteAt = 0L

    var fixes = 0L
        private set
    var routesFollowed = 0
        private set
    var reroutes = 0
        private set
    var reroutesDone = 0
        private set
    var rerouteFailures = 0
        private set
    /** Re-routes started because live traffic found the route ahead closed (P9.5). */
    var closureReroutes = 0
        private set
    /** Whether the re-route in flight is round a closure rather than for leaving the route. */
    private var closureRerouting = false
    var arrivals = 0
        private set
    var published = 0L
        private set
    var joined = 0
        private set
    /** Routes that ended themselves [ARRIVAL_HOLD_MS] after arriving. */
    var arrivalEnds = 0
        private set
    /** Largest distance from the route line of a fix snapped to it, metres. */
    var maxOnRouteOffsetM = 0.0
        private set
    private var last: FollowResult? = null
    private var lastSource = "-"
    /** The newest fix, kept only to place a new route at once; never reported. */
    private var lastFix: Pair<Double, Double>? = null
    /** The newest fix's speed, metres a second, for prompt timing only (P8); never reported. */
    private var lastSpeed: Double? = null

    /**
     * When turn prompts are spoken and what they say (P8.2). Its own
     * [VoiceSettings.enabled] stays on: the trip panel's toggle is [Speaker]'s gate, which
     * counts every prompt it holds back as `toggle_off`, and stage progress is
     * tracked either way, so turning the toggle on releases no backlog.
     */
    private val voice = VoicePrompts()

    /**
     * The drive's pace against the route's estimate (Routing → Learn my pace), put on the
     * time to the destination everywhere it is shown: the cluster, the trip panel and
     * Home. The time to the next maneuver is left as the router gave it; the prompts time
     * themselves from the vehicle's speed.
     */
    private val pace = PaceTracker()

    /** The Routing screen's Learn my pace, set by [Navigation] at every request and change. */
    var learnPace = RouteOptions().learnPace

    /**
     * The followed route's times from its start at the pace learned across drives
     * ([LearnedPace]), worked out when the route is followed and kept for it, so the time
     * to go does not jump while the book learns; null before the book is read or with no
     * point times.
     */
    private var learnedTimes: FloatArray? = null

    /** Seconds credited to the book since it was last saved. */
    private var unsavedS = 0.0
    /** A fix at least [HEADING_BASE_M] behind the newest, and the travel bearing between them. */
    private var headingFrom: Pair<Double, Double>? = null
    private var heading: Double? = null

    /** The application, from the first fix: [LearnedPace] reads its file with it. */
    private var appContext: Context? = null

    /** Created on first use: the host tests load this class with no Android looper. */
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var arrivalEnd: Runnable? = null

    /** Metres along the followed route to its via point while that is still ahead, else null. */
    private var viaAlongM: Double? = null

    /**
     * Where the vehicle is on the followed route, for [LiveAlternatives]: the follower, and
     * the last fix's result, while following and on the route. Main thread.
     */
    fun position(): Pair<RouteFollower, FollowResult>? {
        val follower = follower ?: return null
        val result = last ?: return null
        if (rerouting || result.state != FollowState.ON_ROUTE) return null
        return follower to result
    }

    /**
     * Where search ahead (P11.5a) starts from: the followed route and the metres along it the
     * vehicle has got to, on the route or still joining it (0 then), while no re-route is in
     * flight. Null with no route, off it, or arrived. Main thread.
     */
    fun aheadPosition(): Pair<RouteFollower, Double>? {
        val follower = follower ?: return null
        val result = last ?: return null
        if (rerouting) return null
        return when (result.state) {
            FollowState.ON_ROUTE -> follower to result.alongM
            FollowState.JOINING -> follower to 0.0
            FollowState.OFF_ROUTE, FollowState.ARRIVED -> null
        }
    }

    /** The newest fix and the travel bearing, for a route that starts where the vehicle is. */
    fun fix(): Pair<Pair<Double, Double>, Double?>? = lastFix?.let { it to heading }

    /** A session is projecting: publish to it, starting with what is already known. */
    fun attach(handle: Long) {
        this.handle = handle
        publish()
    }

    fun detach(handle: Long) {
        if (this.handle == handle) this.handle = 0L
    }

    /**
     * The voice settings in force (P8.2), from the saved settings when a projection starts,
     * and the header's speed unit, whose system the spoken distances use. The toggle is
     * left to [Speaker]; see [voice].
     */
    fun voiceSettings(settings: VoiceSettings, unit: SpeedUnit) {
        voice.settings = settings.copy(enabled = true)
        voice.unit = unit
    }

    /**
     * The phone's Voice guidance screen saved [settings] (P8.3): taken at once by
     * the prompts, in the unit [speedUnitChanged] last gave, so a change mid-drive needs no
     * restart. On or off is the trip panel's toggle too: it goes to [Speaker]'s gate, and
     * to the dashboard through [voiceListener], only when it changed. Unlike a press on the
     * head unit, turning it on from the phone says no confirming prompt; the phone has Play
     * a sample for that, and whoever is holding the phone is often not the driver.
     */
    fun voiceChanged(settings: VoiceSettings) {
        val next = settings.copy(enabled = true)
        if (voice.settings != next) Speaker.prefetchGuidance(emptyList())
        voice.settings = next
        if (Speaker.guidanceEnabled == settings.enabled) return
        Speaker.guidanceOn(settings.enabled)
        voiceListener?.invoke(settings.enabled)
    }

    /** The speed unit changed on the phone: the next prompt is in [unit]; one being spoken finishes as it is. */
    fun speedUnitChanged(unit: SpeedUnit) {
        voice.unit = unit
        // What was rendered ahead says the old unit's distances.
        Speaker.prefetchGuidance(emptyList())
    }

    /**
     * The trip panel's voice toggle was pressed. Off stops a prompt being spoken
     * at once. On says the current step's prompt straight away, as confirmation, and
     * prompts carry on as normal from there; with no step to confirm (no route, re-routing,
     * arrived) it says nothing.
     */
    fun voiceToggled(on: Boolean) {
        Speaker.guidanceOn(on)
        if (!on) return
        val step = last?.step?.takeIf { follower != null && !rerouting && last?.state != FollowState.ARRIVED }
        voice.confirm(step, lastSpeed, SystemClock.elapsedRealtime())?.let(::speak)
    }

    /** [Routing] has a new route to follow: a first route, a new destination, or a re-route. */
    fun onRoute(route: Route) {
        Speaker.prefetchGuidance(emptyList())
        generation++
        closureRerouting = false
        routesFollowed++
        cancelArrivalEnd()
        // A re-route is the same drive, so what it taught about the pace stands.
        if (!rerouting) pace.reset()
        val follower = RouteFollower(route, generation)
        this.follower = follower
        appContext?.let(LearnedPace::load)
        learnedTimes = if (appContext != null) LearnedPace.book.times(route) else null
        LearnedPace.save()
        viaAlongM = route.via?.takeIf { Navigation.via != null }?.let { follower.alongNearest(it[0], it[1]) }
        last = null
        if (rerouting) {
            rerouting = false
            reroutesDone++
        }
        // Traffic is laid on the new route before anything is published from it.
        Traffic.onRoute(route)
        // Placed on the new route from the fix already in hand, so a re-route goes
        // straight from `REROUTING` to its first maneuver instead of through a moment of
        // having nothing to say.
        lastFix?.let { (lat, lon) ->
            val result = follower.update(lat, lon, SystemClock.elapsedRealtime())
            observe(null, result)
            last = result
            Traffic.onPosition(route, result)
        }
        publish()
    }

    /**
     * Metres and seconds still to go, from the last fix on the route, or null when there
     * is no route, no fix on it yet, a re-route in flight, or the drive has arrived. The
     * live figures, not the route's totals: for the phone's Home route line (P7.7), from
     * the same position the trip panel and the cluster count from. Main thread.
     */
    fun remaining(): Pair<Double, Int>? =
        if (follower == null || rerouting) null else last?.step?.let { it.destinationMetres to shown(it.destinationSeconds) }

    /**
     * Seconds of live traffic delay inside [remaining]'s time (P9.4), for Home's "+N min
     * traffic"; 0 whenever [remaining] is null.
     */
    fun trafficDelay(): Int {
        val follower = follower ?: return 0
        return if (remaining() == null) 0 else Traffic.delaySeconds(follower.route)
    }

    /**
     * [seconds] of the router's estimate to the destination, as shown: with the pace learned, if
     * asked for, and the traffic delay ahead on the followed route (P9.4, [ArrivalTime]).
     */
    private fun shown(seconds: Int): Int =
        ArrivalTime.shown(seconds, learned(seconds), pace, learnPace, follower?.route?.let(Traffic::delaySeconds) ?: 0)

    /**
     * [seconds] to go by the route's own times, at the pace learned across drives instead:
     * from where the last fix put the vehicle, by [learnedTimes]. [seconds] as it is while
     * nothing is learned for this route.
     */
    private fun learned(seconds: Int): Int {
        val times = learnedTimes ?: return seconds
        val follower = follower ?: return seconds
        val along = last?.alongM ?: return seconds
        return follower.remainingBy(along, times).roundToInt()
    }

    /**
     * The route asked for failed. [Routing] keeps a failed re-route's old route on the map,
     * and it is still the one followed here. A re-route round a closure leaves the vehicle
     * on that route: guidance carries on along it rather than saying "Rerouting" until the
     * vehicle leaves it. An ordinary re-route stays "Rerouting" while the vehicle is still
     * off the route, so the next retry is on the clock; a vehicle already back on it is
     * guided along it at once, and one that gets back later is by [backOnRoute].
     */
    fun onRouteFailed() {
        if (rerouting) rerouteFailures++
        if (Navigation.stuck) {
            // No map covers the trip, or only a track reaches it: no re-route is coming, so
            // the card stops saying one is.
            rerouting = false
            closureRerouting = false
            publish()
            return
        }
        if (closureRerouting) {
            closureRerouting = false
            rerouting = false
            publish()
        } else if (rerouting && last?.state == FollowState.ON_ROUTE) {
            backOnRoute()
            publish()
        }
    }

    /**
     * The vehicle is on the followed route again with no re-route in flight: one that
     * failed while it was off. Nothing else would end "Rerouting" — a retry is only asked
     * for off the route — so the cluster, turn card and live alternatives would wait for
     * a route that is never coming.
     */
    private fun backOnRoute() {
        rerouting = false
        closureRerouting = false
        SessionController.note("back on the route after a failed re-route")
    }

    /**
     * Live traffic found the route ahead closed (P9.5): re-route now, from the
     * vehicle, with the closures as no-go points, as leaving the route does. False, and
     * nothing asked, while a re-route is already in flight, or with no route or
     * destination. [Traffic] makes sure it is asked once a closure.
     */
    fun rerouteForClosure(context: Context): Boolean {
        if (follower == null || rerouting || Navigation.destination == null || Navigation.stuck) return false
        rerouting = true
        closureRerouting = true
        rerouteAt = SystemClock.elapsedRealtime()
        reroutes++
        closureReroutes++
        SessionController.note("closure on the route ahead; re-routing")
        Navigation.route(context, reroute = true, bearing = heading, closure = true)
        publish()
        return true
    }

    /** The traffic delay changed with no fix to carry it (a new response, a parked vehicle): tell everyone again. */
    fun trafficChanged() {
        if (follower != null) publish()
    }

    /**
     * No route any more: the destination was cleared, by End route, the phone's Clear
     * route, or the hold after arriving. Published as ended rather than idle (P7.4), so the
     * session hands the cluster back to the head unit's own navigation until the next
     * route asks for it again. Everything else that has no route to publish (a session
     * starting, a route with no fix on it yet) stays idle and keeps the cluster.
     */
    fun clear() {
        drop()
        publish(ended = true)
    }

    /**
     * A request found no route and [Routing] took the line off the map: a new destination's
     * first route, or a re-route with no route left to keep. A route still followed from
     * an earlier destination goes too, since it leads somewhere the driver no longer wants
     * to go. The destination stays ([Navigation.retry] asks again), so this publishes the
     * search rather than an ended route: the cluster stays idle, and the dashboard keeps a
     * card that says a route is being looked for, with End route under it.
     */
    fun onRouteLost() {
        if (rerouting) rerouteFailures++
        drop()
        publish()
    }

    /**
     * [Navigation] asked for a route, or is waiting for a position to ask from. With no
     * route followed, the dashboard is told so at once; a followed route keeps its card
     * until the new one replaces it.
     */
    fun searching() {
        if (follower == null) publish()
    }

    private fun drop() {
        cancelArrivalEnd()
        follower = null
        last = null
        learnedTimes = null
        rerouting = false
        closureRerouting = false
        Traffic.onRouteEnded()
        pace.reset()
        LearnedPace.save()
        unsavedS = 0.0
        voice.reset()
        LiveAlternatives.clear()
    }

    /**
     * One position fix, from the vehicle (or the phone, while the vehicle has none).
     * [source] is `vehicle` or `phone`, for the report. [speedMps] is the head unit's
     * `car_speed`, else its `gps_speed`, else the phone's own, else null (P8):
     * used to time spoken prompts, never reported.
     */
    fun onFix(context: Context, latitude: Double, longitude: Double, source: String, speedMps: Double? = null) {
        if (appContext == null) {
            appContext = context.applicationContext
            // A route followed before the first fix (a restart) is timed once the book is read.
            LearnedPace.load(context)
            follower?.route?.let { learnedTimes = LearnedPace.book.times(it) }
        }
        lastFix = latitude to longitude
        lastSpeed = speedMps
        val from = headingFrom
        if (from == null) {
            headingFrom = latitude to longitude
        } else if (RouteFollower.distance(from.first, from.second, latitude, longitude) >= HEADING_BASE_M) {
            heading = RouteFollower.bearing(from.first, from.second, latitude, longitude)
            headingFrom = latitude to longitude
        }
        val follower = follower ?: run {
            // A destination with no route yet, because the last request found none (a start
            // off road): each fix may be the one that brings a road within reach.
            Navigation.retry(context, latitude, longitude, heading)
            return
        }
        val now = SystemClock.elapsedRealtime()
        fixes++
        lastSource = source
        val previous = last?.state
        val result = follower.update(latitude, longitude, now)
        last = result
        // Learned whether or not it is shown, so turning it on mid-drive has a pace to use.
        // The router's own seconds, never the shown ones with traffic in: the pace and the
        // delay must not count the same jam twice (P9.4).
        // The drive's own pace is measured against the learned one, so it says how today
        // differs from the usual; the book learns from the route's own times.
        val raw = result.step?.destinationSeconds?.takeIf { result.state == FollowState.ON_ROUTE }
        pace.onFix(generation, raw?.let(::learned), now, raw)
        if (learnPace && pace.countedActualS > 0.0) learn(follower, result)
        Traffic.onPosition(follower.route, result)
        // Past the chosen alternative's via point, or at a stop added from search ahead
        // (P11.5a), the best route is the chosen one again: a re-route from here must not be
        // sent back to it. Reaching it counts as passing it, since a vehicle leaving a gas
        // station by another road is off the route before it is ever past the point on it.
        Navigation.via?.let { via ->
            val metres = RouteFollower.distance(latitude, longitude, via[0], via[1])
            if (ViaRelease.passed(viaAlongM, result.state == FollowState.ON_ROUTE, result.alongM, metres)) {
                viaAlongM = null
                Navigation.viaPassed()
            }
        }
        LiveAlternatives.onFix(context, result, now)
        observe(previous, result)
        if (result.state == FollowState.OFF_ROUTE) {
            reroute(context, result, now)
        } else if (rerouting && result.state == FollowState.ON_ROUTE && Routing.pending == 0L) {
            backOnRoute()
        }
        publish()
    }

    /**
     * The interval [pace] just counted, credited to the stretch the vehicle is on ([PaceBook]),
     * against the router's own time with the time adjustment taken back out. Saved every
     * [SAVE_EVERY_S] of driving as well as at the end of the route, in case the app is stopped.
     */
    private fun learn(follower: RouteFollower, result: FollowResult) {
        val route = follower.route
        val i = follower.indexAt(result.alongM)
        val scale = route.timeScale.takeIf { it > 0.0 } ?: 1.0
        LearnedPace.book.add(
            route.paceClassAt(i), route.latitudes[i], route.longitudes[i], pace.countedRawS / scale, pace.countedActualS,
        )
        unsavedS += pace.countedActualS
        if (unsavedS >= SAVE_EVERY_S) {
            LearnedPace.save()
            unsavedS = 0.0
        }
    }

    /** Counts what one result changed; [previous] is null for a route's first fix. */
    private fun observe(previous: FollowState?, result: FollowResult) {
        when (result.state) {
            FollowState.ON_ROUTE -> {
                if (previous != FollowState.ON_ROUTE) {
                    joined++
                    if (previous == FollowState.OFF_ROUTE) SessionController.note("back on the route")
                }
                // Only fixes the follower actually snapped: one on its way off the route
                // is still reported on it until it has been off long enough.
                if (result.offsetM <= RouteFollower.ON_ROUTE_M) {
                    maxOnRouteOffsetM = max(maxOnRouteOffsetM, result.offsetM)
                }
            }
            FollowState.ARRIVED -> if (previous != FollowState.ARRIVED) {
                arrivals++
                SessionController.note("arrived at the destination")
                Navigation.arrived()
                scheduleArrivalEnd()
            }
            FollowState.OFF_ROUTE, FollowState.JOINING -> {}
        }
    }

    /**
     * Ends this route [ARRIVAL_HOLD_MS] from now, through the same [Navigation.clear] the
     * phone's Clear route and the dashboard's End route use, unless something has replaced
     * or cleared it in the meantime.
     */
    private fun scheduleArrivalEnd() {
        cancelArrivalEnd()
        val routeGeneration = generation
        val end = Runnable {
            arrivalEnd = null
            if (generation == routeGeneration && follower != null && last?.state == FollowState.ARRIVED) {
                arrivalEnds++
                SessionController.note("route ended after arriving")
                Navigation.clear()
            }
        }
        arrivalEnd = end
        main.postDelayed(end, ARRIVAL_HOLD_MS)
    }

    private fun cancelArrivalEnd() {
        arrivalEnd?.let { main.removeCallbacks(it) }
        arrivalEnd = null
    }

    private fun reroute(context: Context, result: FollowResult, now: Long) {
        if (rerouting && now - rerouteAt < REROUTE_RETRY_MS) return
        // No map covers the trip, or only a track reaches it: a re-route would fail the same
        // way until the maps or the route options change.
        if (Navigation.stuck) return
        if (Navigation.destination == null) return
        rerouting = true
        rerouteAt = now
        reroutes++
        // How far off, never where: the event log is part of the saved report.
        SessionController.note("left the route by ${result.offsetM.roundToInt()} m; re-routing")
        Navigation.route(context, reroute = true, bearing = heading)
    }

    /**
     * Puts the current state on its way to the cluster, if a session is listening.
     * [ended] is set only by [clear]; with no route it says ended instead of idle.
     */
    private fun publish(ended: Boolean = false) {
        val result = last
        val step = result?.step
        // Off a route no re-route can replace ([Navigation.stuck]): the line stays on the map,
        // but its next turn is no longer the way, so the card says why instead.
        val stranded = TurnState.stranded(result?.state, Navigation.uncovered, Navigation.trackOnly)
        turnListener?.invoke(
            when {
                // A destination with no route yet (P6.4): being computed, waiting for a
                // position, or found none and retrying. The card says so, and the trip
                // panel keeps End route, rather than the dashboard looking as if nothing
                // had been asked for.
                follower == null -> Navigation.searching()?.let { UpcomingTurn(it) }
                rerouting -> UpcomingTurn(TurnState.REROUTING)
                stranded != null -> UpcomingTurn(stranded)
                result?.state == FollowState.ARRIVED -> UpcomingTurn(
                    TurnState.ARRIVED, Maneuvers.DESTINATION, destinationMetres = 0.0, destinationSeconds = 0,
                )
                // A route and no fix on it yet: the trip panel (and its End route) shows,
                // the card has nothing honest to say.
                step == null -> UpcomingTurn(TurnState.WAITING)
                // The cluster's own values: the icon is drawn from the type it is sent.
                else -> UpcomingTurn.guiding(result.state, step, shown(step.destinationSeconds))
            },
        )
        // Play what is due before replacing the cache with the upcoming stages.
        val guiding = follower != null && !rerouting && stranded == null && result?.state != FollowState.ARRIVED
        when {
            follower == null -> null
            rerouting -> voice.onRerouting()
            stranded != null -> null
            result?.state == FollowState.ARRIVED -> voice.onArrived()
            step == null -> null
            else -> voice.onStep(step, lastSpeed, SystemClock.elapsedRealtime())
        }?.let(::speak)
        if (Speaker.prefetchesGuidance) {
            Speaker.prefetchGuidance(if (guiding && step != null) voice.upcoming(step) else emptyList())
        }
        if (handle <= 0L) return
        val code = when {
            follower == null -> NativeBridge.submitGuidance(
                handle,
                if (ended) NativeBridge.GUIDANCE_ENDED else NativeBridge.GUIDANCE_IDLE,
            )
            // Off the route with no destination to re-route to (P6.3's lab route) keeps
            // counting down from where the vehicle left it rather than claiming a re-route.
            rerouting -> NativeBridge.submitGuidance(handle, NativeBridge.GUIDANCE_REROUTING)
            // Off a route that cannot be re-routed: the old route's next turn is not the
            // way, so nothing is counted down.
            stranded != null -> NativeBridge.submitGuidance(handle, NativeBridge.GUIDANCE_IDLE)
            result?.state == FollowState.ARRIVED -> NativeBridge.submitGuidance(handle, NativeBridge.GUIDANCE_ARRIVED)
            // A route and no fix on it yet: nothing honest to count down from.
            step == null -> NativeBridge.submitGuidance(handle, NativeBridge.GUIDANCE_IDLE)
            else -> NativeBridge.submitGuidance(
                handle,
                NativeBridge.GUIDANCE_GUIDING,
                step = step.id,
                maneuver = step.maneuver.type,
                exit = step.maneuver.exit,
                instruction = step.instruction,
                onto = step.onto.orEmpty(),
                road = step.road.orEmpty(),
                stepMetres = step.metres,
                stepSeconds = step.seconds,
                destinationMetres = step.destinationMetres,
                destinationSeconds = shown(step.destinationSeconds),
                lanes = ClusterLanes.packed(step.lanes),
            )
        }
        if (code == NativeBridge.NOW_PLAYING_CHANGED) published++
    }

    /** Hands [prompt] to [Speaker]: the words go to the engine, the stage to the report. */
    private fun speak(prompt: VoicePrompt) {
        Speaker.guide(GuidePrompt(prompt.text, prompt.stage.label))
    }

    /**
     * The `[guidance]` report lines. Counts, states, raw maneuver values and distances —
     * no coordinates, no instruction text, no road names, no destination.
     */
    fun report(): String = buildString {
        val result = last
        appendLine(
            "guidance_state=${if (follower == null) "idle" else if (rerouting) "rerouting" else result?.state?.label ?: "waiting"} " +
                "guidance_fix_source=$lastSource guidance_fixes=$fixes guidance_published=$published " +
                "guidance_routes=$routesFollowed guidance_joined=$joined",
        )
        appendLine(
            "guidance_reroutes=$reroutes guidance_reroutes_done=$reroutesDone " +
                "guidance_reroute_failures=$rerouteFailures guidance_closure_reroutes=$closureReroutes " +
                "guidance_arrivals=$arrivals " +
                "guidance_arrival_ends=$arrivalEnds " +
                "guidance_max_on_route_offset_m=${maxOnRouteOffsetM.roundToInt()}",
        )
        // Seconds of driving, not where: how far the estimate was off, and what was done about it.
        appendLine(
            "guidance_learn_pace=$learnPace guidance_pace_estimated_s=${pace.estimatedS.roundToInt()} " +
                "guidance_pace_actual_s=${pace.actualS.roundToInt()} " +
                "guidance_pace_factor=${String.format(java.util.Locale.ROOT, "%.3f", pace.factor())}",
        )
        // How much is learned across drives, and what it makes of this route: no places.
        val route = follower?.route
        val learnedRoute = route?.let { r -> learnedTimes?.lastOrNull()?.let { it / r.seconds.coerceAtLeast(1) } }
        appendLine(
            "guidance_${LearnedPace.book.report().replace(" ", " guidance_")} " +
                "guidance_pace_route_classes=${route?.paceClasses?.isNotEmpty() ?: false} " +
                "guidance_pace_route_learned=${learnedRoute?.let { String.format(java.util.Locale.ROOT, "%.3f", it) } ?: "-"}",
        )
        val follower = follower
        val step = result?.step
        appendLine(
            "guidance_route_maneuvers=${follower?.maneuverTypes()?.joinToString(",")?.ifEmpty { "-" } ?: "-"} " +
                "guidance_next=${step?.let { "maneuver=${it.maneuver.type} exit=${it.maneuver.exit} step_m=${it.metres.roundToInt()} to_step_s=${it.seconds} to_destination_m=${it.destinationMetres.roundToInt()}" } ?: "-"}",
        )
    }
}

/** How the trip stands, for the dashboard: being guided, or what it says instead of a next turn. */
enum class TurnState(
    /** What the turn card says; null when the turn has its own instruction, or there is no card. */
    val word: DashboardWord? = null,
    /** There is a destination and no route to it yet. */
    val searching: Boolean = false,
) {
    /** On a route with a next maneuver. */
    GUIDED,

    /** A route with no fix on it yet: the card draws nothing for it. */
    WAITING,

    /** A destination with no route yet: being computed, or waiting for a position to start from. */
    FINDING(DashboardWord.TURN_FINDING, searching = true),

    /** A destination whose last request found no route (a start off road); asked again as the vehicle moves. */
    NO_ROUTE(DashboardWord.TURN_NO_ROUTE, searching = true),

    /** A destination no OsmAnd map covers ([Navigation.uncovered], [Routing.coverageText]); not asked again. */
    NO_MAP(DashboardWord.TURN_NO_MAP, searching = true),

    /**
     * A destination only a track reaches, with Allow tracks off ([Navigation.trackOnly],
     * [Routing.coverageText]); not asked again until the route options change.
     */
    TRACK_ONLY(DashboardWord.TURN_TRACK_ONLY, searching = true),

    REROUTING(DashboardWord.TURN_REROUTING),
    ARRIVED(DashboardWord.TURN_ARRIVED),
    ;

    companion object {
        /**
         * What the card says in place of the followed route's next turn: [NO_MAP] or
         * [TRACK_ONLY] while the vehicle is off a route no re-route can replace ([uncovered],
         * [trackOnly] are [Navigation]'s), else null and the route guides as usual.
         */
        @JvmStatic
        fun stranded(state: FollowState?, uncovered: Boolean, trackOnly: Boolean): TurnState? = when {
            state != FollowState.OFF_ROUTE -> null
            uncovered -> NO_MAP
            trackOnly -> TRACK_ONLY
            else -> null
        }
    }
}

/**
 * What guidance says about the route, for the dashboard's turn card and trip panel
 * (P7.4): the next thing the driver does, and how the trip stands.
 *
 * Null when there is no route at all; the trip panel shows exactly while one of these
 * exists, so End route is never hidden while a route does.
 *
 * `@JvmOverloads` so the host tests can build the plain two-argument form.
 */
class UpcomingTurn @JvmOverloads constructor(
    /** The instruction the cluster gets; empty when [state] is not [TurnState.GUIDED]. */
    val text: String,
    /** Metres to the maneuver, or null when there is none to count down to. */
    val metres: Double?,
    /** Raw `ManeuverType`, exactly as sent to the cluster ([Maneuvers.glyph] draws it). */
    val maneuver: Int = Maneuvers.UNKNOWN,
    /** Roundabout exit, 0 for none. */
    val exit: Int = 0,
    /** The road the maneuver turns onto (P6.7), or null when the map names none. */
    val street: String? = null,
    val destinationMetres: Double? = null,
    /**
     * Time to the destination from here: the router's, with the Routing screen's adjustment
     * and, when Learn my pace is on, the drive's pace, plus live traffic's delay ahead (P9.4).
     * The arrival clock is now plus this.
     */
    val destinationSeconds: Int? = null,
    /** The maneuvers after this one ([RouteFollower.LATER_STEPS_MOST] at most). */
    val later: List<LaterStep> = emptyList(),
    /** The speed limit where the vehicle is on the route, or null when there is none to show. */
    val limit: SpeedLimit? = null,
    /** The lanes before the maneuver, once it is near enough to show them ([NextStep.lanesNear]), or null. */
    val lanes: List<Lane>? = null,
    /**
     * Whether the vehicle is being guided along the route, so [limit] is the one to show even
     * when it is null. Otherwise the limit is [SpeedLimitLookup]'s.
     */
    val onRoute: Boolean = false,
    val state: TurnState = TurnState.GUIDED,
) {
    /** A trip with no next turn to show: re-routing, arrived, or still without a route. */
    @JvmOverloads
    constructor(
        state: TurnState,
        maneuver: Int = Maneuvers.UNKNOWN,
        destinationMetres: Double? = null,
        destinationSeconds: Int? = null,
    ) : this("", null, maneuver, destinationMetres = destinationMetres, destinationSeconds = destinationSeconds, state = state)

    companion object {
        /** The followed route's next [step], the vehicle being [state] on it, with [destinationSeconds] to go as shown. */
        @JvmStatic
        fun guiding(state: FollowState, step: NextStep, destinationSeconds: Int): UpcomingTurn = UpcomingTurn(
            step.instruction, step.metres, step.maneuver.type, step.maneuver.exit, step.onto,
            step.destinationMetres, destinationSeconds, step.later, step.limit, step.lanesNear,
            onRoute = state == FollowState.ON_ROUTE,
        )
    }
}
