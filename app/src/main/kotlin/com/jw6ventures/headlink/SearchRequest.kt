package com.jw6ventures.headlink

import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** What a result may be: the phone's Type filter. */
enum class ResultType(val kinds: Set<SuggestionKind>) {
    ADDRESSES(setOf(SuggestionKind.EXACT, SuggestionKind.INTERPOLATED, SuggestionKind.CLOSEST, SuggestionKind.STREET)),
    PLACES(setOf(SuggestionKind.POI)),
    CITIES(setOf(SuggestionKind.CITY, SuggestionKind.POSTCODE)),
    SAVED(setOf(SuggestionKind.FAVORITE, SuggestionKind.RECENT)),
}

/** Where a search looks, and what its distances are measured from. */
sealed class SearchArea {
    /** Everywhere, nearest ([latitude], [longitude]) first. */
    class Around(val latitude: Double, val longitude: Double) : SearchArea()

    /** Everywhere, in no order of distance: no position is known. */
    object Anywhere : SearchArea()

    /** One town: its own streets, and everything else within [RADIUS_M] of its middle. */
    class Town(val name: String, val latitude: Double, val longitude: Double) : SearchArea() {
        override fun toString(): String = "Town"

        companion object {
            const val RADIUS_M = 15_000.0
        }
    }

    /** What is ahead within [widthM] of the route, measured along it ([AheadCorridor]). */
    class AlongRoute(val corridor: AheadCorridor, val widthM: Double) : SearchArea()
}

/** A favorite or a recent destination, as the search may offer it. */
class SavedPlace(val name: String, val latitude: Double, val longitude: Double, val recent: Boolean) {
    override fun toString(): String = "SavedPlace(recent=$recent)"
}

/** One search: the words and every filter. The words may be empty when [category] is given. */
class SearchRequest(
    val text: String,
    val area: SearchArea,
    /** Only results of this type; null for any. */
    val type: ResultType? = null,
    /** Only places of this kind; null for any. */
    val category: PoiKind? = null,
    /** Nothing farther than this from the search point, so nothing at all with no such point; null for no limit. */
    val maxMetres: Double? = null,
    /** Only places the map says are open at this time, in ms; null to ask nothing of the hours. */
    val openAt: Long? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val saved: List<SavedPlace> = emptyList(),
    val limit: Int = 8,
    /** Direct matches after which the search looks no farther out. */
    val enough: Int = limit,
) {
    /** Whether results of [wanted] may be given. A category and Open now are said of places alone. */
    fun wants(wanted: ResultType): Boolean =
        if (category != null || openAt != null) wanted == ResultType.PLACES && (type == null || type == wanted)
        else type == null || type == wanted

    override fun toString(): String = "SearchRequest(type=$type, category=$category)"
}

internal class Point(val lat: Double, val lon: Double)

/**
 * Whether a point is within what a request asks for, and how far it is from the search
 * point. One per search.
 */
internal class Reach(area: SearchArea, private val maxMetres: Double?) {
    /** The search point; null when there is none, or it is the route. */
    val centre: Point? = when (area) {
        is SearchArea.Around -> Point(area.latitude, area.longitude)
        is SearchArea.Town -> Point(area.latitude, area.longitude)
        else -> null
    }
    private val along = area as? SearchArea.AlongRoute
    private val inTown = area is SearchArea.Town

    /** Boxes round the route's stretches: most points are outside all of them, and are told so cheaply. */
    private val boxes: List<GeoBox> = along?.let { it.corridor.pieces(BOX_M, it.widthM) }.orEmpty()

    /** Whether distances mean anything here. */
    val measures: Boolean get() = centre != null || along != null

    /** Metres from the search point, or along the route; null when the point is outside. */
    fun metres(lat: Double, lon: Double): Double? {
        val metres = when {
            along != null -> {
                if (boxes.none { it.contains(lat, lon) }) return null
                val at = along.corridor.project(lat, lon) ?: return null
                if (at.offsetM > along.widthM || at.aheadM < AheadSearch.MIN_AHEAD_M) return null
                at.aheadM
            }
            centre != null -> PoiRules.metres(centre.lat, centre.lon, lat, lon)
            // How far is not known, which is not the same as near.
            maxMetres != null -> return null
            else -> 0.0
        }
        return if (maxMetres != null && metres > maxMetres) null else metres
    }

    /**
     * Whether a result of [kind] there is in the town searched, if it is one town. A street
     * belongs to a town by the map, however far out it runs; the rest by distance alone.
     */
    fun inTown(kind: SuggestionKind, lat: Double, lon: Double): Boolean =
        !inTown || centre == null || kind in ResultType.ADDRESSES.kinds ||
            PoiRules.metres(centre.lat, centre.lon, lat, lon) <= SearchArea.Town.RADIUS_M

    /** [metres], or the end of the world for a point outside: for choosing the nearest of several. */
    fun rough(lat: Double, lon: Double): Double = metres(lat, lon) ?: Double.MAX_VALUE

    /**
     * How far a town is, to choose which are worth reading; null when none of it can be
     * inside. A town's middle may lie outside while its streets do not, hence [TOWN_M].
     */
    fun townMetres(town: ObfCity): Double? {
        if (along != null) {
            if (boxes.none { grown(it, TOWN_M).contains(town.latitude, town.longitude) }) return null
            return along.corridor.project(town.latitude, town.longitude)?.offsetM
        }
        val metres = centre?.let { PoiRules.metres(it.lat, it.lon, town.latitude, town.longitude) }
            ?: return if (maxMetres == null) 0.0 else null
        val limit = min(maxMetres ?: Double.MAX_VALUE, if (inTown) SearchArea.Town.RADIUS_M else Double.MAX_VALUE)
        return if (metres > limit + TOWN_M) null else metres
    }

    /** Whether any of [source] may be within [radius] of the search point, or on the route. */
    fun touches(source: ObfSource, radius: Double): Boolean {
        val bounds = source.bounds ?: return true
        if (along != null) return boxes.any { it.intersects(bounds) }
        val point = centre ?: return true
        val limit = min(radius, maxMetres ?: radius)
        return limit.isInfinite() || grown(GeoBox(point.lat, point.lon, point.lat, point.lon), limit).intersects(bounds)
    }

    private fun grown(box: GeoBox, metres: Double): GeoBox {
        val lat = metres / METRES_PER_DEGREE
        val lon = lat / max(0.01, cos(Math.toRadians((box.south + box.north) / 2)))
        return GeoBox(box.south - lat, box.west - lon, box.north + lat, box.east + lon)
    }

    private companion object {
        const val METRES_PER_DEGREE = 6_371_000.0 * Math.PI / 180.0
        const val BOX_M = 5_000.0
        const val TOWN_M = 20_000.0
    }
}
