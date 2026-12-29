package com.jw6ventures.headlink

/*
 * Live traffic (P9, docs/navigation.md, "Live traffic (HERE)"): the values passed between its parts. Pure Kotlin and
 * no Android, so the host tests load it.
 *
 * Nothing here is ever written to storage, the report or the event log: HERE's terms allow
 * no keeping of its data beyond the response it came in (HERE's Platform Terms, 6.4j), and
 * where the vehicle is stays out of the report (spec §10).
 */

/** A box on the map, degrees, as HERE's `in=bbox:W,S,E,N` takes it. */
data class TrafficBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    /** HERE's `bbox:` value, west, south, east, north. */
    fun query(): String = "bbox:%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, west, south, east, north)

    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east
}

/** Whether HERE says a stretch can be driven. */
enum class Traversability { OPEN, CLOSED, REVERSIBLE_NOT_ROUTABLE }

/**
 * One part of a flow stretch with a single set of figures, [fromM] to [toM] metres along the
 * stretch's shape. A stretch without `subSegments` has one span covering all of it; one with
 * them has a span for each, in order, laid end to end by their lengths.
 */
class FlowSpan(
    val fromM: Double,
    val toM: Double,
    /** HERE's `speed`, m/s; null where HERE omits it (seen only on closed stretches). */
    val speedMps: Double?,
    /** HERE's `freeFlow`, m/s, or null. */
    val freeFlowMps: Double?,
    /** HERE's `jamFactor`, 0 to 10. */
    val jamFactor: Double,
    val traversability: Traversability,
)

/**
 * One HERE flow result: a stretch of road in HERE's own geometry (its `shape.links` joined
 * in order, repeated joins dropped) with the flow on it.
 */
class FlowStretch(
    /** HERE's `location.description`, a road name like "I-35E", or null. */
    val description: String?,
    /** HERE's `location.length`, metres. */
    val lengthM: Double,
    val latitudes: DoubleArray,
    val longitudes: DoubleArray,
    /** The lowest (most major) `functionalClass` among its links, 1 to 5. */
    val functionalClass: Int,
    val spans: List<FlowSpan>,
)

/** One HERE incident: where it is, in HERE's geometry, and what it is. */
class TrafficIncident(
    val id: String,
    /**
     * HERE's `type`: `roadClosure`, `construction`, `congestion`, `plannedEvent`, …; or
     * TomTom's `iconCategory`, e.g. `roadClosed`.
     */
    val type: String,
    /** HERE's `criticality` or TomTom's `magnitudeOfDelay`: `critical`, `major`, `minor`, or null. */
    val criticality: String?,
    val roadClosed: Boolean,
    /** `summary.value`, else `description.value`, or null. */
    val summary: String?,
    val latitudes: DoubleArray,
    val longitudes: DoubleArray,
)

/** A live traffic service; [label] is its name as the card and the credit write it. */
enum class TrafficProvider(val label: String) { HERE("HERE"), TOMTOM("TomTom") }

/**
 * One fetch's answer, for the one box it was asked for (never reused for another
 * box, and replaced, not kept, by the next).
 */
class TrafficSnapshot @JvmOverloads constructor(
    val box: TrafficBox,
    /** `SystemClock.elapsedRealtime()` when it arrived. */
    val receivedAtMs: Long,
    val flow: List<FlowStretch>,
    val incidents: List<TrafficIncident>,
    /** Whose data it holds: the credit owed for it. */
    val providers: Set<TrafficProvider> = setOf(TrafficProvider.HERE),
)

/**
 * How the route line is drawn over one run of it. [NONE] is "HERE has no data",
 * which is drawn as the route's normal colour and is **not** the same as [FREE].
 */
enum class Congestion { NONE, FREE, SLOW, QUEUING, CLOSED;
    companion object {
        /** Slow for jam factor 4 to 8, queuing above 8. */
        fun of(jamFactor: Double, traversability: Traversability): Congestion = when {
            traversability != Traversability.OPEN -> CLOSED
            jamFactor > 8.0 -> QUEUING
            jamFactor >= 4.0 -> SLOW
            else -> FREE
        }
    }
}

/**
 * One run of a route with one congestion level: the route's points [fromIndex] to [toIndex]
 * inclusive, [fromM] to [toM] metres along the route from its first point.
 */
class TrafficRun(
    val fromIndex: Int,
    val toIndex: Int,
    val fromM: Double,
    val toM: Double,
    val congestion: Congestion,
    /** HERE's speed over the run, m/s, or null for [Congestion.NONE] and closed runs without one. */
    val speedMps: Double?,
    /**
     * Seconds HERE's speed takes over the run less the router's own time for it, never below 0
     * (positive delays only). 0 for [Congestion.NONE].
     */
    val delaySeconds: Double,
    /** The HERE stretch's road name, for the offer's reason ("Queue on I-35E"), or null. */
    val road: String?,
    /**
     * The HERE functional class (1 to 5) of the stretch the run matched, which prices a jam's
     * points ([TrafficCost.classFactor]). 3 for a run no stretch matched: a closure incident.
     */
    val functionalClass: Int,
) {
    /** A closed run long enough to be the road closed ([RouteTraffic.MIN_CLOSED_M]). */
    val closes: Boolean get() = congestion == Congestion.CLOSED && toM - fromM >= RouteTraffic.MIN_CLOSED_M
}

