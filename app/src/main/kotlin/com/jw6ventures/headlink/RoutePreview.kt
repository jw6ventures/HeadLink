package com.jw6ventures.headlink

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What the route preview is handed: the route being followed, the trip it was asked for,
 * and a [token] naming that route, so a choice made after the route changed is refused.
 *
 * The preview runs in a process of its own ([PreviewActivity]), so this crosses as a file
 * in app-private storage rather than as an object. It holds coordinates, as every route
 * does, and never reaches the report.
 *
 * [nogos] are live traffic's no-go points (P9.5), which the dashboard's live alternatives
 * search with ([LiveAlternatives]). They are never written to the preview's file: HERE's
 * data stays in memory (P9), so the preview's own alternatives are without traffic.
 */
class PreviewRequest @JvmOverloads constructor(
    val token: Long,
    val fromLat: Double,
    val fromLon: Double,
    val toLat: Double,
    val toLon: Double,
    val startBearing: Double?,
    val options: RouteOptions,
    val route: Route,
    val nogos: List<Nogo> = emptyList(),
) {
    /** The engine's best route over the same trip. */
    fun best(): RouteRequest = RouteRequest(fromLat, fromLon, toLat, toLon, startBearing, options, nogos = nogos)

    /** The best route over the same trip that passes through one point. */
    fun through(lat: Double, lon: Double): RouteRequest =
        RouteRequest(fromLat, fromLon, toLat, toLon, startBearing, options, lat, lon, nogos)
}

/**
 * Other ways to [PreviewRequest.route]'s destination, each through a different **corridor**:
 * Rockdale to Schertz offers MoPac, SH 130 to US 183 South, SH 130 to SH 142 and US 77 to
 * SH 304 besides the route over US 290 and I 35, rather than routes that all keep to I 35
 * and differ only at the ends.
 *
 * **Where to look.** A fan of points across the straight line from the start to the
 * destination ([FAN_FRACTIONS] of the way along, [FAN_OFFSETS] of its length to either
 * side), each moved onto the nearest motorway, trunk or primary road
 * ([RouteEngine.majorRoadNear]): a point in open country would otherwise send the route
 * down a farm road and back. The best route through each point is one candidate; a point
 * on a route already found is skipped, since the route through it would be that route.
 * A candidate that turns back at its point ([uTurnAt]) is tried once more through its
 * own point on its best class of road, off the route on show, nearest the fan point
 * ([anchor]): the corridor it found, without the spur.
 *
 * **What to offer** ([choose]). The candidates from the fastest, each kept when it has at
 * least [novelMetres] of road that neither the route on show nor any route kept so far
 * drives, is no more than [maxExtraSeconds] slower, and is not by the same main road as
 * one kept, up to [RoutePreview.ALTERNATIVES]. Shared roads do not count against a route:
 * every way out of Rockdale starts on the same road, and a different way through Austin is
 * still a different way.
 *
 * The engine's own alternatives, each search pricing again every road the routes before it
 * used, went the other way: around Austin they kept off I 35 and SH 130 altogether, ran 30
 * to 100 minutes longer, and never offered MoPac.
 *
 * Costly: up to [FAN_FRACTIONS] × [FAN_OFFSETS] searches and one more for each that turns
 * back, less those skipped. The alternatives go to [find]'s callback once every candidate
 * is in, fastest first.
 */
