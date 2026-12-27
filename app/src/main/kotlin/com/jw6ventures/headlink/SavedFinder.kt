package com.jw6ventures.headlink

/** The driver's own places by name, for one search: with nothing typed, all of them. */
internal class SavedFinder(private val run: SearchRun) {
    fun find() {
        val typed = AddressText.words(AddressText.fold(run.request.text))
        val words = PlaceWords.wordsOf(PlaceCategory.bare(typed))
        val given = HashSet<Pair<Long, Long>>()
        for (place in run.request.saved.sortedBy { it.recent }) {
            val level = if (typed.isEmpty()) NameLevel.EXACT else level(place.name, words)
            // A recent trip to a favorite is that favorite.
            if (level == NameLevel.NONE || !given.add(Math.round(place.latitude * 1e4) to Math.round(place.longitude * 1e4))) continue
            run.add(
                Suggestion(
                    place.name, if (place.recent) "Recent" else "Favorite", place.latitude, place.longitude,
                    if (place.recent) SuggestionKind.RECENT else SuggestionKind.FAVORITE, "",
                ),
                Rank(level),
            )
        }
    }

    /**
     * How well [name] matches, the street words of either as written or in their short form: a
     * saved "1100 Congress Avenue, Austin" is what "1100 Congress Ave Austin" means.
     */
    private fun level(name: String, words: List<String>): Int {
        val line = PlaceLine.of(name) + PlaceLine.of(AddressText.normalize(name))
        val short = AddressText.canonical(words)
        // Shortened, a last word is no longer the start of one: "west" is "w", but not "Walmart".
        val least = if (short.last() == words.last()) NameLevel.PREFIX else NameLevel.FULL
        return maxOf(PlaceLine.level(line, words), PlaceLine.level(line, short).takeIf { it >= least } ?: NameLevel.NONE)
    }
}
