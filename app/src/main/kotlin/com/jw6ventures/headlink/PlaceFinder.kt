package com.jw6ventures.headlink

/**
 * Places by name or kind for one search: as typed around the search point, looking farther
 * out until enough are found, and with a town typed after the name ("HEB Round Rock") around
 * that town.
 */
internal class PlaceFinder(
    private val names: MapNames,
    private val run: SearchRun,
    private val files: List<ObfSource>,
    private val readings: List<AddressQuery>,
) {
    /** One way to read what was typed as a place. */
    private class Asked(
        /** The name; null for every place of [kind]. */
        val words: PlaceWords?,
        val kind: PoiKind?,
        /** The name as typed, to say back. */
        val typed: String,
        /** Around this town; null for the request's own area. */
        val town: ObfCity? = null,
        /** The least [NameLevel] that counts. */
        val level: Int = NameLevel.PREFIX,
        /** What was typed for [town] when that is only like its name, else "". */
        val townTyped: String = "",
    )

    private class Hit(val names: PlaceNames, val i: Int, val level: Int, val metres: Double) {
        val isStop: Boolean get() = names.what(i).isStop
    }

    private val request = run.request
    private val asked: List<Asked> by lazy { listOfNotNull(asWhole()) + withTown() }

    fun find() {
        for (asked in asked) add(asked, if (asked.town != null) around(asked, asked.town) else widening(asked))
    }

    /**
     * Places named like the one typed, near the search point if there are any, else anywhere;
     * and those named as typed in a town named like the one typed ("Walmart Rokdale").
     */
    fun similar() {
        for ((asked, town) in inSimilarTown()) {
            for (hit in best(around(asked, town.city)).take(MAX_SIMILAR)) suggest(hit, asked, town.unlikeness)
        }
        for (asked in asked) {
            val words = asked.words
            if (words == null || asked.level > NameLevel.PREFIX || Spelling.allowance(words.words.maxOf { it.length }) == 0) continue
            val near = alike(asked, words, SIMILAR_M)
            for ((hit, unlikeness) in near.ifEmpty { alike(asked, words, Double.POSITIVE_INFINITY) }) suggest(hit, asked, unlikeness)
        }
    }

    // ---- what was asked --------------------------------------------------------------------

    private fun asWhole(): Asked? {
        val first = readings.firstOrNull() ?: return Asked(null, request.category, "")
        val words = PlaceCategory.bare(first.nameText.split(' '))
        return of(words, readings.any { it.houseNumber != null }, null)
    }

    private fun withTown(): List<Asked> = townReadings().mapNotNull { q -> town(q)?.let { inTown(q, it) } }

    /** The readings whose town no map has, with each town spelled like it. */
    private fun inSimilarTown(): List<Pair<Asked, TownMatch>> = townReadings().filter { it.city != null && town(it) == null }.flatMap { q ->
        val towns = TownFinder(names, run)
        val alike = ArrayList<TownMatch>()
        for (source in files) run.reading(source) { alike += towns.similar(names.cities(source), q.city.orEmpty(), MAX_SIMILAR_TOWNS) }
        alike.sortedBy { it.unlikeness }.take(MAX_SIMILAR_TOWNS).mapNotNull { town -> inTown(q, town.city, q.cityTyped)?.let { it to town } }
    }

    /** The readings that are a place and then a town; none when the search is of one town already. */
    private fun townReadings(): List<AddressQuery> =
        if (request.area is SearchArea.Town) emptyList()
        else readings.filter { (it.city != null || it.zip != null) && it.streetRaw.isNotEmpty() }

    private fun inTown(q: AddressQuery, town: ObfCity, townTyped: String = ""): Asked? =
        of(PlaceCategory.bare(listOfNotNull(q.houseNumber?.text) + q.streetRaw.split(' ')), q.houseNumber != null, town, townTyped)

    private fun of(words: List<String>, numbered: Boolean, town: ObfCity?, townTyped: String = ""): Asked? {
        val typed = words.joinToString(" ")
        val kind = PlaceCategory.of(words)
        if (kind != null) return if (request.category == null || request.category == kind) Asked(null, kind, typed, town, townTyped = townTyped) else null
        // A house number is never part of a place's name, but for the places that are all of it: "7 Eleven".
        val level = if (numbered) NameLevel.EXACT else NameLevel.PREFIX
        return PlaceWords.of(words)?.let { Asked(it, request.category, typed, town, level, townTyped) }
    }

    /** The town a reading names in full, the largest and nearest of several. */
    private fun town(q: AddressQuery): ObfCity? {
        val towns = TownFinder(names, run)
        val found = ArrayList<ObfCity>()
        for (source in files) run.reading(source) {
            towns.named(names.cities(source), q).firstOrNull { it.level == NameLevel.FULL }?.let { found += it.city }
        }
        return found.minWithOrNull(compareBy<ObfCity> { it.type.ordinal }.thenBy { run.reach.townMetres(it) ?: Double.MAX_VALUE })
    }

    // ---- where to look ---------------------------------------------------------------------

    private fun around(asked: Asked, town: ObfCity): List<Hit> {
        val hits = ArrayList<Hit>()
        for (source in files) {
            val reach = Reach(SearchArea.Town(town.name, town.latitude, town.longitude), null)
            if (!reach.touches(source, SearchArea.Town.RADIUS_M)) continue
            hits += scan(source, asked).filter { hit ->
                PoiRules.metres(town.latitude, town.longitude, hit.names.latitude(hit.i), hit.names.longitude(hit.i)) <= SearchArea.Town.RADIUS_M
            }
        }
        return hits
    }

    /** The hits within the smallest of [RINGS] that holds enough of them; a file is read once a ring reaches it. */
    private fun widening(asked: Asked): List<Hit> {
        val hits = ArrayList<Hit>()
        val left = files.toMutableList()
        val rings = when {
            request.area is SearchArea.Town -> listOf(SearchArea.Town.RADIUS_M)
            run.reach.centre == null -> listOf(Double.POSITIVE_INFINITY)
            else -> RINGS
        }
        for (ring in rings) {
            val reached = left.filter { run.reach.touches(it, ring) }
            left -= reached.toSet()
            for (source in reached) hits += scan(source, asked)
            enoughWithin(hits, listOf(ring), NameLevel.FULL)?.let { return it }
        }
        // Not enough whole names anywhere: the nearest that only start with the words will do.
        val whole = hits.any { it.level >= NameLevel.FULL && !it.isStop }
        return enoughWithin(hits, rings, NameLevel.PREFIX).takeUnless { whole } ?: hits.filter { it.metres <= rings.last() }
    }

    /**
     * The hits within the first of [rings] that holds enough of [level] or better; null when
     * none does. A bus stop doesn't count: it is only named after the place meant.
     */
    private fun enoughWithin(hits: List<Hit>, rings: List<Double>, level: Int): List<Hit>? =
        rings.map { ring -> hits.filter { it.metres <= ring } }
            .firstOrNull { within -> within.count { it.level >= level && !it.isStop } >= request.enough }

    private fun scan(source: ObfSource, asked: Asked): List<Hit> {
        val hits = ArrayList<Hit>()
        run.reading(source) {
            val places = names.places(source, run::check)
            run.check()
            fun take(i: Int, level: Int) {
                if (level < asked.level || !accepts(places, i, asked.kind)) return
                run.reach.metres(places.latitude(i), places.longitude(i))?.let { hits += Hit(places, i, level, it) }
            }
            if (asked.words == null) {
                for (i in 0 until places.size) take(i, NameLevel.EXACT)
            } else {
                for (words in asked.words.spellings) places.matching(words, ::take)
            }
        }
        return hits
    }

    private fun alike(asked: Asked, words: PlaceWords, radius: Double): List<Pair<Hit, Int>> {
        val town = asked.town
        val hits = ArrayList<Pair<Hit, Int>>()
        for (source in files) {
            if (!run.reach.touches(source, radius)) continue
            run.reading(source) {
                val places = names.places(source, run::check)
                run.check()
                fun within(i: Int): Double? {
                    if (!accepts(places, i, asked.kind) || places.what(i).isStop) return null
                    val lat = places.latitude(i)
                    val lon = places.longitude(i)
                    if (town != null && PoiRules.metres(town.latitude, town.longitude, lat, lon) > SearchArea.Town.RADIUS_M) return null
                    return run.reach.metres(lat, lon)?.takeIf { it <= radius && inTown(it) }
                }
                places.similar(words, { i -> within(i) != null }) { i, unlikeness ->
                    within(i)?.let { hits += Hit(places, i, NameLevel.NONE, it) to unlikeness }
                }
            }
        }
        return hits.sortedWith(compareBy<Pair<Hit, Int>> { it.second }.thenBy { it.first.metres }).take(MAX_SIMILAR)
    }

    private fun inTown(metres: Double) = request.area !is SearchArea.Town || metres <= SearchArea.Town.RADIUS_M

    private fun accepts(places: PlaceNames, i: Int, kind: PoiKind?): Boolean {
        val what = places.what(i).kind
        if (kind != null && what != kind) return false
        // With no name typed, "places" are those the app has a word for.
        if (readings.isEmpty() && what == null) return false
        val at = request.openAt ?: return true
        val hours = places.openingHours(i) ?: return false
        return PoiRules.openNow(hours, at, request.zone).let { it != null && it != PoiRules.CLOSED }
    }

    // ---- results ---------------------------------------------------------------------------

    private fun add(asked: Asked, hits: List<Hit>) {
        best(hits).take(request.limit).forEach { suggest(it, asked, 0) }
    }

    private fun best(hits: List<Hit>): List<Hit> =
        hits.sortedWith(compareBy<Hit> { it.isStop }.thenByDescending { it.level }.thenBy { it.metres })

    private fun suggest(hit: Hit, asked: Asked, unlikeness: Int) {
        val poi = hit.names.poi(hit.i)
        val similar = unlikeness > 0
        val typed = listOf(asked.typed, asked.townTyped).filter { it.isNotEmpty() }.joinToString(", ")
        val reason = if (asked.townTyped.isEmpty()) CallOut.place(typed) else CallOut.place(asked.townTyped, asked.town?.name.orEmpty())
        run.add(
            Suggestion(
                PoiRules.title(poi), PoiRules.kindWord(poi), poi.latitude, poi.longitude, SuggestionKind.POI, poi.file,
                if (similar) MatchQuality.SIMILAR_NAME else MatchQuality.DIRECT, if (similar) typed else "",
                if (similar) reason else "", null, poi,
            ),
            Rank(hit.level, unlikeness, if (asked.town != null) Rank.TOWN_NAMED else Rank.TOWN_NEAR, isStop = hit.isStop),
        )
    }

    private companion object {
        /** How far out to look, in steps, until enough is found. */
        val RINGS = listOf(15_000.0, 50_000.0, 150_000.0, Double.POSITIVE_INFINITY)

        /** Similar names are looked for this near first: a likely one here beats a likelier one across the state. */
        const val SIMILAR_M = 50_000.0
        const val MAX_SIMILAR = 6
        const val MAX_SIMILAR_TOWNS = 4
    }
}