class AlternativeFinder @JvmOverloads constructor(
    private val router: RouteEngine,
    private val trip: PreviewRequest,
    private val maxRunningMs: Long = RoutePlanner.MAX_RUNNING_MS,
    /** Receives each engine before its search, so the caller can stop it. */
    private val started: (SearchHandle) -> Unit = {},
    /**
     * Checked between searches, after each road lookup and while anchoring, and as each
     * search's engine arrives, which is then stopped; true stops the search for more, and
     * nothing is offered.
     */
    private val cancelled: () -> Boolean = { false },
    /**
     * Routes on offer already besides the route on show (live traffic's way round,
     * [AlternativeSearch]): an alternative must differ from them as from one kept ([choose]).
     */
    private val offered: List<Route> = emptyList(),
) {
    /**
     * Finds up to [RoutePreview.ALTERNATIVES] alternatives to [PreviewRequest.route], less
     * those [offered] already, and gives each to [found], fastest first ([choose]). Returns
     * the last failure, a search's or a road lookup's, or null; each costs its own candidate
     * only.
     */
    fun find(found: (Route) -> Unit): String? {
        val best = trip.route
        val minimum = minimumDeviation(best)
        val pool = ArrayList<Route>()
        // The route on show first, then the routes offered and found: built once each, so a
        // fan point or a candidate's point asks a few cells, not every point of every route.
        val grids = ArrayList<RouteGrid>()
        grids += RouteGrid(best, minimum)
        for (route in offered) grids += RouteGrid(route, minimum)
        var failure: String? = null
        fun known(point: DoubleArray): Boolean = grids.any { it.near(point[0], point[1], KNOWN_M) }
        fun keep(route: Route) {
            pool += route
            grids += RouteGrid(route, minimum)
        }
        // A search that begins as the caller cancels is stopped as its handle arrives, as
        // [RoutePlanner.explore] stops one a newer request supersedes: a preview closing
        // between the check before a search and the engine's handle would otherwise miss it.
        val handed: (SearchHandle) -> Unit = { handle ->
            started(handle)
            if (cancelled()) handle.terminate()
        }
        // A failure, whatever it is, costs its own candidate and not those found before it:
        // they are offered only once every candidate is in. A map tile that will not read
        // reaches here as OsmAnd's RuntimeException; a search's graph is garbage once this
        // unwinds, so running out of memory costs that search alone too.
        fun through(point: DoubleArray): Route? = try {
            router.compute(trip.through(point[0], point[1]), maxRunningMs, handed)
        } catch (e: RoutingException) {
            failure = e.message
            null
        } catch (e: RuntimeException) {
            failure = e.toString()
            null
        } catch (e: OutOfMemoryError) {
            failure = "route search ran out of memory"
            null
        }
        for (aim in fan(trip)) {
            if (cancelled()) return failure
            val point = try {
                router.majorRoadNear(aim[0], aim[1]) ?: aim
            } catch (e: RuntimeException) {
                failure = e.toString()
                continue
            } catch (e: OutOfMemoryError) {
                failure = "road lookup ran out of memory"
                continue
            }
            // The lookup reads map tiles and can take a while: the caller may have gone since.
            if (cancelled()) return failure
            if (known(point)) continue
            val route = through(point) ?: continue
            if (!uTurnAt(route, point[0], point[1])) {
                keep(route)
                continue
            }
            // Null when cancelled part way too: the loop's next check then returns.
            val corridor = anchor(route, grids[0], point, minimum, cancelled) ?: continue
            if (known(corridor) || cancelled()) continue
            val anchored = through(corridor) ?: continue
            if (!uTurnAt(anchored, corridor[0], corridor[1])) keep(anchored)
        }
        if (cancelled()) return failure
        choose(best, pool, offered).forEach(found)
        return failure
    }

    companion object {
        /** Where along the straight line from start to destination the fan's points are. */
        val FAN_FRACTIONS = listOf(0.35, 0.5, 0.65)

        /** How far to either side of that line, as a share of its length; negative is left. */
        val FAN_OFFSETS = listOf(-0.25, -0.12, -0.05, 0.05, 0.12, 0.25)

        /** A point this near a route already found is on it, metres. */
        const val KNOWN_M = 50.0

        /** The least new road an alternative must have, metres, however short the trip. */
        const val MIN_NOVEL_M = 5_000.0

        /** The least new road as a share of the route on show. */
        const val NOVEL_SHARE = 0.08

        /** The most an alternative may be slower, seconds, however short the trip. */
        const val MIN_EXTRA_S = 1_200

        /** The most an alternative may be slower as a share of the route on show's time. */
        const val EXTRA_SHARE = 0.35

        /**
         * The fan's points for [trip] ([FAN_FRACTIONS], [FAN_OFFSETS]), [latitude,
         * longitude] each, on a flat projection about the start: the trips it serves are a
         * few hundred kilometres at most.
         */
        fun fan(trip: PreviewRequest): List<DoubleArray> {
            // The destination on the start's side of the antimeridian, so the length and the
            // bearing are the short way's, as the interpolation below is.
            val dLon = RouteGrid.longitudeDifference(trip.fromLon, trip.toLon)
            val toLon = trip.fromLon + dLon
            val length = RouteFollower.distance(trip.fromLat, trip.fromLon, trip.toLat, toLon)
            val bearing = Math.toRadians(RouteFollower.bearing(trip.fromLat, trip.fromLon, trip.toLat, toLon))
            val east = METRES_PER_DEGREE * Math.cos(Math.toRadians(trip.fromLat)).coerceAtLeast(0.01)
            return FAN_FRACTIONS.flatMap { fraction ->
                val lat = trip.fromLat + (trip.toLat - trip.fromLat) * fraction
                val lon = trip.fromLon + dLon * fraction
                FAN_OFFSETS.map { share ->
                    // Right of the direction of travel is the bearing plus 90°.
                    val metres = share * length
                    val north = -metres * Math.sin(bearing)
                    val eastward = metres * Math.cos(bearing)
                    doubleArrayOf(
                        (lat + north / METRES_PER_DEGREE).coerceIn(-89.0, 89.0),
                        ((lon + eastward / east) % 360.0 + 540.0) % 360.0 - 180.0,
                    )
                }
            }
        }

        /**
         * The point of [route]'s own corridor to route through instead of [near], where it
         * turned back: of its points at least [minimum] off the route on show ([best], its
         * grid), one on the best class of road it drives there (a highway before a major road
         * before a minor one; never a local street or a ramp), the nearest [near]. Null when
         * it has no such point or no road classes, or when [cancelled] says so part way: a
         * long route takes a while, and a re-route waits behind it on the routing thread.
         *
         * One pass, each point's class and distance worked out once; [best] is asked only
         * about a point that would beat the one held.
         */
        @JvmOverloads
        fun anchor(route: Route, best: RouteGrid, near: DoubleArray, minimum: Double, cancelled: () -> Boolean = { false }): DoubleArray? {
            if (route.paceClasses.size != route.points) return null
            var at = -1
            var atRoad = Int.MAX_VALUE
            var atMetres = Double.MAX_VALUE
            for (i in 0 until route.points) {
                if (i % CANCEL_STRIDE == 0 && cancelled()) return null
                val road = PaceRoad.road(route.paceClasses[i])
                if (road !in PaceRoad.HIGHWAY..PaceRoad.MINOR || road > atRoad) continue
                val lat = route.latitudes[i]
                val lon = route.longitudes[i]
                val metres = RouteFollower.distance(near[0], near[1], lat, near[1] + RouteGrid.longitudeDifference(near[1], lon))
                if (road == atRoad && metres >= atMetres) continue
                if (best.near(lat, lon, minimum)) continue
                at = i
                atRoad = road
                atMetres = metres
            }
            return if (at < 0) null else doubleArrayOf(route.latitudes[at], route.longitudes[at])
        }

        /** How many of a route's points [anchor] takes between looks at its `cancelled`. */
        const val CANCEL_STRIDE = 1_024

        /**
         * The alternatives to offer from [candidates], fastest first: each with at least
         * [novelMetres] of road neither [best] nor any kept before it drives, no more than
         * [maxExtraSeconds] slower than [best], and not by the same main road as one kept
         * ([RoutePreview.via] against [best]: MoPac to Loop 360 and MoPac to FM 1626 are both
         * "via MoPac" to the driver, one way through Austin), up to [RoutePreview.ALTERNATIVES].
         * The one rule for what is offered: neither the preview nor the car screen filters
         * them again. [offered] (live traffic's way round) count as kept, towards the limit
         * too, and are not returned.
         */
        @JvmOverloads
        fun choose(best: Route, candidates: List<Route>, offered: List<Route> = emptyList()): List<Route> {
            val kept = ArrayList<Route>(offered)
            val names = HashSet<String>()
            for (route in offered) RoutePreview.via(route, listOf(best))?.let { names += it }
            val novel = novelMetres(best)
            val slowest = best.seconds + maxExtraSeconds(best)
            for (candidate in candidates.sortedBy { it.seconds }) {
                if (kept.size >= RoutePreview.ALTERNATIVES) break
                if (candidate.seconds > slowest) continue
                if (RoutePreview.ownMetres(candidate, kept + best) < novel) continue
                val name = RoutePreview.via(candidate, listOf(best))
                if (name != null && !names.add(name)) continue
                kept += candidate
            }
            return kept.subList(offered.size, kept.size)
        }

        /** [MIN_NOVEL_M], or [NOVEL_SHARE] of [best] when that is more. */
        fun novelMetres(best: Route): Double = maxOf(MIN_NOVEL_M, best.distanceM * NOVEL_SHARE)

        /** [MIN_EXTRA_S], or [EXTRA_SHARE] of [best]'s time when that is more. */
        fun maxExtraSeconds(best: Route): Int = maxOf(MIN_EXTRA_S, (best.seconds * EXTRA_SHARE).toInt())

        private const val METRES_PER_DEGREE = 6_371_000.0 * Math.PI / 180.0

        /**
         * How far off the route on show a via point must be: a point on it only gives the
         * same route back. 2% of the trip, and never under a kilometre.
         */
        fun minimumDeviation(best: Route): Double = maxOf(1_000.0, best.distanceM * 0.02)

        /**
         * Whether [route] turns back on itself at its via point: a via point on the wrong
         * carriageway, or a spur, can make the best route drive in and come back out. Judged
         * by the direction of travel over [TURN_BASE_M] either side of the route's nearest
         * point to the via point.
         */
        fun uTurnAt(route: Route, lat: Double, lon: Double): Boolean {
            var at = 0
            var nearest = Double.MAX_VALUE
            for (i in 0 until route.points) {
                val d = RouteFollower.distance(route.latitudes[i], route.longitudes[i], lat, lon)
                if (d < nearest) {
                    nearest = d
                    at = i
                }
            }
            val before = walk(route, at, -1)
            val after = walk(route, at, 1)
            if (before == at || after == at) return false
            val inbound = RouteFollower.bearing(route.latitudes[before], route.longitudes[before], route.latitudes[at], route.longitudes[at])
            val outbound = RouteFollower.bearing(route.latitudes[at], route.longitudes[at], route.latitudes[after], route.longitudes[after])
            val turn = Math.abs(((outbound - inbound) % 360.0 + 540.0) % 360.0 - 180.0)
            return turn > U_TURN_DEGREES
        }

        /** The first point [TURN_BASE_M] or more from [from] going [step], or the end reached. */
        private fun walk(route: Route, from: Int, step: Int): Int {
            var i = from
            while (i + step in 0 until route.points) {
                i += step
                if (RouteFollower.distance(route.latitudes[i], route.longitudes[i], route.latitudes[from], route.longitudes[from]) >= TURN_BASE_M) break
            }
            return i
        }

        const val TURN_BASE_M = 150.0

        /** A turn sharper than this, degrees, counts as turning back. */
        const val U_TURN_DEGREES = 150.0
    }
}

