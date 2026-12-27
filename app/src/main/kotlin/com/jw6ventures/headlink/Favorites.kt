package com.jw6ventures.headlink

import android.content.Context

/**
 * The driver's saved places and recent destinations ([Recents]), kept across sessions and
 * app restarts, and the live view the dashboard and the phone's Home screen have of them.
 *
 * Main-thread state, like [Navigation]. The list is edited on the connection screen and
 * read by the projected dashboard, which may be running at the time: a place added
 * while the phone is plugged in shows up on the head unit without a reconnect, which is
 * what the listener is for. [ProjectionService] hands each change to the pipeline.
 */
object Favorites {
    private const val FILE = "favorites"
    private const val PLACES = "places"

    /** Named for the single place earlier builds kept here; [Recents.decode] reads that too. */
    private const val RECENTS = "recent"

    private var loaded: List<Favorite>? = null
    private var loadedRecents: List<Favorite>? = null
    private val listeners = mutableListOf<(List<Favorite>, Favorite?) -> Unit>()

    /** Every saved place, in the driver's order; added ones at the end. */
    fun list(context: Context): List<Favorite> =
        loaded ?: Favorite.decode(prefs(context).getString(PLACES, null)).also { loaded = it }

    /** The recent destinations, newest first: at most [Recents.MAX], none of them a saved place. */
    fun recents(context: Context): List<Favorite> =
        loadedRecents ?: Recents.decode(prefs(context).getString(RECENTS, null), list(context)).also { loadedRecents = it }

    /**
     * Puts [place], just set as a destination, on top of the recent ones ([Recents.recorded]).
     * False when it is a saved place, which changes nothing.
     */
    fun recordRecent(context: Context, place: Favorite): Boolean {
        val current = recents(context)
        val recorded = Recents.recorded(current, list(context), place)
        if (recorded === current) return false
        storeRecents(context, recorded)
        return true
    }

    /**
     * Removes [place] from the recent destinations, found by value: a list that changed
     * behind a dialog never loses another entry. False when it is no longer there.
     */
    fun removeRecent(context: Context, place: Favorite): Boolean {
        val current = recents(context)
        if (place !in current) return false
        storeRecents(context, current - place)
        return true
    }

    fun clearRecents(context: Context) = storeRecents(context, emptyList())

    /**
     * Appends [favorite]. False when the list is full: the caller says so, and nothing is
     * silently dropped to make room.
     */
    fun add(context: Context, favorite: Favorite): Boolean {
        val current = list(context)
        if (current.size >= Favorite.MAX) return false
        store(context, current + favorite)
        return true
    }

    /** Replaces the whole list; the lab's way of starting with rows to draw. */
    fun replace(context: Context, favorites: List<Favorite>) {
        store(context, favorites.take(Favorite.MAX))
    }

    /** Removes the place at [index], if there is one. */
    fun remove(context: Context, index: Int) {
        val current = list(context)
        if (index !in current.indices) return
        store(context, current.filterIndexed { i, _ -> i != index })
    }

    /** Moves the place at [from] to [to] ([Favorite.moved]); the driver's own order for the tile. */
    fun move(context: Context, from: Int, to: Int) {
        val current = list(context)
        val moved = Favorite.moved(current, from, to)
        if (moved !== current) store(context, moved)
    }

    /** Told after every change, on the main thread, with every saved place and the newest recent one. */
    fun addListener(listener: (List<Favorite>, Favorite?) -> Unit) {
        if (listener !in listeners) listeners += listener
    }

    fun removeListener(listener: (List<Favorite>, Favorite?) -> Unit) {
        listeners -= listener
    }

    /** Every change to the saved places comes here, so a place just saved stops being a recent. */
    private fun store(context: Context, favorites: List<Favorite>) {
        val recents = Recents.apartFrom(recents(context), favorites)
        loaded = favorites
        loadedRecents = recents
        prefs(context).edit()
            .putString(PLACES, Favorite.encode(favorites))
            .putString(RECENTS, Favorite.encode(recents))
            .apply()
        notifyListeners(context)
    }

    private fun storeRecents(context: Context, recents: List<Favorite>) {
        loadedRecents = recents
        prefs(context).edit().putString(RECENTS, Favorite.encode(recents)).apply()
        notifyListeners(context)
    }

    private fun notifyListeners(context: Context) {
        val saved = list(context)
        val newest = recents(context).firstOrNull()
        listeners.toList().forEach { it(saved, newest) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
