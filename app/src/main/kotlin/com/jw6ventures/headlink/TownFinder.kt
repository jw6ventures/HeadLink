package com.jw6ventures.headlink

/** A town, or a ZIP code, a search looks in: how well it matches what was typed. */
internal class TownMatch(
    val city: ObfCity,
    /** [NameLevel.FULL] or [NameLevel.PREFIX]. */
    val level: Int,
    /** Edits from the name typed; 0 for a name that matches. */
    val unlikeness: Int = 0,
) {
    val rank: Int get() = if (level == NameLevel.FULL) Rank.TOWN_NAMED else Rank.TOWN_PREFIX
}

/** Towns and ZIP codes by name, for one search. */
internal class TownFinder(private val names: MapNames, private val run: SearchRun) {
    /** Every town named by [q]'s city and ZIP, best first, in reach or not. */
    fun named(index: CityIndex, q: AddressQuery): List<TownMatch> = buildList {
        q.city?.let { addAll(matching(index, it, Int.MAX_VALUE, ::metres)) }
        q.zip?.let { zip -> index.postcodes[zip].orEmpty().forEach { add(TownMatch(it, NameLevel.FULL)) } }
    }

    /** Suggests the towns or ZIP codes [q] is only the name of ("Austin", "Au", "78701", "787"). */
    fun suggest(source: ObfSource, q: AddressQuery) {
        val typed = q.city ?: q.zip ?: return
        val towns = matching(names.cities(source), typed, Int.MAX_VALUE, ::metres).filter(::mayReach)
        run.firstGiving(towns, MAX_SHOWN) { add(source, it, "") }
    }

    /** Suggests the towns whose names are like [q]'s. */
    fun suggestSimilar(source: ObfSource, q: AddressQuery) {
        val typed = q.city ?: return
        run.firstGiving(similar(names.cities(source), typed).filter(::mayReach), MAX_SIMILAR) { add(source, it, q.cityTyped) }
    }

    /** Whether any of [town] can be within the request's reach. Its middle may yet lie outside. */
    fun mayReach(town: TownMatch): Boolean = run.reach.townMetres(town.city) != null

    /** Suggests [town]; false when its middle is out of reach. */
    private fun add(source: ObfSource, town: TownMatch, typed: String): Boolean {
        val city = town.city
        val postcode = city.type == CityType.POSTCODE
        val detail = when (city.type) {
            CityType.CITY -> "city"
            CityType.VILLAGE -> "village"
            CityType.POSTCODE -> "ZIP code"
        }
        // A postcode's own point in the file can be far from it (78701, downtown Austin, sits
        // 8 km north); the middle of its streets is where it is.
        val at = if (postcode) postcodeMiddle(source, city) else Point(city.latitude, city.longitude)
        val similar = town.unlikeness > 0
        return run.add(
            Suggestion(
                city.name, detail, at.lat, at.lon, if (postcode) SuggestionKind.POSTCODE else SuggestionKind.CITY, source.name,
                if (similar) MatchQuality.SIMILAR_NAME else MatchQuality.DIRECT, typed, if (similar) CallOut.town(typed) else "",
            ),
            Rank(if (town.level == NameLevel.FULL) NameLevel.EXACT else NameLevel.PREFIX, town.unlikeness, town.rank),
        )
    }

    /** The median of a postcode's street positions; its own point when it has no streets. */
    private fun postcodeMiddle(source: ObfSource, city: ObfCity): Point {
        run.check()
        val streets = source.streets(city)
        run.check()
        if (streets.isEmpty()) return Point(city.latitude, city.longitude)
        return Point(
            streets.map { it.latitude }.sorted()[streets.size / 2],
            streets.map { it.longitude }.sorted()[streets.size / 2],
        )
    }

    private fun metres(city: ObfCity): Double = run.reach.townMetres(city) ?: Double.MAX_VALUE

    /** Every town spelled like [typed], the most alike first, in reach or not; a ZIP code is never like another. */
    fun similar(index: CityIndex, typed: String): List<TownMatch> {
        val allowed = Spelling.allowance(typed.count { it != ' ' })
        if (allowed == 0 || typed.any(Char::isDigit)) return emptyList()
        val matcher = Spelling.Matcher(typed)
        return index.places.mapNotNull { town ->
            val edits = listOfNotNull(town.norm, town.normEn).minOf { matcher.distance(it, 0, it.length, allowed) }
            if (edits in 1..allowed) TownMatch(town.city, NameLevel.FULL, edits) else null
        }.sortedWith(compareBy<TownMatch> { it.unlikeness }.thenBy { it.city.type.ordinal }.thenBy { metres(it.city) })
    }

    companion object {
        private const val MAX_SHOWN = 8
        private const val MAX_SIMILAR = 4

        /** Towns whose name is, or starts with, [typed]; ZIP codes only when [typed] is digits. Best first. */
        fun matching(index: CityIndex, typed: String, max: Int, metres: (ObfCity) -> Double): List<TownMatch> {
            if (typed.isEmpty()) return emptyList()
            val digits = typed.all { it.isDigit() || it == ' ' }
            val out = ArrayList<TownMatch>()
            for (town in index.entries) {
                if ((town.city.type == CityType.POSTCODE) != digits) continue
                val level = when {
                    town.norm == typed || town.normEn == typed -> NameLevel.FULL
                    town.norm.startsWith(typed) || town.raw.startsWith(typed) || town.normEn?.startsWith(typed) == true -> NameLevel.PREFIX
                    else -> continue
                }
                out += TownMatch(town.city, level)
            }
            return out.sortedWith(compareByDescending<TownMatch> { it.level }.thenBy { it.city.type.ordinal }.thenBy { metres(it.city) }).take(max)
        }
    }
}
