package com.jw6ventures.headlink

/**
 * The rules of the recent destinations: the last few places set as a destination, newest
 * first, that are not saved [Favorite]s. [Favorites] stores the list and tells its listeners.
 *
 * A recent is a [Favorite] value, held to the same name and coordinate rules and the same
 * privacy: shown on the phone and the head unit, never in the report or the event log.
 * Pure JVM, so tools/jni-host-test can hold the list to its rules.
 */
object Recents {
    /** Most places kept. */
    const val MAX = 5

    /**
     * [recents] after [place] is set as a destination: on top, replacing every entry within
     * [Favorite.SAME_PLACE_M] of it, and the oldest dropped past [MAX]. The same list when
     * [place] is one of the saved [favorites], which are never recents.
     */
    fun recorded(recents: List<Favorite>, favorites: List<Favorite>, place: Favorite): List<Favorite> {
        if (Favorite.saved(favorites, place.latitude, place.longitude)) return recents
        return (listOf(place) + apartFrom(recents, listOf(place))).take(MAX)
    }

    /** [recents] without those within [Favorite.SAME_PLACE_M] of one of [places]. */
    fun apartFrom(recents: List<Favorite>, places: List<Favorite>): List<Favorite> =
        recents.filterNot { Favorite.saved(places, it.latitude, it.longitude) }

    /**
     * Reads the stored list back, in [Favorite.encode]'s form with the newest first. A build
     * that kept a single recent place stored that one line, so its store reads as a list of
     * one. That place may be a saved one, which is no recent now, so [favorites] are left out.
     */
    fun decode(text: String?, favorites: List<Favorite>): List<Favorite> =
        apartFrom(Favorite.decode(text), favorites).take(MAX)

    /** What the event log says of a [change] that left [kept] places: a count, never a place. */
    fun note(change: String, kept: List<Favorite>): String = "recent destination $change (${kept.size} kept)"
}
