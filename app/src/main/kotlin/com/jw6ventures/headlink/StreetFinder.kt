package com.jw6ventures.headlink

import kotlin.math.abs

/** One of [TownStreets]' ways to look for a street. */
private typealias Look = (TownStreets, StreetQuery, (Int, Int) -> Unit) -> Unit

/**
 * Streets, and house numbers on them, for one search. Three passes, each run only while the
 * ones before it left something to find: the towns typed or the nearest few ([nearby]), every
 * town of the open maps ([farther]), then names spelled alike ([similar]).
 */
internal class StreetFinder(private val names: MapNames, private val run: SearchRun) {
    /** One reading's street, ready to compare. */
    private class Asked(val q: AddressQuery) {
        val street = StreetQuery(q)
        val anyTown = q.city == null && q.zip == null
    }

    /** One logical street in a town: its stretches ("Main Street (North)", "(South)") together. */
    private class StreetGroup(val source: ObfSource, val city: ObfCity, val town: Int, val name: String) {
        var level = NameLevel.NONE
        var unlikeness = Int.MAX_VALUE
        val segments = ArrayList<ObfStreet>()
    }

    /** The [streets] of one town, by their place in its list; [best] is their best [NameLevel], or fewest edits. */
    private class TownHit(
        val source: ObfSource, val town: ObfCity, val asked: Asked, val streets: Set<Int>, val best: Int, val metres: Double,
    )

    private val towns = TownFinder(names, run)
    private val searched = HashSet<ObfCity>()

    /** The search is of one town: no other town's streets are wanted. */
    private val onlyTown = run.request.area as? SearchArea.Town

    /** The towns [readings] name, or with none named those nearest. */
    fun nearby(source: ObfSource, readings: List<AddressQuery>) {
        val index = names.cities(source)
        for (asked in asked(readings)) {
            val groups = inTowns(townsFor(index, asked), MAX_NAMED_TOWNS) { town ->
                val streets = found(names.streets(source, town.city), asked, TownStreets::matching).keys
                direct(source, town.city, if (asked.anyTown) unnamedRank(town.city) else town.rank, asked, streets)
            }.flatMap { it.second }
            suggest(groups, asked, if (asked.q.houseNumber == null) MAX_STREETS_SHOWN else MAX_STREETS_NUMBERED)
        }
    }

    /** The rank of a town nobody named. */
    private fun unnamedRank(town: ObfCity): Int = when {
        onlyTown != null -> Rank.TOWN_NAMED
        (run.reach.townMetres(town) ?: 0.0) <= NEAR_TOWN_M -> Rank.TOWN_NEAR
        else -> Rank.TOWN_FAR
    }

    /** The streets named as typed in any town, for readings that name none. */
    fun farther(files: List<Pair<ObfSource, List<AddressQuery>>>) {
        if (onlyTown != null) return
        val hits = townHits(files, ::maxOf, TownStreets::matching).filter { it.town !in searched }
        val numbered = hits.any { it.asked.q.houseNumber != null }
        val best = hits.sortedWith(compareByDescending<TownHit> { it.best }.thenBy { it.metres })
        run.firstGiving(best, if (numbered) MAX_FAR_TOWNS_NUMBERED else MAX_FAR_TOWNS) { hit ->
            suggest(hit, MAX_STREETS_NUMBERED) { direct(hit.source, hit.town, unnamedRank(hit.town), hit.asked, hit.streets) }
        }
    }

    /** Streets spelled like the one typed: in the town typed, if there is one of that name, else in any. */
    fun similar(files: List<Pair<ObfSource, List<AddressQuery>>>) {
        for ((source, readings) in files) run.reading(source) {
            val index = names.cities(source)
            for (asked in asked(readings)) {
                if (asked.anyTown && onlyTown == null) continue
                val towns = townsFor(index, asked)
                val found = inTowns(towns.ifEmpty { similarTowns(index, asked) }, if (towns.isEmpty()) MAX_SIMILAR else MAX_NAMED_TOWNS) { town ->
                    val streets = names.streets(source, town.city)
                    val near = found(streets, asked, TownStreets::matching).keys + found(streets, asked, TownStreets::similar).keys
                    alike(source, town, asked, near)
                }
                for ((town, groups) in found) suggest(groups, asked, MAX_SIMILAR, town)
            }
        }
        if (onlyTown != null) return
        val hits = townHits(files, ::minOf, TownStreets::similar).sortedWith(compareBy<TownHit> { it.best }.thenBy { it.metres })
        run.firstGiving(hits, MAX_SIMILAR_TOWNS) { hit ->
            suggest(hit, MAX_SIMILAR) { alike(hit.source, TownMatch(hit.town, NameLevel.FULL), hit.asked, hit.streets) }
        }
    }

    /** Suggests the [groups] of a town found by its streets; whether any is in reach. */
    private fun suggest(hit: TownHit, max: Int, groups: () -> List<StreetGroup>): Boolean {
        var given = false
        run.reading(hit.source) { given = suggest(groups(), hit.asked, max) }
        return given
    }

