package com.jw6ventures.headlink

import java.io.IOException

/**
 * Destination search over OsmAnd's files, for the phone's search screen and the voice
 * assistant alike (docs/navigation.md, "OsmAnd maps: search and places"). Pure JVM: the files
 * come in as [ObfSource]s, so the host tests drive it with a fake and with the real reader.
 *
 * What was typed is read every plausible way ([AddressQuery.parse]). The driver's own places
 * are matched first, then towns and streets by name ([TownFinder], [StreetFinder]) with the
 * house number on the street, then the map's places ([PlaceFinder]); each looks near the
 * search point before farther out. Only when nothing has the name typed are names spelled
 * like it offered. [Suggestion.match] says how well each result answers.
 *
 * Blocking file I/O through the sources: never call it on the main thread. One instance may
 * be used from several threads at once (an old keystroke's search still running when the
 * next starts), and should be shared: the names it keeps in memory ([MapNames]) are what
 * makes the next search quick.
 */
class AddressSearch(private val sources: () -> List<ObfSource>) {
    /** Counts only, for the report. */
    val stats = SearchStats()

    private val names = MapNames()

    /** Lets go of the names read ahead, for a phone short of memory. */
    fun forget() = names.forget()

    /**
     * What [request] finds, best first. Empty when nothing matches or [cancelled] says a newer
     * keystroke has superseded this one. While a file's names have still to be read, [partial]
     * is told what is known so far, on the calling thread. A source that fails to read is
     * counted in [stats] and skipped; this never throws.
     */
    fun search(
        request: SearchRequest, cancelled: () -> Boolean = { false }, partial: ((List<Suggestion>) -> Unit)? = null,
    ): List<Suggestion> {
        val started = System.nanoTime()
        return try {
            val found = if (request.limit <= 0) emptyList() else find(SearchRun(request, cancelled, stats::failed), partial)
            stats.finished(found, (System.nanoTime() - started) / 1_000_000)
            found
        } catch (e: SearchCancelled) {
            stats.cancelledQuery()
            emptyList()
        }
    }

    /** [search] around a point, or with none, for the first good answer: the voice assistant's. */
    fun suggest(
        text: String, nearLat: Double?, nearLon: Double?, limit: Int = 8, cancelled: () -> Boolean = { false },
    ): List<Suggestion> {
        val known = nearLat != null && nearLon != null && nearLat.isFinite() && nearLon.isFinite()
        val area = if (known) SearchArea.Around(nearLat!!, nearLon!!) else SearchArea.Anywhere
        return search(SearchRequest(text, area, limit = limit, enough = 1), cancelled)
    }

    private fun find(run: SearchRun, partial: ((List<Suggestion>) -> Unit)?): List<Suggestion> {
        val request = run.request
        val readings = AddressQuery.parse(request.text)
        // Something was typed that reads as nothing yet, like two digits.
        if (readings.isEmpty() && request.text.isNotBlank()) return emptyList()
        if (request.wants(ResultType.SAVED)) SavedFinder(run).find()
        val files = openFiles()
        names.retain(files)
        val asked = files.map { it to readings.filter { q -> q.state == null || inState(it, q.state) } }.filter { it.second.isNotEmpty() }
        val streets = StreetFinder(names, run)
        val towns = TownFinder(names, run)
        val places = PlaceFinder(names, run, if (readings.isEmpty()) files else asked.map { it.first }, readings)
        val wantsPlaces = request.wants(ResultType.PLACES) && (readings.isNotEmpty() || request.category != null || request.openAt != null)
        fun soFar() {
            if (partial != null && !run.isEmpty && files.any { !names.ready(it) }) partial(run.results())
        }

        for ((source, mine) in asked) run.reading(source) {
            if (request.wants(ResultType.CITIES)) mine.filter(::isTown).forEach { towns.suggest(source, it) }
            if (request.wants(ResultType.ADDRESSES)) streets.nearby(source, mine)
        }
        soFar()
        if (wantsPlaces) places.find()
        soFar()
        if (request.wants(ResultType.ADDRESSES) && run.direct() < request.enough) streets.farther(asked)

        // Nothing has the name: what is spelled like it. A place that has it makes any likeness
        // of a street a guess nobody asked for, and the other way round.
        if (run.addressLevel == NameLevel.NONE && run.placeLevel < NameLevel.FULL) {
            soFar()
            if (request.wants(ResultType.CITIES)) {
                for ((source, mine) in asked) run.reading(source) { mine.filter(::isTown).forEach { towns.suggestSimilar(source, it) } }
            }
            if (request.wants(ResultType.ADDRESSES)) streets.similar(asked)
        }
        if (wantsPlaces && run.placeLevel == NameLevel.NONE && run.addressLevel < NameLevel.FULL) places.similar()
        return run.results()
    }

    private fun isTown(q: AddressQuery): Boolean = q.street.isEmpty() && q.houseNumber == null

