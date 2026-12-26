package com.jw6ventures.headlink

import net.osmand.binary.BinaryMapIndexReader
import net.osmand.binary.BinaryMapRouteReaderAdapter.RouteSubregion
import net.osmand.binary.RouteDataObject
import net.osmand.router.GeneralRouter
import net.osmand.router.RoutingConfiguration
import net.osmand.util.MapUtils
import java.io.IOException
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos

/**
 * A road near the fix: how far it is, and its limit the way the vehicle goes, or null for none.
 * Only a road [along] the way the vehicle travels may be the one it is on, not one that crosses it.
 */
class NearRoad(val distanceM: Double, val limit: SpeedLimit?, val along: Boolean)

/**
 * The roads round the vehicle, read from OsmAnd's routing data a tile at a time, for
 * [SpeedLimitLookup]. Pure JVM, so the host tests run this same class.
 *
 * **Its own everything.** It shares nothing with [OsmAndRouter]: a search holds the router's
 * readers for minutes, and OsmAnd's car profile keeps lookup tables that every copy of it
 * made from one parse writes to, so this parses `routing.xml` for itself.
 *
 * **Memory.** Only the [BLOCK_TILES] tiles round the vehicle are kept, each with the roads
 * that cross it, and a tile left behind is let go before another is read. The maps' index
 * of boxes, which OsmAnd's reader would otherwise keep for everywhere it has been, is let
 * go after each reading too.
 *
 * Not thread-safe: one thread of its own.
 */
class NearbyRoads(maps: () -> List<OsmAndRouter.MapFile>) {
    /** A road a car may drive, its one-way rule for a car (above 0 as stored, below 0 against, 0 both), and the box round it. */
    private class Road(val data: RouteDataObject, val oneway: Int) {
        val xs = 0 until data.pointsLength
        val left = xs.minOf(data::getPoint31XTile)
        val right = xs.maxOf(data::getPoint31XTile)
        val top = xs.minOf(data::getPoint31YTile)
        val bottom = xs.maxOf(data::getPoint31YTile)

        fun meets(l: Int, t: Int, r: Int, b: Int): Boolean = left <= r && right >= l && top <= b && bottom >= t
    }

    private data class Tile(val x: Int, val y: Int)

    private val readers = RoutingReaders(maps)
    private var readFrom: Set<String> = emptySet()
    private val tiles = HashMap<Tile, List<Road>>()

    private val profiles by lazy { RoutingConfiguration.parseDefault() }

    /** The car profile, new for each reading: it remembers every map region and set of tags it is asked about. */
    private fun car(): GeneralRouter {
        // The memory limits are a search's, and nothing is searched here.
        val limits = RoutingConfiguration.RoutingMemoryLimits(RoutingConfiguration.DEFAULT_MEMORY_LIMIT, RoutingConfiguration.DEFAULT_NATIVE_MEMORY_LIMIT)
        return profiles.build("car", null, limits, OsmAndRouter.profileParameters(RouteOptions())).router
    }

    /** Tiles read since this was made, for the report. */
    var tilesRead = 0
        private set

    /** Tiles kept now: never more than [BLOCK_TILES]. */
    val tilesKept: Int get() = tiles.size

    /**
     * The roads within [REACH_M] of ([lat], [lon]) that a car may drive within [HEADING_DEG]
     * of [heading], and those that cross it, each at the nearest of its stretches that do; a
     * road driven only the other way, as the other carriageway is, is neither. Service roads are left
     * out (James, 25 December 2026), and so is a ferry, which the car profile takes but is no
     * road. Throws when a map will not read; the next call starts clean.
     */
    @Throws(IOException::class)
    fun near(lat: Double, lon: Double, heading: Double): List<NearRoad> {
        val x = MapUtils.get31TileNumberX(lon)
        val y = MapUtils.get31TileNumberY(lat)
        readBlock(x shr TILE_SHIFT, y shr TILE_SHIFT)
        val reach = ceil(REACH_M / (EQUATOR_M * cos(Math.toRadians(lat)) / TILES_31)).toInt() + 1
        // A road that crosses several tiles is found once in each, always the same: nothing
        // here counts roads, and an id would not tell, a way cut where two maps meet having one.
        return tiles.values.asSequence().flatten()
            .filter { it.meets(x - reach, y - reach, x + reach, y + reach) }
            .flatMap { nearest(it, lat, lon, heading) }
            .toList()
    }

    /** Closes the maps and lets the tiles go. */
    fun close() {
        readers.close()
        tiles.clear()
        readFrom = emptySet()
    }