    /**
     * What [find] finds in each of the first [max] of [towns]. One whose middle is out of
     * reach is looked in too, as its streets may run into it, but counts only if one does.
     */
    private fun inTowns(towns: List<TownMatch>, max: Int, find: (TownMatch) -> List<StreetGroup>): List<Pair<TownMatch, List<StreetGroup>>> {
        val found = ArrayList<Pair<TownMatch, List<StreetGroup>>>()
        run.firstGiving(towns.filter(this.towns::mayReach), max) { town ->
            val groups = find(town)
            found += town to groups
            run.reach.metres(town.city.latitude, town.city.longitude) != null || groups.any(::inReach)
        }
        return found
    }

    private fun inReach(group: StreetGroup): Boolean = group.segments.any { run.reach.metres(it.latitude, it.longitude) != null }

    private fun asked(readings: List<AddressQuery>): List<Asked> =
        readings.filter { it.street.isNotEmpty() }.map { Asked(it) }.filterNot { it.street.isBlank }

    private fun townsFor(index: CityIndex, asked: Asked): List<TownMatch> {
        if (onlyTown != null) {
            val there = index.places.filter {
                it.norm == AddressText.normalize(onlyTown.name) &&
                    PoiRules.metres(onlyTown.latitude, onlyTown.longitude, it.city.latitude, it.city.longitude) < SAME_TOWN_M
            }.map { TownMatch(it.city, NameLevel.FULL) }
            if (asked.anyTown) return there
            return towns.named(index, asked.q).filter { named -> there.any { it.city === named.city } }
        }
        if (!asked.anyTown) return towns.named(index, asked.q)
        return nearest(index).also { searched.addAll(it) }.map { TownMatch(it, NameLevel.FULL) }
    }

    private fun nearest(index: CityIndex): List<ObfCity> = nearestTowns(index, run.reach::townMetres)

    private fun similarTowns(index: CityIndex, asked: Asked): List<TownMatch> =
        asked.q.city?.let { towns.similar(index, it) }.orEmpty()

    /**
     * Every town in reach where [look] finds a street, for the readings that name no town, with
     * the [best] of what it says of them.
     */
    private fun townHits(files: List<Pair<ObfSource, List<AddressQuery>>>, best: (Int, Int) -> Int, look: Look): List<TownHit> {
        val hits = ArrayList<TownHit>()
        for ((source, readings) in files) {
            val wanted = asked(readings).filter { it.anyTown }
            if (wanted.isEmpty()) continue
            run.reading(source) {
                names.forEachTown(source, run::check) { town, packed ->
                    val metres = run.reach.townMetres(town) ?: return@forEachTown
                    for (asked in wanted) {
                        val streets = found(packed, asked, look)
                        if (streets.isNotEmpty()) hits += TownHit(source, town, asked, streets.keys, streets.values.reduce(best), metres)
                    }
                }
            }
        }
        return hits
    }

    /** The streets of one town [look] finds, by their place in its list, and what it says of each. */
    private fun found(streets: TownStreets, asked: Asked, look: Look): Map<Int, Int> =
        HashMap<Int, Int>().also { found -> look(streets, asked.street) { i, how -> found[i] = how } }

    private fun direct(source: ObfSource, city: ObfCity, town: Int, asked: Asked, streets: Set<Int>): List<StreetGroup> =
        groups(source, city, town, streets) { group, name ->
            group.level = maxOf(group.level, asked.street.level(name))
            group.unlikeness = 0
        }

    /** Those of [streets] like the one asked for, in a [town] whose own name may be only like the one typed. */
    private fun alike(source: ObfSource, town: TownMatch, asked: Asked, streets: Set<Int>): List<StreetGroup> =
        groups(source, town.city, town.rank, streets) { group, name ->
            val street = if (asked.street.level(name) != NameLevel.NONE) 0 else asked.street.unlikeness(name) ?: return@groups
            group.unlikeness = minOf(group.unlikeness, street + town.unlikeness)
        }.filter { it.unlikeness in 1 until Int.MAX_VALUE }

    /** [streets] of [city], one group per name, each told to [rate]. */
    private fun groups(source: ObfSource, city: ObfCity, town: Int, streets: Set<Int>, rate: (StreetGroup, StreetName) -> Unit): List<StreetGroup> {
        if (streets.isEmpty()) return emptyList()
        run.check()
        val list = source.streets(city)
        run.check()
        val byName = LinkedHashMap<String, StreetGroup>()
        for (i in streets.sorted()) {
            val name = StreetName(list[i])
            val group = byName.getOrPut(name.norm) { StreetGroup(source, city, town, name.base) }
            rate(group, name)
            group.segments += name.street
        }
        return byName.values.toList()
    }