/**
 * [route]'s points in cells about [cellM] across, so how near a place is to the route is
 * answered from the few cells around it rather than from every point. The finder asks it
 * of every point of a candidate against the route on show ([AlternativeFinder.anchor]) and
 * of every fan point against each route found; scanning every point instead, two routes
 * of 20,000 points were 400 million distances on the one routing thread, with a re-route
 * waiting behind them.
 *
 * Distances are [RouteFollower.distance]'s over the shorter longitude difference, so a
 * route across the antimeridian is near itself on either side of it. A query's cost grows
 * with its radius against [cellM]; the finder's radii are at most the cell.
 */
class RouteGrid(private val route: Route, cellM: Double) {
    private val cellLat: Double
    private val cellLon: Double
    private val lonCells: Int

    /** Each cell's last point; [next] chains every point to the one before it in its cell, -1 ending. */
    private val heads = HashMap<Long, Int>()
    private val next = IntArray(route.points)

    init {
        require(cellM > 0.0) { "cell size must be positive" }
        cellLat = cellM / METRES_PER_DEGREE
        var poleward = 0.0
        for (i in 0 until route.points) poleward = max(poleward, abs(route.latitudes[i]))
        // At least cellM wide at the route's most poleward point, and a whole number of
        // cells round the world, so the ones either side of the antimeridian meet.
        lonCells = max(1, (360.0 / (cellLat / max(cos(Math.toRadians(poleward)), MIN_COS))).toInt())
        cellLon = 360.0 / lonCells
        for (i in 0 until route.points) {
            val key = key(latCell(route.latitudes[i]), lonCell(route.longitudes[i]))
            next[i] = heads[key] ?: -1
            heads[key] = i
        }
    }

