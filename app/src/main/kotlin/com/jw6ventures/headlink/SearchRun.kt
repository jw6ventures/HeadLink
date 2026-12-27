package com.jw6ventures.headlink

import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap

/** Thrown out of a search a newer one has overtaken. */
internal class SearchCancelled : RuntimeException(null, null, false, false)

/** Where a result ranks. */
internal class Rank(
    /** [NameLevel] of the street, city or place; 0 for a similar name. */
    val level: Int,
    /** Edits from the name asked for; 0 for a name that matches. */
    val unlikeness: Int = 0,
    /** How well the town matches: [TOWN_NAMED] and down. */
    val town: Int = TOWN_NAMED,
    /** How far a nearest number is from the one asked for. */
    val gap: Int = 0,
    /** A bus stop named after a place. */
    val isStop: Boolean = false,
) {
    companion object {
        const val TOWN_NAMED = 3
        const val TOWN_PREFIX = 2
        const val TOWN_NEAR = 1

        /** In another part of the map, found because all of it was looked through. */
        const val TOWN_FAR = 0
    }
}

/** One search under way: what it has found, and whether it is still wanted. Used by one thread. */
internal class SearchRun(
    val request: SearchRequest,
    private val cancelled: () -> Boolean,
    /** A file could not be read; told once per file. */
    private val failed: () -> Unit,
) {
    private class Candidate(val suggestion: Suggestion, val rank: Rank)

    val reach = Reach(request.area, request.maxMetres)
    private val found = LinkedHashMap<String, Candidate>()
    private val buildings = IdentityHashMap<ObfStreet, List<ObfBuilding>>()

    private val broken = Collections.newSetFromMap(IdentityHashMap<ObfSource, Boolean>())

    /** The best [NameLevel] of a street or city found under the name typed, wherever its numbers led. */
    var addressLevel = NameLevel.NONE
        private set

    /** The best [NameLevel] of a place found under the name typed. */
    var placeLevel = NameLevel.NONE
        private set

    fun check() {
        if (cancelled()) throw SearchCancelled()
    }

    /**
     * Runs [read] on [source]. A file that can't be read is left out of the rest of this
     * search: one bad file must not take the others' answers with it.
     */
    fun reading(source: ObfSource, read: () -> Unit) {
        check()
        if (source in broken) return
        try {
            read()
        } catch (e: SearchCancelled) {
            throw e
        } catch (e: IOException) {
            setAside(source)
        } catch (e: RuntimeException) {
            // A malformed file, or one closed as it was read.
            setAside(source)
        }
    }

    private fun setAside(source: ObfSource) {
        broken += source
        failed()
    }

    fun numbersOn(source: ObfSource, streets: List<ObfStreet>): HouseNumbers =
        HouseNumbers(streets.flatMap { street ->
            check()
            buildings.getOrPut(street) { source.buildings(street) }
        })

    /** How many direct matches there are whose name is whole, not the start of another, bus stops aside. */
    fun direct(): Int = found.values.count { it.suggestion.isDirect && it.rank.level >= NameLevel.FULL && !it.rank.isStop }

    val isEmpty: Boolean get() = found.isEmpty()

    /** Adds [s] unless it lies outside the request's reach; whether it was within. */
    fun add(s: Suggestion, rank: Rank): Boolean {
        if (!reach.inTown(s.kind, s.latitude, s.longitude)) return false
        val metres = reach.metres(s.latitude, s.longitude) ?: return false
        val candidate = Candidate(if (reach.measures) s.measured(metres) else s, rank)
        if (rank.unlikeness == 0) {
            when (s.kind) {
                SuggestionKind.POI -> placeLevel = maxOf(placeLevel, rank.level)
                SuggestionKind.FAVORITE, SuggestionKind.RECENT -> Unit
                else -> addressLevel = maxOf(addressLevel, rank.level)
            }
        }
        // One per label and place (~100 m): the same answer reached by two readings or two files.
        val key = "${s.kind}|${s.label.lowercase()}|${Math.round(s.latitude * 1000)}|${Math.round(s.longitude * 1000)}"
        val old = found[key]
        if (old == null || ORDER.compare(candidate, old) < 0) found[key] = candidate
        return true
    }

    /**
     * Has [give] suggest each of [candidates], best first, until [max] of them gave a result
     * within reach: one that turns out to lie outside must not take the place of one that doesn't.
     * Returns how many gave one.
     */
    fun <T> firstGiving(candidates: List<T>, max: Int, give: (T) -> Boolean): Int {
        var given = 0
        for (candidate in candidates) {
            if (given == max) break
            check()
            if (give(candidate)) given++
        }
        return given
    }

    /** The best results so far, best first. */
    fun results(): List<Suggestion> {
        // Of the similar names only those about as similar as the most similar one.
        val closest = found.values.filter { it.rank.unlikeness > 0 }.minOfOrNull { it.rank.unlikeness } ?: 0
        // A guess at a number in a town far away, only when there is no street of the name nearer.
        val anyNear = found.values.any { it.rank.unlikeness == 0 && it.rank.town != Rank.TOWN_FAR && it.suggestion.kind != SuggestionKind.POI }
        return found.values.filter { it.rank.unlikeness <= closest + 1 && !(anyNear && it.rank.town == Rank.TOWN_FAR && !it.suggestion.isDirect) }
            .sortedWith(ORDER).take(request.limit).map { it.suggestion }
    }

    private companion object {
        /**
         * What was asked for before what is only like it, and a number that is there before a
         * guess at one; of those a bus stop last. Then the name match (as typed, full, prefix) before the kind, so the
         * nearest real number on the street typed beats an estimate on a street that only
         * shares its name ("1101 Congress Ave"); at one name match the driver's own places,
         * addresses, then the map's places.
         */
        val ORDER: Comparator<Candidate> = compareBy<Candidate> { it.rank.unlikeness }
            .thenBy { !it.suggestion.isDirect }
            .thenBy { it.rank.isStop }
            .thenByDescending { it.rank.level }
            .thenBy { group(it.suggestion.kind) }
            .thenBy { kindOrder(it.suggestion.kind) }
            .thenByDescending { it.rank.town }
            .thenBy { it.rank.gap }
            .thenBy { it.suggestion.metres ?: 0.0 }
            .thenBy { it.suggestion.label }

        fun group(kind: SuggestionKind): Int = when (kind) {
            SuggestionKind.FAVORITE, SuggestionKind.RECENT -> 0
            SuggestionKind.POI -> 2
            else -> 1
        }

        /** Exact, estimated, nearest; streets, cities and ZIP codes together. */
        fun kindOrder(kind: SuggestionKind): Int = minOf(kind.ordinal, SuggestionKind.STREET.ordinal)
    }
}
