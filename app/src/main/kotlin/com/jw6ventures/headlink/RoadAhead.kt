package com.jw6ventures.headlink

import kotlin.math.roundToInt

/**
 * The re-route guard: a re-route while moving also tries the road the vehicle is already
 * on, and keeps whichever route the engine weighs as better.
 *
 * OsmAnd's long search first plans over the main roads alone and then looks for the
 * detailed route only near that rough plan, so now and then it settles on a slower way
 * than a route it never looked at (docs/navigation.md, "Re-route guard"). The usual
 * miss is the simplest route of all: stay on this road a while longer. So after the
 * engine's own route, a second search goes through a point [AHEAD_M] ahead on the major
 * road under the vehicle ([RouteEngine.roadAhead]), and the better of the two is followed.
 * The second search is skipped when the engine's route already passes that point, which
 * is the usual case, and when the destination is too near for the point to make sense.
 *
 * **Better** is by [Route.searchCost], the figure the engine chose each route by, never by
 * free-flow [Route.seconds]: the request's jams, towns to go round and avoided toll roads
 * or motorways are priced into the first route's choice, and a route made to keep to the
 * road through a jam, a town or a toll road must not win back on time alone. A route
 * through the point that could only be had by opening a closure ([Route.closuresOpened])
 * never replaces one that keeps out of every closure, whatever it costs: a route that
 * opened closures is never re-routed round them again ([TrafficFeed]).
 *
 * A route through the point is followed as the plain best route ([Route.withoutVia]):
 * once it is found the point has done its job, and a later re-route asks afresh.
 */
object RoadAhead {
    /** How far ahead along the current road the second route is made to pass, metres. */
    const val AHEAD_M = 5_000.0

    /** A route passing this close to the point ahead already keeps to the road, metres. */
    const val ON_ROUTE_M = 20.0

    /**
     * The second search may take twice as long as the first, and at least this long:
     * it is a check on a route already in hand, and the vehicle is waiting for it.
     */
    const val MIN_SEARCH_MS = 30_000L

    /**
     * What the guard did, for the session's notes: counts and outcomes, never places.
     * [seconds] is the difference in [Route.searchCost] for [Kind.FASTER] and [Kind.SLOWER].
     */
    class Outcome(val kind: Kind, val seconds: Int = 0) {
        /** Whether a second search was made (or tried and failed). */
        val searched: Boolean get() = kind == Kind.SLOWER || kind == Kind.FASTER || kind == Kind.CLOSED || kind == Kind.FAILED

        override fun toString(): String = when (kind) {
            Kind.NOT_ASKED -> "not asked (not moving, or a chosen route's point to keep to)"
            Kind.NEAR -> "destination too near"
            Kind.NO_ROAD -> "no major road ahead"
            Kind.ON_ROUTE -> "route already keeps to the road ahead"
            Kind.SLOWER -> "road ahead weighed ${seconds} s more; route kept"
            Kind.FASTER -> "road ahead weighed ${seconds} s less; taken instead"
            Kind.CLOSED -> "road ahead only through a closure; route kept"
            Kind.FAILED -> "road ahead check failed; route kept"
        }
    }

    /**
     * [FASTER] and [SLOWER] are as the engine weighs the two routes ([Route.searchCost]);
     * [CLOSED]: the road ahead could only be had by opening a closure the engine's own
     * route keeps out of.
     */
    enum class Kind { NOT_ASKED, NEAR, NO_ROAD, ON_ROUTE, SLOWER, FASTER, CLOSED, FAILED }

    /**
     * [request]'s route, and what the guard did. The engine's own route comes first, and
     * its failure is the request's. Everything after it is optional: any failure of the
     * guard (the road's lookup, the second search, for any reason) keeps the first route.
     * A newer request that stopped the second search marks the result superseded anyway.
     */
    @Throws(RoutingException::class)
    fun route(
        engine: RouteEngine,
        request: RouteRequest,
        maxRunningMs: Long,
        started: (SearchHandle) -> Unit,
    ): Pair<Route, Outcome> {
        val begun = System.nanoTime()
        val route = engine.compute(request, maxRunningMs, started)
        val bearing = request.startBearing
        if (bearing == null || request.viaLat != null) return route to Outcome(Kind.NOT_ASKED)
        if (RouteFollower.distance(request.fromLat, request.fromLon, request.toLat, request.toLon) < 2 * AHEAD_M) {
            return route to Outcome(Kind.NEAR)
        }
        val budgetMs = maxOf(2 * (System.nanoTime() - begun) / 1_000_000L, MIN_SEARCH_MS).coerceAtMost(maxRunningMs)
        return try {
            guard(engine, request, bearing, route, budgetMs, started)
        } catch (e: RoutingException) {
            route to Outcome(Kind.FAILED)
        } catch (e: RuntimeException) {
            // A map tile that will not read reaches here as OsmAnd's RuntimeException.
            route to Outcome(Kind.FAILED)
        } catch (e: OutOfMemoryError) {
            // The second search's graph is garbage once this unwinds; the first route is small.
            route to Outcome(Kind.FAILED)
        }
    }

    /** The guard proper over [route], the engine's own: the point ahead, the second search, the choice. */
    private fun guard(
        engine: RouteEngine,
        request: RouteRequest,
        bearing: Double,
        route: Route,
        budgetMs: Long,
        started: (SearchHandle) -> Unit,
    ): Pair<Route, Outcome> {
        val point = engine.roadAhead(request.fromLat, request.fromLon, bearing, AHEAD_M)
            ?: return route to Outcome(Kind.NO_ROAD)
        if (passes(route, point[0], point[1])) return route to Outcome(Kind.ON_ROUTE)
        // The point is the guard's own, not a stop: the second search prices every town the
        // first did, and fails rather than join two legs that do not meet there.
        val other = engine.compute(
            RouteRequest(
                request.fromLat, request.fromLon, request.toLat, request.toLon, bearing, request.options,
                point[0], point[1], request.nogos, viaStop = false,
            ),
            budgetMs,
            started,
        )
        if (other.closuresOpened && !route.closuresOpened) return route to Outcome(Kind.CLOSED)
        return if (other.searchCost < route.searchCost) {
            other.withoutVia() to Outcome(Kind.FASTER, (route.searchCost - other.searchCost).roundToInt())
        } else {
            route to Outcome(Kind.SLOWER, (other.searchCost - route.searchCost).roundToInt())
        }
    }

    /**
     * Whether [route] passes within [ON_ROUTE_M] of ([lat], [lon]). The point is one of
     * the road's own map points, and a route along that road is drawn through each of
     * them, so its points alone are enough.
     */
    private fun passes(route: Route, lat: Double, lon: Double): Boolean =
        (0 until route.points).any { RouteFollower.distance(lat, lon, route.latitudes[it], route.longitudes[it]) <= ON_ROUTE_M }
}