    /** Whether any point of the route is less than [metres] from ([lat], [lon]). */
    fun near(lat: Double, lon: Double, metres: Double): Boolean = scan(lat, lon, metres, true) < metres

    /** Metres from ([lat], [lon]) to the route's nearest point when that is less than [within], else infinity. */
    fun nearest(lat: Double, lon: Double, within: Double): Double = scan(lat, lon, within, false)

    /** The nearest point under [within], or with [any] the first found under it. */
    private fun scan(lat: Double, lon: Double, within: Double, any: Boolean): Double {
        val rLat = within / METRES_PER_DEGREE
        // A point within reach is at most rLat away in latitude, and no further in longitude
        // than the radius spans at the most poleward latitude it could have.
        val cosine = cos(Math.toRadians(min(90.0, abs(lat) + rLat)))
        val rLon = if (cosine > 0.0) rLat / cosine else 360.0
        val firstLon = floor((lon + 180.0 - rLon) / cellLon)
        val lastLon = floor((lon + 180.0 + rLon) / cellLon)
        val all = lastLon - firstLon + 1.0 >= lonCells
        val lonSpan = if (all) lonCells else (lastLon - firstLon).toInt() + 1
        val lonStart = if (all) 0 else Math.floorMod(firstLon.toLong(), lonCells.toLong()).toInt()
        var nearest = Double.POSITIVE_INFINITY
        for (row in latCell(max(-90.0, lat - rLat))..latCell(min(90.0, lat + rLat))) {
            for (k in 0 until lonSpan) {
                var i = heads[key(row, (lonStart + k) % lonCells)] ?: continue
                while (i >= 0) {
                    val pointLon = route.longitudes[i]
                    val metres = RouteFollower.distance(lat, lon, route.latitudes[i], lon + longitudeDifference(lon, pointLon))
                    if (metres < nearest) {
                        if (any && metres < within) return metres
                        nearest = metres
                    }
                    i = next[i]
                }
            }
        }
        return if (nearest < within) nearest else Double.POSITIVE_INFINITY
    }

