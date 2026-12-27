package com.jw6ventures.headlink

/** What a spoken Navigate request finds, through the engine the phone's search uses. Pure JVM; blocking file reads. */
object VoicePlaces {
    /** Results kept for the pick list, and asked for when a road will re-rank them. */
    const val MAX_PLACES = 5
    private const val ROAD_LIMIT = 10

    /** A result this close to a point of the road named is "on" it. */
    private const val ROAD_NEAR_M = 1_500.0

    /**
     * The places for [query], best first, from the vehicle at [near]. Only direct matches when
     * there are any: a driver is not read what is merely like a thing that was found, nor the
     * bus stop beside it, which by ear has the same name.
     */
    fun find(search: AddressSearch, query: PlaceQuery, near: Pair<Double, Double>?): List<Place> {
        val road = query.road
        val numbered = query.what.firstOrNull()?.isDigit() == true
        val limit = if (road != null && !numbered) ROAD_LIMIT else MAX_PLACES
        // "1100 on Congress Avenue" is one address; "the Walmart on 79" is a place near a road.
        val what = if (road != null && numbered) "${query.what} $road" else query.what
        val town = query.town?.let { search.town(it, near?.first, near?.second) }
        val found = when {
            query.town == null -> search.suggest(what, near?.first, near?.second, limit)
            town == null || numbered -> search.suggest("$what, ${query.town}", near?.first, near?.second, limit)
            else -> inTown(search, what, town, limit)
        }
        val answers = found.filter(::answers).ifEmpty { found.filter { it.isDirect } }.ifEmpty { found }
        val centre = town?.let { it.latitude to it.longitude } ?: near
        val ranked = if (road == null || numbered || centre == null) answers else byRoad(answers, search.roadPoints(road, centre.first, centre.second))
        return ranked.take(MAX_PLACES).map { s ->
            val metres = near?.let { PoiRules.metres(it.first, it.second, s.latitude, s.longitude) }
            Place(s.label, s.detail, s.latitude, s.longitude, metres, s.match, s.asked)
        }
    }

    /** In [town]; then a place of that name outside it, the nearest to it; then what is like it in the town. */
    private fun inTown(search: AddressSearch, what: String, town: ObfCity, limit: Int): List<Suggestion> {
        fun ask(area: SearchArea, type: ResultType?) = search.search(SearchRequest(what, area, type, limit = limit, enough = 1))
        val there = ask(SearchArea.Town(town.name, town.latitude, town.longitude), null)
        if (there.any(::answers)) return there
        val outside = ask(SearchArea.Around(town.latitude, town.longitude), ResultType.PLACES)
        return if (there.isEmpty() || outside.any(::answers)) outside else there
    }

    /** Whether [found] is what was asked for, and not a bus stop named after it. */
    private fun answers(found: Suggestion): Boolean =
        found.isDirect && found.poi?.let { PlaceNames.isStop(it.category, it.subcategory, it.kind) } != true

    /** Results within [ROAD_NEAR_M] of the road first, nearest first; the rest after, in their own order. */
    private fun byRoad(found: List<Suggestion>, points: List<Pair<Double, Double>>): List<Suggestion> {
        if (points.isEmpty()) return found
        val metres = found.associateWith { s -> points.minOf { (lat, lon) -> PoiRules.metres(lat, lon, s.latitude, s.longitude) } }
        val (on, off) = found.partition { metres.getValue(it) <= ROAD_NEAR_M }
        return on.sortedBy { metres.getValue(it) } + off
    }
}

/** How the assistant says and shows places, and that one is not what was asked for. */
internal object PlaceWording {
    private val ORDINALS = listOf("First", "Second", "Third")

    /** One place, asked about: found, standing in for what wasn't, or [picked] from a list that said so. */
    fun confirm(place: Place, picked: Boolean, unit: SpeedUnit): String = when {
        place.isDirect -> "${spoken(place, unit)}. Go there?"
        picked -> "${spoken(place, unit)}, is ${VoiceSay.NOT_EXACT}. Go there?"
        place.match == MatchQuality.ESTIMATED ->
            "I couldn't find ${place.asked} exactly. The closest is the estimated position of ${spoken(place, unit)}. Go there?"
        else -> "I couldn't find ${place.asked}. The closest is ${spoken(place, unit)}. Go there?"
    }

    /** Several: two or three read out, more as numbers on the map. */
    fun pick(places: List<Place>, unit: SpeedUnit): String {
        val noneDirect = places.none { it.isDirect }
        val lead = if (noneDirect) "I couldn't find ${places[0].asked}. The closest are" else "I found ${places.size} places"
        if (places.size > ORDINALS.size) {
            val inexact = places.indices.filter { !places[it].isDirect }.map { it + 1 }
            val note = when {
                noneDirect || inexact.isEmpty() -> ""
                inexact.size == 1 -> "Number ${inexact[0]} is ${VoiceSay.NOT_EXACT}. "
                else -> "Numbers ${inexact.dropLast(1).joinToString(", ")} and ${inexact.last()} are not exact matches. "
            }
            return "$lead${if (noneDirect) " " else ", "}${VoiceSay.ON_MAP} $note${VoiceSay.SAY_A_NUMBER}"
        }
        val each = places.mapIndexed { i, place ->
            val note = if (noneDirect || place.isDirect) "" else ", ${VoiceSay.NOT_EXACT}"
            "${ORDINALS[i]}, ${spoken(place, unit)}$note."
        }
        return "$lead${if (noneDirect) ":" else "."} ${each.joinToString(" ")} Which one?"
    }

    /** A place row's second line: that it isn't exact, its detail, then its distance when known. */
    fun detail(place: Place, unit: SpeedUnit): String = listOfNotNull(
        if (place.isDirect) null else VoiceSay.NOT_EXACT.replaceFirstChar { it.uppercase() },
        place.detail.ifEmpty { null },
        place.metres?.let { distance(it, unit) },
    ).joinToString(" · ")

    /** A place as said: its label, then its distance when known. */
    private fun spoken(place: Place, unit: SpeedUnit): String = place.metres?.let { "${place.label}, ${distance(it, unit)}" } ?: place.label

    private fun distance(metres: Double, unit: SpeedUnit): String = SpokenText.distance(metres, unit)
}