/**
 * The traffic laid on one route: every run of it that HERE's data reached, in order and not
 * overlapping. Points in no run have no data. [route] is the route the runs index, so a
 * run is never drawn on a route it was not matched to.
 */
class RouteTraffic(
    val route: Route,
    val runs: List<TrafficRun>,
    /** Incidents that matched the route, closures among them. */
    val incidents: List<TrafficIncident>,
) {
    /** Sum of the delays of the runs ahead of [alongM] metres along [route], the part of a run behind it pro rata. */
    fun delayAheadSeconds(alongM: Double): Double = runs.sumOf { run ->
        when {
            run.toM <= alongM -> 0.0
            run.fromM >= alongM || run.toM <= run.fromM -> run.delaySeconds
            else -> run.delaySeconds * (run.toM - alongM) / (run.toM - run.fromM)
        }
    }

    /**
     * The first closed run wholly or partly ahead of [alongM], or null. Only a run of at least
     * [MIN_CLOSED_M] counts: a piece or two matched to a closure beside the road (a ramp, a
     * managed lane, the other side of a junction) is not the road closed, and must not
     * re-route the vehicle or block its own road ([TrafficNogos.forRoute]).
     */
    fun closureAhead(alongM: Double): TrafficRun? =
        runs.firstOrNull { it.congestion == Congestion.CLOSED && it.toM > alongM && it.closes }

    companion object {
        /** A closed run shorter than this, metres, is not taken as the road closed. */
        const val MIN_CLOSED_M = 30.0
    }
}

/**
 * One traffic no-go point: a circle of [radiusM] metres the router must not enter when
 * [weight] is null (a closure), and otherwise charges metres-inside × [weight] seconds
 * ([TrafficCost]) on every step of road through it ([OsmAndRouter]).
 */
data class Nogo(val latitude: Double, val longitude: Double, val radiusM: Double, val weight: Double?) {
    val hard: Boolean get() = weight == null
}

/**
 * A faster way round, found because of traffic, for the divided turn card and the
 * map's view of both routes.
 */
class TrafficOffer(
    /** Distinct across every offer made, so Take and Keep name this one and no other. */
    val id: Long,
    /** The whole proposed route, from near the vehicle to the destination. */
    val route: Route,
    /** Seconds it saves against the followed route with its traffic delay; positive. */
    val savingSeconds: Int,
    /** Why, or null when it is only that there is traffic ahead. */
    val reason: OfferReason?,
    /** The last point it shares with the followed route before leaving it. */
    val splitLat: Double,
    val splitLon: Double,
) {
    /** "Faster: −7 min". */
    fun label(words: DashboardWords): String =
        words.format(DashboardWord.OFFER_FASTER, Math.round(savingSeconds / 60.0).coerceAtLeast(1))

    /** Why, in words: "Queue on I-35E", "Closed: I-35E", or "Traffic ahead". */
    fun reasonText(words: DashboardWords): String =
        reason?.let { words.format(it.cause.word, it.road) } ?: words[DashboardWord.OFFER_TRAFFIC_AHEAD]
}

/** What slows the followed route, for [TrafficOffer]: [cause] on [road], named from the map. */
data class OfferReason(val cause: OfferCause, val road: String)

enum class OfferCause(val word: DashboardWord) {
    CLOSED(DashboardWord.OFFER_CLOSED),
    QUEUE(DashboardWord.OFFER_QUEUE),
    TRAFFIC(DashboardWord.OFFER_TRAFFIC),
}

/**
 * What the projected map shows of traffic at one moment: the followed route's
 * runs, whether the attribution is owed, the delay in the arrival time, and the offer if
 * one is up. Published by the traffic loop on the main thread; read by the dashboard.
 */
class TrafficDisplay @JvmOverloads constructor(
    /** The followed route's traffic, or null when there is none to draw. */
    val traffic: RouteTraffic?,
    /** Seconds of traffic delay in the arrival time now shown, 0 when none. */
    val delaySeconds: Int,
    /** An offer, or null. */
    val offer: TrafficOffer?,
    /** The followed route was computed with traffic nogos, so the traffic data shaped it. */
    val routeShaped: Boolean = false,
    /** Whose data is shown, for the credit. */
    val providers: Set<TrafficProvider> = setOf(TrafficProvider.HERE),
) {
    /** The credit: "Traffic © HERE", "Traffic © TomTom" or both. */
    val attribution: String get() = Companion.attribution(providers)

    /**
     * The credit is owed whenever a traffic colour is drawn, or traffic is in the time
     * or shaped the route (HERE's Platform Terms, 6.4a). Free-flowing is drawn in the normal colour.
     */
    val attributed: Boolean
        get() = delaySeconds > 0 || offer != null || routeShaped ||
            traffic?.runs?.any { it.congestion != Congestion.NONE && it.congestion != Congestion.FREE } == true

    companion object {
        /** "Traffic © " and each of [providers], in [TrafficProvider] order. */
        fun attribution(providers: Set<TrafficProvider>): String =
            "Traffic © " + TrafficProvider.entries.filter { it in providers }.joinToString(", ") { it.label }

        /** The longest credit, which the dashboard sizes its box for. */
        const val LONGEST_ATTRIBUTION = "Traffic © HERE, TomTom"
        val EMPTY = TrafficDisplay(null, 0, null)
    }
}