    private fun latCell(lat: Double): Int = floor(lat / cellLat).toInt()

    private fun lonCell(lon: Double): Int = Math.floorMod(floor((lon + 180.0) / cellLon).toInt(), lonCells)

    companion object {
        /** [to] less [from], degrees of longitude, the shorter way round: -180 up to 180. */
        fun longitudeDifference(from: Double, to: Double): Double = ((to - from) % 360.0 + 540.0) % 360.0 - 180.0

        private fun key(row: Int, column: Int): Long = (row.toLong() shl 32) or (column.toLong() and 0xFFFFFFFFL)

        /** The least cosine of latitude a cell's width is worked out with, so near a pole the cells stay few. */
        private const val MIN_COS = 0.01

        private const val METRES_PER_DEGREE = 6_371_000.0 * Math.PI / 180.0
    }
}

/**
 * The preview's two files and their format: [PreviewRequest] in, the chosen route out.
 * Pure JVM, so the host test checks the round trip. A version number leads each file, so
 * a file left by another build is refused rather than misread.
 */
object RoutePreview {
    /** How many alternatives the preview and the car screen's Routes offer, beyond the route itself ([AlternativeFinder]). */
    const val ALTERNATIVES = 4

    /**
     * A route sharing more than this fraction of its points with another is the same way:
     * the traffic offer's test against a way kept or a bubble ([TrafficFeed.sameWay]). The
     * alternatives themselves are chosen by road of their own ([AlternativeFinder.choose]).
     */
    const val DUPLICATE_SHARE = 0.8

    fun directory(filesDir: File): File = File(filesDir, "preview")

    fun requestFile(filesDir: File): File = File(directory(filesDir), "request.bin")

    fun choiceFile(filesDir: File): File = File(directory(filesDir), "choice.bin")

    @Throws(IOException::class)
    fun writeRequest(file: File, request: PreviewRequest) = write(file) { out ->
        out.writeLong(request.token)
        out.writeDouble(request.fromLat)
        out.writeDouble(request.fromLon)
        out.writeDouble(request.toLat)
        out.writeDouble(request.toLon)
        out.writeDouble(request.startBearing ?: Double.NaN)
        val o = request.options
        for (flag in listOf(o.avoidHighways, o.avoidTolls, o.avoidUnpaved, o.bypassTowns, o.allowTracks, o.learnPace, o.showAlternatives)) {
            out.writeBoolean(flag)
        }
        out.writeInt(o.topSpeedKmh)
        out.writeInt(o.etaPercent)
        out.writeInt(o.tollSavingPercent)
        writeRoute(out, request.route)
    }

    @Throws(IOException::class)
    fun readRequest(file: File): PreviewRequest = read(file) { input ->
        // A request is only ever read by the build that wrote it, a moment before; one
        // left by another build is refused rather than read with the wrong flags.
        val version = (input as VersionedInput).version
        if (version != VERSION) throw IOException("preview request version $version, expected $VERSION")
        val token = input.readLong()
        val fromLat = input.readDouble()
        val fromLon = input.readDouble()
        val toLat = input.readDouble()
        val toLon = input.readDouble()
        val bearing = input.readDouble().takeUnless { it.isNaN() }
        val flags = BooleanArray(7) { input.readBoolean() }
        val options = RouteOptions(
            avoidHighways = flags[0],
            avoidTolls = flags[1],
            avoidUnpaved = flags[2],
            bypassTowns = flags[3],
            allowTracks = flags[4],
            learnPace = flags[5],
            showAlternatives = flags[6],
            topSpeedKmh = input.readInt(),
            etaPercent = input.readInt(),
            tollSavingPercent = input.readInt(),
        ).repaired()
        PreviewRequest(token, fromLat, fromLon, toLat, toLon, bearing, options, readRoute(input))
    }

    /** The route chosen, and which [PreviewRequest.token] it was chosen against. */
    @Throws(IOException::class)
    fun writeChoice(file: File, token: Long, route: Route) = write(file) { out ->
        out.writeLong(token)
        writeRoute(out, route)
    }

    @Throws(IOException::class)
    fun readChoice(file: File): Pair<Long, Route> = read(file) { input -> input.readLong() to readRoute(input) }

