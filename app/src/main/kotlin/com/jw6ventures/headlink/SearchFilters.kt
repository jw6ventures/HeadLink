package com.jw6ventures.headlink

import java.time.ZoneId

/** Where the phone's search looks. */
enum class SearchWhere { NEAR_ME, TOWN, NEAR_DESTINATION, ALONG_ROUTE }

/** What there is to search around when a search starts. */
class SearchPoints(
    /** The vehicle, else the phone; null when neither is known. */
    val here: Pair<Double, Double>?,
    val destination: Pair<Double, Double>? = null,
    /** The route from where the vehicle is on it, and how far off it counts; null with no route. */
    val route: SearchArea.AlongRoute? = null,
) {
    override fun toString(): String = "SearchPoints"
}

/**
 * The search screen's filters (docs/phone-app.md, "Search"), as choices and as the
 * [SearchRequest] they make. Pure JVM. Held by the screen alone and gone with it.
 */
data class SearchFilters(
    val type: ResultType? = null,
    val category: PoiKind? = null,
    val where: SearchWhere = SearchWhere.NEAR_ME,
    /** The town for [SearchWhere.TOWN]. */
    val town: SearchArea.Town? = null,
    val maxMetres: Double? = null,
    val openNow: Boolean = false,
) {
    val any: Boolean get() = this != NONE

    /** A category or Open now asks for places by itself, with nothing typed. */
    val listsPlaces: Boolean get() = category != null || openNow

    /** Another [type]; a category and Open now are of places only, and go with any other type. */
    fun withType(type: ResultType?): SearchFilters =
        if (type == null || type == ResultType.PLACES) copy(type = type) else copy(type = type, category = null, openNow = false)

    /** Another [category], and a type that has one. */
    fun withCategory(category: PoiKind?): SearchFilters = copy(category = category).placesIf(category != null)

    fun withOpenNow(on: Boolean): SearchFilters = copy(openNow = on).placesIf(on)

    private fun placesIf(needed: Boolean) = if (needed && type != ResultType.PLACES) copy(type = null) else this

    /** Without a choice [points] no longer has a place for: the destination was cleared, or the route. */
    fun fitting(points: SearchPoints): SearchFilters = when {
        where == SearchWhere.NEAR_DESTINATION && points.destination == null -> copy(where = SearchWhere.NEAR_ME)
        where == SearchWhere.ALONG_ROUTE && points.route == null -> copy(where = SearchWhere.NEAR_ME)
        else -> this
    }

    /** Where to search, given [points]. */
    private fun area(points: SearchPoints): SearchArea = when (where) {
        SearchWhere.NEAR_ME -> around(points.here)
        SearchWhere.TOWN -> town ?: around(points.here)
        SearchWhere.NEAR_DESTINATION -> around(points.destination ?: points.here)
        SearchWhere.ALONG_ROUTE -> points.route ?: around(points.here)
    }

    /** Whether there is anything to measure a distance from. */
    fun measures(points: SearchPoints): Boolean = area(points) !== SearchArea.Anywhere

    /** The search for [text], which is taken as nothing typed while it is too short to search. */
    fun request(text: String, points: SearchPoints, saved: List<SavedPlace>, nowMs: Long, zone: ZoneId): SearchRequest {
        return SearchRequest(
            if (long(text)) text.trim() else "", area(points), type, category, maxMetres,
            if (openNow) nowMs else null, zone, saved, LIMIT, ENOUGH,
        )
    }

    private fun around(point: Pair<Double, Double>?): SearchArea =
        if (point == null) SearchArea.Anywhere else SearchArea.Around(point.first, point.second)

    /** What the screen says besides its [results], found from [points]: null for nothing. */
    fun note(results: Int, text: String, maps: Boolean, points: SearchPoints): SearchNote? = when {
        !maps -> SearchNote.NO_MAPS
        maxMetres != null && !measures(points) -> SearchNote.NO_LOCATION
        results > 0 -> null
        !long(text) && !listsPlaces -> SearchNote.START
        openNow -> SearchNote.NOTHING_OPEN
        any -> SearchNote.NOTHING_FILTERED
        else -> SearchNote.NOTHING
    }

    override fun toString(): String =
        "SearchFilters(type=$type, category=$category, where=$where, limited=${maxMetres != null}, openNow=$openNow)"

    companion object {
        val NONE = SearchFilters()

        /** Shorter text is not searched: one letter matches half of Texas. */
        const val MIN_CHARS = 3

        /** Rows the screen lists: past this a driver types another word instead of scrolling. */
        const val LIMIT = 100

        /** Direct matches after which places are looked for no farther out. */
        const val ENOUGH = 25

        fun long(text: String): Boolean = text.trim().length >= MIN_CHARS

        /** The Distance filter's choices, in [unit]. */
        fun distances(unit: SpeedUnit): List<Int> = if (unit == SpeedUnit.MPH) listOf(1, 5, 10, 25, 50) else listOf(2, 10, 20, 50, 100)

        fun metres(distance: Int, unit: SpeedUnit): Double = distance * if (unit == SpeedUnit.MPH) AheadSearch.METRES_PER_MILE else 1_000.0
    }
}

/** What the search screen says when a list alone doesn't. */
enum class SearchNote { NO_MAPS, NO_LOCATION, START, NOTHING, NOTHING_FILTERED, NOTHING_OPEN }

/** One result as the screen writes it. */
class SearchRow(
    val title: String,
    /** City and neighbourhood of an address, what a place is; may be empty. */
    val secondary: String,
    /** From the search point, or along the route; "" when neither is known. */
    val distance: String,
    /** "Open now", "Open 24 hours" or "Closed now"; null when the map has no hours it can be sure of. */
    val hours: String?,
    /** Why this isn't what was asked for; null on a direct match. */
    val callOut: String?,
    /** [hours] says it is closed. */
    val closed: Boolean = false,
) {
    override fun toString(): String = "SearchRow(exact=${callOut == null})"

    companion object {
        fun of(s: Suggestion, unit: SpeedUnit, nowMs: Long, zone: ZoneId, words: DashboardWords): SearchRow {
            val isAddress = s.kind in ResultType.ADDRESSES.kinds
            // "1100 Congress Avenue, Austin": the street, then the town under it.
            val title = if (isAddress) s.label.substringBeforeLast(", ") else s.label
            val town = if (isAddress) s.label.substringAfterLast(", ", "") else ""
            val open = PoiRules.openNow(s.poi?.openingHours, nowMs, zone)
            return SearchRow(
                title,
                listOf(town, s.detail.replaceFirstChar { it.uppercase() }).filter { it.isNotEmpty() }.joinToString(" · "),
                s.metres?.let { unit.distance(it, words) }.orEmpty(),
                open?.let { words[it.word] },
                s.reason.takeUnless { s.isDirect },
                closed = open == OpenNow.CLOSED,
            )
        }
    }
}
