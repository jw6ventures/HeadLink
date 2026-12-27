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
        /** Edits from [townTyped] to the name of [town]. */
        val townUnlikeness: Int = 0,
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
     * and those in a town named like the one typed ("Walmart Rokdale").
     */
    fun similar() {
        for (q in townReadings()) if (q.city != null && town(q) == null) inSimilarTowns(q)
        for (asked in asked) {
            val near = alike(asked, SIMILAR_M)
            for ((hit, unlikeness) in near.ifEmpty { alike(asked, Double.POSITIVE_INFINITY) }) suggest(hit, asked, unlikeness)
        }
    }

    /** The place [q] names in the towns spelled like the one it names; with none, those named like it there. */
    private fun inSimilarTowns(q: AddressQuery) {
        val asked = similarTowns(q)
        val named = asked.firstOrNull()?.let { first ->
            files.filter { file -> asked.any { touches(file, it.town) } }.flatMap { scan(it, first) }
        }.orEmpty()
        val given = run.firstGiving(asked, MAX_SIMILAR_TOWNS) { there ->
            val hits = best(named.filter { inTown(there.town, it.names, it.i) }).take(MAX_SIMILAR)
            hits.count { suggest(it, there, 0) } > 0
        }
        if (given > 0) return
        run.firstGiving(asked, MAX_SIMILAR_TOWNS) { there ->
            alike(there, Double.POSITIVE_INFINITY).count { (hit, unlikeness) -> suggest(hit, there, unlikeness) } > 0
        }
    }

    // ---- what was asked --------------------------------------------------------------------

    private fun asWhole(): Asked? {
        val first = readings.firstOrNull() ?: return Asked(null, request.category, "")
        val words = PlaceCategory.bare(first.nameText.split(' '))
        return of(words, readings.any { it.houseNumber != null }, null)
    }

    private fun withTown(): List<Asked> = townReadings().mapNotNull { q -> town(q)?.let { inTown(q, it) } }

    /** [q] in each town in reach spelled like the one it names, the most alike first: the same but for the town. */
    private fun similarTowns(q: AddressQuery): List<Asked> {
        val towns = TownFinder(names, run)
        val alike = ArrayList<TownMatch>()
        for (source in files) run.reading(source) { alike += towns.similar(names.cities(source), q.city.orEmpty()).filter(towns::mayReach) }
        return alike.sortedBy { it.unlikeness }.mapNotNull { inTown(q, it.city, q.cityTyped, it.unlikeness) }
    }

    /** The readings that are a place and then a town; none when the search is of one town already. */
    private fun townReadings(): List<AddressQuery> =
        if (request.area is SearchArea.Town) emptyList()
        else readings.filter { (it.city != null || it.zip != null) && it.streetRaw.isNotEmpty() }

    private fun inTown(q: AddressQuery, town: ObfCity, townTyped: String = "", unlikeness: Int = 0): Asked? =
        of(PlaceCategory.bare(listOfNotNull(q.houseNumber?.text) + q.streetRaw.split(' ')), q.houseNumber != null, town, townTyped, unlikeness)

    private fun of(words: List<String>, numbered: Boolean, town: ObfCity?, townTyped: String = "", unlikeness: Int = 0): Asked? {
        val typed = words.joinToString(" ")
        val kind = PlaceCategory.of(words)
        if (kind != null) return if (request.category == null || request.category == kind) Asked(null, kind, typed, town, NameLevel.PREFIX, townTyped, unlikeness) else null
        // A house number is never part of a place's name, but for the places that are all of it: "7 Eleven".
        val level = if (numbered) NameLevel.EXACT else NameLevel.PREFIX
        return PlaceWords.of(words)?.let { Asked(it, request.category, typed, town, level, townTyped, unlikeness) }
    }

    /** The town a reading names in full: of several one in reach, then the largest and nearest. */
    private fun town(q: AddressQuery): ObfCity? {
        val towns = TownFinder(names, run)
        val found = ArrayList<ObfCity>()
        for (source in files) run.reading(source) {
            for (town in towns.named(names.cities(source), q)) if (town.level == NameLevel.FULL) found += town.city
        }
        return found.minWithOrNull(
            compareBy<ObfCity> { run.reach.townMetres(it) == null }.thenBy { it.type.ordinal }
                .thenBy { run.reach.townMetres(it) ?: Double.MAX_VALUE },
        )
    }

    // ---- where to look ---------------------------------------------------------------------

    private fun around(asked: Asked, town: ObfCity): List<Hit> =
        files.filter { touches(it, town) }.flatMap { scan(it, asked) }.filter { inTown(town, it.names, it.i) }

    /** Whether [source] may have places of [town]; any may when there is none. */
    private fun touches(source: ObfSource, town: ObfCity?): Boolean =
        town == null || Reach(SearchArea.Town(town.name, town.latitude, town.longitude), null).touches(source, SearchArea.Town.RADIUS_M)

    private fun inTown(town: ObfCity?, places: PlaceNames, i: Int): Boolean =
        town == null || PoiRules.metres(town.latitude, town.longitude, places.latitude(i), places.longitude(i)) <= SearchArea.Town.RADIUS_M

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

    /** The places within [radius] named like the one [asked], and how unlike it each is; none for a name too short to guess from. */
    private fun alike(asked: Asked, radius: Double): List<Pair<Hit, Int>> {
        val words = asked.words
        if (words == null || asked.level > NameLevel.PREFIX || Spelling.allowance(words.words.maxOf { it.length }) == 0) return emptyList()
        val hits = ArrayList<Pair<Hit, Int>>()
        for (source in files) {
            if (!run.reach.touches(source, radius) || !touches(source, asked.town)) continue
            run.reading(source) {
                val places = names.places(source, run::check)
                run.check()
                fun within(i: Int): Double? {
                    if (!accepts(places, i, asked.kind) || places.what(i).isStop || !inTown(asked.town, places, i)) return null
                    return run.reach.metres(places.latitude(i), places.longitude(i))?.takeIf { it <= radius && inTown(it) }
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

    /** Suggests [hit], whose name is [nameUnlikeness] edits from the one [asked]; whether it is in reach. */
    private fun suggest(hit: Hit, asked: Asked, nameUnlikeness: Int): Boolean {
        val poi = hit.names.poi(hit.i)
        val unlikeness = nameUnlikeness + asked.townUnlikeness
        val similar = unlikeness > 0
        val typed = listOf(asked.typed, asked.townTyped).filter { it.isNotEmpty() }.joinToString(", ")
        val reason = if (nameUnlikeness > 0) CallOut.place(typed) else CallOut.place(asked.townTyped, asked.town?.name.orEmpty())
        return run.add(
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