    internal fun writeRoute(out: DataOutputStream, route: Route) {
        out.writeInt(route.points)
        for (i in 0 until route.points) {
            out.writeDouble(route.latitudes[i])
            out.writeDouble(route.longitudes[i])
            out.writeFloat(route.pointSeconds.getOrElse(i) { Float.NaN })
        }
        out.writeInt(route.distanceM)
        out.writeInt(route.seconds)
        out.writeInt(route.topSpeedKmh)
        out.writeDouble(route.via?.get(0) ?: Double.NaN)
        out.writeDouble(route.via?.get(1) ?: Double.NaN)
        out.writeInt(route.maneuverIndices.size)
        for (k in route.maneuverIndices.indices) {
            out.writeInt(route.maneuverIndices[k])
            out.writeInt(route.exitNumbers[k])
            out.writeInt(route.commands[k])
        }
        out.writeInt(route.roadStarts.size)
        for (k in route.roadStarts.indices) {
            out.writeInt(route.roadStarts[k])
            val name = route.roadNames[k]
            out.writeBoolean(name != null)
            if (name != null) out.writeUTF(name)
        }
        // Version 3 (P9): whether traffic's no-go points shaped it, so "Traffic © HERE" is
        // still owed after a restart, and whether it goes through a closure. Two
        // flags; nothing of HERE's.
        out.writeBoolean(route.trafficShaped)
        out.writeBoolean(route.closuresOpened)
        // Version 4: each maneuver's exit sign, so a restart keeps "Exit 23A" on the card.
        val signs = route.exitSigns.size == route.maneuverIndices.size
        for (k in route.maneuverIndices.indices) {
            val sign = if (signs) route.exitSigns[k] else null
            out.writeBoolean(sign != null)
            if (sign != null) {
                writeOptional(out, sign.number)
                writeOptional(out, sign.toward)
            }
        }
        // Version 5: each stretch's road class and surroundings, and the time adjustment
        // already on the times, so a restart keeps the learned pace's view of the route.
        val classes = route.paceClasses.size == route.points
        out.writeBoolean(classes)
        if (classes) out.write(route.paceClasses)
        out.writeDouble(route.timeScale)
        // Version 8: the speed limits, so a restart and a route chosen on the phone keep them.
        writeLimits(out, route.speedLimits)
        // Version 9: the lanes, for the same.
        writeLanes(out, route)
    }

    /**
     * Whether lanes are known; if so, for each maneuver its number of lanes, 0 for none, and
     * for each lane its number of directions, their codes from the left, and the code of the
     * one the route takes, 0 for none; then for each point whether its road is a fast one.
     */
    private fun writeLanes(out: DataOutputStream, route: Route) {
        val lanes = route.lanes
        val known = lanes.maneuvers.size == route.maneuverIndices.size && lanes.fastRoads.size == route.points
        out.writeBoolean(known)
        if (!known) return
        for (maneuver in lanes.maneuvers) {
            out.writeByte(maneuver?.size ?: 0)
            for (lane in maneuver.orEmpty()) {
                out.writeByte(lane.directions.size)
                for (direction in lane.directions) out.writeByte(direction.code)
                out.writeByte(lane.taken?.code ?: 0)
            }
        }
        for (fast in lanes.fastRoads) out.writeBoolean(fast)
    }

    private fun readLanes(input: DataInputStream, maneuvers: Int, points: Int): RouteLanes {
        if (!input.readBoolean()) return RouteLanes.NONE
        val lanes = List(maneuvers) {
            val count = count(input.readUnsignedByte(), RouteLanes.MAX_LANES)
            if (count == 0) null else readManeuverLanes(input, count)
        }
        return RouteLanes(lanes, BooleanArray(points) { input.readBoolean() })
    }

    private fun readManeuverLanes(input: DataInputStream, count: Int): List<Lane> {
        val lanes = List(count) {
            val directions = List(count(input.readUnsignedByte(), Lane.MAX_DIRECTIONS)) { laneDirection(input.readUnsignedByte()) }
            val taken = input.readUnsignedByte().let { if (it == 0) null else laneDirection(it) }
            try {
                Lane(directions, taken)
            } catch (e: IllegalArgumentException) {
                throw IOException("route file has a lane that is not one", e)
            }
        }
        if (!RouteLanes.valid(lanes)) throw IOException("route file has lanes the route uses none of")
        return lanes
    }

    private fun laneDirection(code: Int): LaneDirection =
        LaneDirection.of(code) ?: throw IOException("route file lane direction out of range: $code")

    /** Each stretch's start and signed number, 0 for no limit, then for a limit whether it is in mph. */
    private fun writeLimits(out: DataOutputStream, limits: RouteLimits) {
        out.writeInt(limits.starts.size)
        for (k in limits.starts.indices) {
            val limit = limits.limits[k]
            out.writeInt(limits.starts[k])
            out.writeInt(limit?.value ?: 0)
            if (limit != null) out.writeBoolean(limit.unit == SpeedUnit.MPH)
        }
    }