    /** [road] as one along [heading], as one that crosses it, as both when it bends, or as neither. */
    private fun nearest(road: Road, lat: Double, lon: Double, heading: Double): List<NearRoad> {
        var along: Stretch? = null
        var across: Stretch? = null
        for (i in 0 until road.data.pointsLength - 1) {
            val aLat = MapUtils.get31LatitudeY(road.data.getPoint31YTile(i))
            val aLon = MapUtils.get31LongitudeX(road.data.getPoint31XTile(i))
            val bLat = MapUtils.get31LatitudeY(road.data.getPoint31YTile(i + 1))
            val bLon = MapUtils.get31LongitudeX(road.data.getPoint31XTile(i + 1))
            val off = MapUtils.getOrthogonalDistance(lat, lon, aLat, aLon, bLat, bLon)
            if (off > REACH_M) continue
            val turned = turn(RouteFollower.bearing(aLat, aLon, bLat, bLon), heading)
            if (road.oneway >= 0 && turned <= HEADING_DEG) {
                along = nearer(along, off, forward = true)
            } else if (road.oneway <= 0 && 180.0 - turned <= HEADING_DEG) {
                along = nearer(along, off, forward = false)
            } else if (turned > HEADING_DEG && 180.0 - turned > HEADING_DEG) {
                across = nearer(across, off, forward = road.oneway >= 0)
            }
        }
        return listOfNotNull(along?.of(road, along = true), across?.of(road, along = false))
    }

    /** One stretch of a road, [offM] from the fix, and which way it is driven. */
    private class Stretch(val offM: Double, val forward: Boolean) {
        fun of(road: Road, along: Boolean) = NearRoad(offM, OsmAndSpeedLimit.of(road.data, forward), along)
    }

    private fun nearer(than: Stretch?, offM: Double, forward: Boolean): Stretch =
        if (than != null && than.offM <= offM) than else Stretch(offM, forward)

    /** Makes [tiles] the block round tile ([x], [y]), reading only what it lacks. */
    private fun readBlock(x: Int, y: Int) {
        val open = readers.current()
        if (readers.ids != readFrom) {
            // Another set of maps, or a map replaced: what was read may no longer hold.
            tiles.clear()
            readFrom = readers.ids
        }
        val wanted = (-1..1).flatMap { dx -> (-1..1).map { dy -> Tile(x + dx, y + dy) } }.filter { it.x in WORLD && it.y in WORLD }
        tiles.keys.retainAll(wanted.toSet())
        val missing = wanted.filter { it !in tiles }
        if (missing.isEmpty()) return
        val found = missing.associateWith { ArrayList<Road>() }
        for (reader in open) {
            var read = false
            try {
                readTiles(reader, found)
                read = true
            } finally {
                if (!read) readers.drop(reader)
            }
        }
        tiles.putAll(found)
        tilesRead += found.size
    }

    /** Adds to each of [found]'s tiles the roads of [reader]'s map that cross it. */
    private fun readTiles(reader: BinaryMapIndexReader, found: Map<Tile, MutableList<Road>>) {
        // One block of the file often covers several of the tiles: decoded once for them all.
        val blocks = IdentityHashMap<RouteSubregion, List<Road>>()
        val car = car()
        for ((tile, roads) in found) {
            val left = tile.x shl TILE_SHIFT
            val top = tile.y shl TILE_SHIFT
            val right = left + TILE_LAST
            val bottom = top + TILE_LAST
            val request = BinaryMapIndexReader.buildSearchRouteRequest(left, right, top, bottom, null)
            for (region in reader.routingIndexes) {
                for (block in reader.searchRouteIndexTree(request, region.subregions)) {
                    roads += blocks.getOrPut(block) { drivable(reader.loadRouteIndexData(block), car) }.filter { it.meets(left, top, right, bottom) }
                }
            }
        }
        for (region in reader.routingIndexes) for (root in region.subregions) root.subregions = null
    }

    private fun drivable(roads: List<RouteDataObject?>, car: GeneralRouter): List<Road> = roads.filterNotNull()
        .filter { it.pointsLength > 1 && it.highway != null && it.highway != "service" && car.acceptLine(it) }
        .map { Road(it, car.isOneWay(it)) }

    companion object {
        /** How far from a road the vehicle may be and still be on it, metres. */
        const val SNAP_M = 30.0

        /** How far roads are looked for: far enough that one clearly farther than a road at [SNAP_M] is known to be. */
        const val REACH_M = SNAP_M + SureLimit.CLEARLY_FARTHER_M

        /** The most a road may differ from the way the vehicle travels, degrees. */
        const val HEADING_DEG = 45.0

        /** The three-by-three block of tiles kept. */
        const val BLOCK_TILES = 9

        /** Tiles of zoom 16, about 500 m across in Texas, in OsmAnd's 31-bit coordinates. */
        private const val TILE_SHIFT = 31 - 16
        private const val TILE_LAST = (1 shl TILE_SHIFT) - 1
        private val WORLD = 0 until (1 shl 16)

        private const val EQUATOR_M = 40_075_016.7
        private const val TILES_31 = 2_147_483_648.0

        /** Degrees between two headings, 0..180. */
        fun turn(a: Double, b: Double): Double = abs((a - b + 540.0) % 360.0 - 180.0)
    }
}