    /** OsmAnd names US files "Us_texas_austin_northamerica.obf", "Us_new-york_northamerica.obf". */
    private fun inState(source: ObfSource, state: String): Boolean =
        source.name.lowercase().replace('-', '_').startsWith("us_${state}_")

    private fun openFiles(): List<ObfSource> = try {
        sources()
    } catch (e: Exception) {
        stats.failed()
        emptyList()
    }

    /**
     * Reads ahead what searches will need: the streets of the towns nearest ([nearLat],
     * [nearLon]) first, then every name in the open files. Seconds of work the first time, so
     * for a background thread when a search is likely; blocking file I/O like [search], and
     * like it never throws.
     */
    fun warm(nearLat: Double?, nearLon: Double?, cancelled: () -> Boolean = { false }) {
        val area = if (nearLat != null && nearLon != null) SearchArea.Around(nearLat, nearLon) else SearchArea.Anywhere
        val run = SearchRun(SearchRequest("", area), cancelled, stats::failed)
        try {
            val files = openFiles()
            names.retain(files)
            if (nearLat != null && nearLon != null) {
                for (source in files) run.reading(source) {
                    for (town in StreetFinder.nearestTowns(names.cities(source), run.reach::townMetres)) {
                        run.check()
                        names.streets(source, town)
                    }
                }
            }
            for (source in files.sortedBy { !run.reach.touches(it, SearchArea.Town.RADIUS_M) }) run.reading(source) {
                names.places(source, run::check)
                names.forEachTown(source, run::check) { _, _ -> }
            }
        } catch (e: SearchCancelled) {
            // What was read is kept.
        }
    }

    /**
     * The city or village named exactly [name] (not a prefix), for a spoken "in <town>": the
     * best kind first, then the nearest to ([nearLat], [nearLon]) when given. Null when no
     * file has it. Blocking file I/O like [suggest]; a failed source is counted in [stats].
     */
    fun town(name: String, nearLat: Double?, nearLon: Double?): ObfCity? {
        val typed = AddressText.normalize(name)
        if (typed.isEmpty()) return null
        val origin = if (nearLat != null && nearLon != null) Point(nearLat, nearLon) else null
        val files = try { sources() } catch (e: Exception) { stats.failed(); return null }
        fun d(c: ObfCity) = if (origin == null) 0.0 else PoiRules.metres(origin.lat, origin.lon, c.latitude, c.longitude)
        val found = ArrayList<ObfCity>()
        for (source in files) {
            try {
                TownFinder.matching(names.cities(source), typed, 1, ::d).firstOrNull()
                    ?.takeIf { it.level == NameLevel.FULL }?.let { found.add(it.city) }
            } catch (e: IOException) {
                stats.failed()
            } catch (e: RuntimeException) {
                stats.failed()
            }
        }
        return found.minWithOrNull(compareBy<ObfCity> { it.type.ordinal }.thenBy { d(it) })
    }

    /**
     * Points of the streets named like [road] in the cities within [ROAD_RADIUS_M] of
     * ([nearLat], [nearLon]): one point per street entry, distinct to 1e-4 degrees. Coarse,
     * but enough to rank places by how near they are to the road. Every typed word must be
     * in the street's name; all-digit words compare whole, so "79" never matches "179".
     * Blocking file I/O like [suggest]; a failed source is counted in [stats].
     */
    fun roadPoints(road: String, nearLat: Double, nearLon: Double): List<Pair<Double, Double>> {
        val typed = AddressText.normalize(road).split(' ').filter { it.isNotEmpty() }
        if (typed.isEmpty()) return emptyList()
        fun holds(name: String?): Boolean {
            if (name.isNullOrBlank()) return false
            val words = AddressText.normalize(name).split(' ').filter { it.isNotEmpty() }
            return words.containsAll(typed)
        }
        val files = try { sources() } catch (e: Exception) { stats.failed(); return emptyList() }
        val out = LinkedHashMap<String, Pair<Double, Double>>()
        for (source in files) {
            try {
                val cities = names.cities(source).places
                    .map { it.city to PoiRules.metres(nearLat, nearLon, it.city.latitude, it.city.longitude) }
                    .filter { it.second <= ROAD_RADIUS_M }
                    .sortedBy { it.second }
                    .take(MAX_ROAD_CITIES)
                for ((city, _) in cities) {
                    for (s in source.streets(city)) {
                        if (!holds(s.name) && !holds(s.nameEn)) continue
                        out.putIfAbsent("${Math.round(s.latitude * 1e4)}|${Math.round(s.longitude * 1e4)}", s.latitude to s.longitude)
                    }
                }
            } catch (e: IOException) {
                stats.failed()
            } catch (e: RuntimeException) {
                stats.failed()
            }
        }
        return out.values.toList()
    }

    private companion object {
        /** Towns around a centre whose streets [roadPoints] reads. */
        const val ROAD_RADIUS_M = 15_000.0
        const val MAX_ROAD_CITIES = 12
    }
}