    private fun readLimits(input: DataInputStream, points: Int): RouteLimits {
        val stretches = count(input.readInt(), points)
        val starts = IntArray(stretches)
        val limits = arrayOfNulls<SpeedLimit>(stretches)
        for (k in 0 until stretches) {
            starts[k] = input.readInt()
            if (starts[k] !in 0 until points) throw IOException("route file has a speed limit off the route")
            val value = input.readInt()
            if (value == 0) continue
            if (value !in SpeedLimit.SIGNED) throw IOException("route file speed limit out of range")
            limits[k] = SpeedLimit(value, if (input.readBoolean()) SpeedUnit.MPH else SpeedUnit.KMH)
        }
        return RouteLimits(starts, limits)
    }

    private fun writeOptional(out: DataOutputStream, value: String?) {
        out.writeBoolean(value != null)
        if (value != null) out.writeUTF(value)
    }

    private fun readOptional(input: DataInputStream): String? = if (input.readBoolean()) input.readUTF() else null

    internal fun readRoute(input: DataInputStream): Route {
        val points = count(input.readInt(), MAX_POINTS)
        val latitudes = DoubleArray(points)
        val longitudes = DoubleArray(points)
        val seconds = FloatArray(points)
        for (i in 0 until points) {
            latitudes[i] = input.readDouble()
            longitudes[i] = input.readDouble()
            seconds[i] = input.readFloat()
        }
        val distance = input.readInt()
        val total = input.readInt()
        val topSpeed = input.readInt()
        val viaLat = input.readDouble()
        val viaLon = input.readDouble()
        val via = if (viaLat.isNaN() || viaLon.isNaN()) null else doubleArrayOf(viaLat, viaLon)
        val maneuvers = count(input.readInt(), points)
        val indices = IntArray(maneuvers)
        val exits = IntArray(maneuvers)
        val commands = IntArray(maneuvers)
        for (k in 0 until maneuvers) {
            indices[k] = input.readInt()
            exits[k] = input.readInt()
            commands[k] = input.readInt()
        }
        val roads = count(input.readInt(), points)
        val starts = IntArray(roads)
        val names = arrayOfNulls<String>(roads)
        for (k in 0 until roads) {
            starts[k] = input.readInt()
            if (input.readBoolean()) names[k] = input.readUTF()
        }
        if (points < 2 || indices.any { it !in 0 until points } || starts.any { it !in 0 until points }) {
            throw IOException("route file is not a route")
        }
        // Version 2 files, written before P9, have neither flag.
        val version = (input as? VersionedInput)?.version ?: VERSION
        val shaped = version >= 3 && input.readBoolean()
        val opened = version >= 3 && input.readBoolean()
        val signs: Array<ExitSign?> = if (version >= 4) {
            Array(maneuvers) {
                if (input.readBoolean()) {
                    val number = readOptional(input)
                    val toward = readOptional(input)
                    if (number == null && toward == null) throw IOException("route file has an empty exit sign")
                    ExitSign(number, toward)
                } else {
                    null
                }
            }
        } else {
            emptyArray()
        }
        var classes = ByteArray(0)
        var scale = 1.0
        if (version >= 5) {
            if (input.readBoolean()) {
                classes = ByteArray(points)
                input.readFully(classes)
                if (classes.any { !PaceRoad.valid(it) }) throw IOException("route file has an unknown road class")
            }
            scale = input.readDouble()
            if (!(scale > 0.0 && scale < 10.0)) throw IOException("route file time scale out of range: $scale")
        }
        val limits = if (version >= 8) readLimits(input, points) else RouteLimits.NONE
        val lanes = if (version >= 9) readLanes(input, maneuvers, points) else RouteLanes.NONE
        val timed = if (seconds.any { it.isNaN() }) FloatArray(0) else seconds
        return Route(
            latitudes, longitudes, distance, total, indices, exits, commands, timed, starts, names, topSpeed, via,
            if (shaped) 1 else 0, opened, signs, classes, scale, speedLimits = limits, lanes = lanes,
        )
    }

    /** A file being read, and the version it was written at. */
    private class VersionedInput(stream: java.io.InputStream, val version: Int) : DataInputStream(stream)

    private fun count(value: Int, limit: Int): Int {
        if (value < 0 || value > limit) throw IOException("route file count out of range: $value")
        return value
    }

    internal fun <T> write(file: File, body: (DataOutputStream) -> T): T {
        val directory = file.parentFile
        if (directory != null && !directory.isDirectory && !directory.mkdirs()) throw IOException("cannot create $directory")
        // Staged and renamed, so the other process never reads half a file.
        val staged = File(file.path + ".part")
        try {
            val result = DataOutputStream(staged.outputStream().buffered()).use { out ->
                out.writeInt(VERSION)
                body(out)
            }
            if (!staged.renameTo(file)) throw IOException("cannot write ${file.name}")
            return result
        } finally {
            staged.delete()
        }
    }

