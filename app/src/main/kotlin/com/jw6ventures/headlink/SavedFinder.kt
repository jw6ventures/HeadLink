package com.jw6ventures.headlink

/** The driver's own places by name, for one search: with nothing typed, all of them. */
internal class SavedFinder(private val run: SearchRun) {
    fun find() {
        val typed = AddressText.words(AddressText.fold(run.request.text))
        val words = PlaceWords.wordsOf(PlaceCategory.bare(typed))
        val given = HashSet<Pair<Long, Long>>()
        for (place in run.request.saved.sortedBy { it.recent }) {
            val level = if (typed.isEmpty()) NameLevel.EXACT else PlaceLine.level(PlaceLine.of(place.name), words)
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
}