    /** Suggests the best [max] of [groups]; whether any gave a result in reach. */
    private fun suggest(groups: List<StreetGroup>, asked: Asked, max: Int, town: TownMatch? = null): Boolean {
        val best = groups.sortedWith(
            compareBy<StreetGroup> { it.unlikeness }.thenByDescending { it.level }.thenByDescending { it.town }
                .thenBy { group -> group.segments.minOf { run.reach.rough(it.latitude, it.longitude) } },
        )
        val (within, outside) = best.partition(::inReach)
        val given = run.firstGiving(within, max) { StreetAnswer(it, asked.q, town).add() }
        if (asked.q.houseNumber == null) return given > 0
        // A long street's own point may be out of reach and the house on it not. Few are tried: each is read from the file.
        return run.firstGiving(outside.take(max), max - given) { StreetAnswer(it, asked.q, town).add() } + given > 0
    }

    /** What to suggest for one street found: itself, or the number asked for on it. */
    private inner class StreetAnswer(private val group: StreetGroup, private val q: AddressQuery, town: TownMatch?) {
        private val place = "${group.name}, ${group.city.name}"
        private val isSimilar = group.unlikeness > 0

        /** Why the name isn't the one asked for, or "". */
        private val nameReason = when {
            !isSimilar -> ""
            town != null && town.unlikeness > 0 -> CallOut.town(q.cityTyped)
            else -> CallOut.street(q.streetTyped)
        }

        /** Whether any of it is in reach. */
        fun add(): Boolean {
            val number = q.houseNumber ?: return street(MatchQuality.DIRECT, "")
            val numbers = run.numbersOn(group.source, group.segments)
            if (numbers.isEmpty) return street(MatchQuality.STREET_ONLY, CallOut.NO_NUMBERS)
            val exact = numbers.exact(number)
            if (exact.isNotEmpty()) return exact.count { b ->
                suggest("${number.text} $place", b.postcode ?: "", Point(b.latitude, b.longitude), SuggestionKind.EXACT, MatchQuality.DIRECT, "")
            } > 0
            val estimates = numbers.estimates(number)
            if (estimates.isNotEmpty()) return estimates.count { (lat, lon) ->
                suggest("${number.text} $place", "", Point(lat, lon), SuggestionKind.INTERPOLATED, MatchQuality.ESTIMATED, CallOut.ESTIMATED)
            } > 0
            return nearest(number, numbers)
        }

        private fun nearest(asked: HouseNumber, numbers: HouseNumbers): Boolean {
            val (below, above) = numbers.around(asked)
            val gaps = listOfNotNull(below, above).associateWith { abs(it.number.value - asked.value) }
            val closest = gaps.entries.minByOrNull { it.value }?.key ?: return false
            return gaps.entries.count { (known, gap) ->
                val word = if (known === closest) "" else if (known === below) " below" else " above"
                suggest(
                    "${known.number.text} $place", "", Point(known.lat, known.lon), SuggestionKind.CLOSEST,
                    MatchQuality.NEAREST_NUMBER, CallOut.number(asked, known, word), gap,
                )
            } > 0
        }

        private fun street(match: MatchQuality, reason: String): Boolean {
            val at = group.segments.minBy { run.reach.rough(it.latitude, it.longitude) }
            return suggest(place, StreetName.area(at), Point(at.latitude, at.longitude), SuggestionKind.STREET, match, reason)
        }

        private fun suggest(
            label: String, detail: String, at: Point, kind: SuggestionKind, match: MatchQuality, reason: String, gap: Int = 0,
        ): Boolean {
            val quality = if (isSimilar) MatchQuality.SIMILAR_NAME else match
            val name = if (!isSimilar) group.name else listOf(q.streetTyped, q.cityTyped).filter { it.isNotEmpty() }.joinToString(", ")
            val asked = if (quality == MatchQuality.DIRECT) "" else listOfNotNull(q.houseNumber?.text, name).joinToString(" ")
            return run.add(
                Suggestion(label, detail, at.lat, at.lon, kind, group.source.name, quality, asked,
                    listOf(nameReason, reason).filter { it.isNotEmpty() }.joinToString(" ")),
                Rank(group.level, group.unlikeness, group.town, gap),
            )
        }
    }

    companion object {
        /** Towns nearest the search point, read before the rest. */
        private const val MAX_NEAREST = 6

        /** Towns a typed city part is looked for in ("Au" is Austin, Aubrey, Aurora...). */
        private const val MAX_NAMED_TOWNS = 6
        private const val MAX_STREETS_SHOWN = 12

        /** Streets whose house numbers are read for one reading. */
        private const val MAX_STREETS_NUMBERED = 8
        private const val MAX_FAR_TOWNS = 24
        private const val MAX_FAR_TOWNS_NUMBERED = 12
        private const val MAX_SIMILAR = 4
        private const val MAX_SIMILAR_TOWNS = 6

        /** Past this a town is another part of the state: a guess at a number there answers nothing. */
        private const val NEAR_TOWN_M = 50_000.0

        /** One town in two overlapping files has its middle in nearly one place. */
        private const val SAME_TOWN_M = 5_000.0

        /** The few towns nearest by [metres], which is null for one out of reach. */
        fun nearestTowns(index: CityIndex, metres: (ObfCity) -> Double?): List<ObfCity> =
            index.places.mapNotNull { town -> metres(town.city)?.let { town.city to it } }
                .sortedBy { it.second }.take(MAX_NEAREST).map { it.first }
    }
}