    internal fun <T> read(file: File, body: (DataInputStream) -> T): T =
        DataInputStream(file.inputStream().buffered()).use { raw ->
            val version = raw.readInt()
            // A route or destination saved by an earlier version is still read, less what it lacks.
            if (version !in OLDEST_VERSION..VERSION) throw IOException("route file version $version, expected $VERSION")
            body(VersionedInput(raw, version))
        }

    /**
     * The named road a route drives furthest on that none of [others] use: how the preview
     * tells its options apart, "via I 35". Two alternatives that both leave the route on
     * the same road would otherwise both be "via" it. The road driven furthest when every
     * road it uses is also on another option; null when the map names none of it.
     */
    @JvmOverloads
    fun via(route: Route, others: List<Route> = emptyList()): String? {
        val taken = others.flatMapTo(HashSet()) { other -> other.roadNames.filterNotNull() }
        val metres = namedMetres(route) ?: return null
        return metres.filterKeys { it !in taken }.maxByOrNull { it.value }?.key ?: metres.maxByOrNull { it.value }?.key
    }

    /** Metres driven on each named road, or null when the route has no names. */
    private fun namedMetres(route: Route): Map<String, Double>? {
        if (route.roadStarts.isEmpty()) return null
        val metres = HashMap<String, Double>()
        for (k in route.roadStarts.indices) {
            val name = route.roadNames[k] ?: continue
            val end = if (k + 1 < route.roadStarts.size) route.roadStarts[k + 1] else route.points - 1
            var length = 0.0
            for (i in route.roadStarts[k] until end) {
                length += RouteFollower.distance(route.latitudes[i], route.longitudes[i], route.latitudes[i + 1], route.longitudes[i + 1])
            }
            metres[name] = (metres[name] ?: 0.0) + length
        }
        return metres.takeIf { it.isNotEmpty() }
    }

    /** The share of [candidate]'s points that are also points of [other]: routes over one road share its points exactly. */
    fun shared(candidate: Route, other: Route): Double {
        val points = HashSet<Long>(other.points * 2)
        for (i in 0 until other.points) points += key(other.latitudes[i], other.longitudes[i])
        var hits = 0
        for (i in 0 until candidate.points) if (key(candidate.latitudes[i], candidate.longitudes[i]) in points) hits++
        return hits.toDouble() / candidate.points
    }

    /** Whether [candidate] is a route already on offer under another name. */
    fun duplicate(candidate: Route, offered: List<Route>): Boolean = offered.any { shared(candidate, it) > DUPLICATE_SHARE }

    /**
     * Metres of [candidate] on steps neither end of which is a point of any of [others]:
     * the road it drives that they do not.
     */
    fun ownMetres(candidate: Route, others: List<Route>): Double {
        val points = HashSet<Long>()
        for (other in others) for (i in 0 until other.points) points += key(other.latitudes[i], other.longitudes[i])
        var metres = 0.0
        for (i in 0 until candidate.points - 1) {
            if (key(candidate.latitudes[i], candidate.longitudes[i]) in points || key(candidate.latitudes[i + 1], candidate.longitudes[i + 1]) in points) continue
            metres += RouteFollower.distance(candidate.latitudes[i], candidate.longitudes[i], candidate.latitudes[i + 1], candidate.longitudes[i + 1])
        }
        return metres
    }

    /** South, west, north and east edges around every route given, degrees. */
    fun bounds(routes: List<Route>): DoubleArray {
        var south = 90.0
        var west = 180.0
        var north = -90.0
        var east = -180.0
        for (route in routes) {
            for (i in 0 until route.points) {
                south = min(south, route.latitudes[i])
                north = max(north, route.latitudes[i])
                west = min(west, route.longitudes[i])
                east = max(east, route.longitudes[i])
            }
        }
        return doubleArrayOf(south, west, north, east)
    }

    private fun key(lat: Double, lon: Double): Long =
        (Math.round(lat * 1e6) shl 32) xor (Math.round(lon * 1e6) and 0xFFFFFFFFL)

    /**
     * 2: routes carry their via point. 3: and whether traffic shaped them (P9). 4: and their
     * exit signs. 5: and their pace classes and time scale. 6: a preview request carries
     * one flag fewer; routes are as at 5. 7: a preview request carries the toll saving after
     * the time adjustment; routes are as at 5. 8: routes carry their speed limits.
     * 9: and their maneuvers' lanes.
     */
    private const val VERSION = 9
    /** The oldest still read: 2, written before P9, as when 3 was current. */
    private const val OLDEST_VERSION = 2

    /** Bounds a corrupt count: Austin to Denver was 8,677 points. */
    private const val MAX_POINTS = 2_000_000
}
