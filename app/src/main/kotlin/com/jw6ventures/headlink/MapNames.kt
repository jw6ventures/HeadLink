package com.jw6ventures.headlink

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** A file's cities with their normalised names. */
internal class CityIndex(val list: List<ObfCity>) {
    val entries = list.map { NamedCity(it) }

    /** Cities and villages, not postcodes: what "near the phone" means. */
    val places = entries.filter { it.city.type != CityType.POSTCODE }
    val postcodes: Map<String, List<ObfCity>> =
        list.filter { it.type == CityType.POSTCODE }.groupBy { it.name.trim().take(5) }
}

internal class NamedCity(val city: ObfCity) {
    val norm = AddressText.normalize(city.name)
    val raw = AddressText.words(AddressText.fold(city.name)).joinToString(" ")
    val normEn = city.nameEn?.let(AddressText::normalize)
}

/**
 * One town's street names packed into one string, a line a street in the file's order: enough
 * to tell which of its streets have, or nearly have, a name without reading them. The streets
 * themselves stay in the file until one is wanted.
 *
 * A line is the name's folded words, then after a '|' each other form it is looked for in.
 */
internal class TownStreets private constructor(private val lines: String, private val starts: IntArray) {
    val bytes: Long get() = lines.length + starts.size * 4L

    /** Calls [found] with the place in the town's list of each street [query] matches, and its [NameLevel]. */
    fun matching(query: StreetQuery, found: (Int, Int) -> Unit) {
        val seen = HashSet<Int>()
        for (word in query.firstWords) {
            var at = nextWord(word, 0)
            while (at >= 0) {
                val i = streetAt(at)
                val end = end(i)
                val level = lines.substring(starts[i], end).split('|').maxOf { query.level(NameForms(it.split(' '))) }
                if (level != NameLevel.NONE && seen.add(i)) found(i, level)
                at = nextWord(word, end)
            }
        }
    }

    /** Calls [found] with each street whose name is spelled like [query]'s, and the edits between them. */
    fun similar(query: StreetQuery, found: (Int, Int) -> Unit) {
        for (i in starts.indices) {
            var best: Int? = null
            var start = starts[i]
            val lineEnd = end(i)
            while (start < lineEnd) {
                var end = start
                while (end < lineEnd && lines[end] != '|') end++
                val edits = edits(query, start, end)
                if (edits != null && (best == null || edits < best)) best = edits
                start = end + 1
            }
            if (best != null) found(i, best)
        }
    }

    /** The edits to the name in `lines[start, end)`, less a direction either side of it and a type at its end. */
    private fun edits(query: StreetQuery, start: Int, end: Int): Int? {
        val firstEnd = lines.indexOf(' ', start)
        val from = if (firstEnd in start until end && AddressText.isDirectionForm(lines.substring(start, firstEnd))) firstEnd + 1 else start
        val undirected = withoutLast(from, end, AddressText::isDirectionForm)
        return query.edits(lines, from, withoutLast(from, undirected, AddressText::isTypeForm))
    }

    private fun withoutLast(from: Int, to: Int, drop: (String) -> Boolean): Int {
        val space = lines.lastIndexOf(' ', to - 1)
        return if (space > from && drop(lines.substring(space + 1, to))) space else to
    }

    /** Where a word starting with [word] next begins at or after [from]; -1 for nowhere. */
    private fun nextWord(word: String, from: Int): Int {
        var at = lines.indexOf(word, from)
        while (at > 0 && lines[at - 1].isLetterOrDigit()) at = lines.indexOf(word, at + 1)
        return at
    }

    private fun end(i: Int): Int = (if (i + 1 < starts.size) starts[i + 1] else lines.length) - 1

    private fun streetAt(position: Int): Int = starts.binarySearch(position).let { if (it >= 0) it else -it - 2 }

    companion object {
        fun of(streets: List<ObfStreet>): TownStreets {
            val lines = StringBuilder()
            val starts = IntArray(streets.size)
            for ((i, street) in streets.withIndex()) {
                starts[i] = lines.length
                val forms = LinkedHashSet<String>()
                for (form in StreetName(street).forms) {
                    forms += form.rawWords.joinToString(" ")
                    // "Farm to Market Road 1431" is also looked for as "fm 1431".
                    if (form.core.ifEmpty { form.norm }.substringBefore(' ') !in form.rawWords) forms += form.norm
                }
                forms.joinTo(lines, "|")
                lines.append('\n')
            }
            return TownStreets(lines.toString(), starts)
        }
    }
}

/**
 * The names in the open maps, kept so that a search need not read a file to know what is not
 * in it. Reading every street or place of a Texas file takes a phone seconds, far too long
 * for each keystroke; the names packed take tens of milliseconds to look through.
 *
 * **Bounded.** The packed names of all files together stay under [maxBytes]: past it, those of
 * the file used longest ago are dropped, and read again if asked for. No street is kept here,
 * only its name; the reader keeps the last streets it read, bounded too ([ObfFile]).
 *
 * Threads: any. A file's towns are guarded by its [PerFile], held for one town at a time. Its
 * places, which take seconds to read, have a lock of their own: a search for a street is not
 * held up by them, and one that does wait for them can still be cancelled.
 */
internal class MapNames(private val maxBytes: Long = MAX_BYTES) {
    private class PerFile {
        var cities: CityIndex? = null
        /** By [ObfCity.handle] and type, which are the same when the file is opened again. */
        val towns = HashMap<Pair<Long, CityType>, TownStreets>()
        var townsRead = false

        /** The bytes of [towns], counted as they come: adding them up would walk a map another thread adds to. */
        @Volatile var townBytes = 0L
        val placesLock = ReentrantLock()
        @Volatile var places: PlaceNames? = null
        val bytes: Long get() = townBytes + (places?.bytes ?: 0L)

        @Volatile var ready = false
    }

    private val files = LinkedHashMap<String, PerFile>(8, 0.75f, true)

    /**
     * Forgets every file not among [open]: replaced by a newer one, or gone. With none open
     * nothing is forgotten: the maps close whenever no screen needs them, and the names are
     * still theirs when they open again.
     */
    fun retain(open: List<ObfSource>) {
        if (open.isEmpty()) return
        synchronized(files) { files.keys.retainAll(open.map { it.version }.toSet()) }
    }

    /** Forgets everything; the next search reads the names again. */
    fun forget() = synchronized(files) { files.clear() }

    private fun of(source: ObfSource): PerFile = synchronized(files) { files.getOrPut(source.version) { PerFile() } }

    /** Whether everything about [source] is in memory: a search of it reads next to nothing. */
    fun ready(source: ObfSource): Boolean = of(source).ready

    fun cities(source: ObfSource): CityIndex {
        val file = of(source)
        val list = source.cities()
        return synchronized(file) {
            file.cities?.takeIf { it.list === list } ?: CityIndex(list).also { file.cities = it }
        }
    }

    /** The street names of [city], a town or a ZIP code of [source]. */
    fun streets(source: ObfSource, city: ObfCity): TownStreets {
        val file = of(source)
        return synchronized(file) {
            file.towns.getOrPut(city.handle to city.type) {
                TownStreets.of(source.streets(city)).also { file.townBytes += it.bytes }
            }
        }
    }

    /**
     * Calls [each] with every town of [source] and its street names, reading those not read
     * yet. [check] runs before each town and may throw to stop; what was read by then is kept.
     */
    fun forEachTown(source: ObfSource, check: () -> Unit, each: (ObfCity, TownStreets) -> Unit) {
        for (town in cities(source).places) {
            check()
            each(town.city, streets(source, town.city))
        }
        val file = of(source)
        synchronized(file) { file.townsRead = true }
        finished(file)
    }

    /**
     * The places of [source]. The first call reads them all, which cannot be stopped halfway:
     * typing would otherwise start it over at every key and never let it end. While another
     * thread reads them, [check] runs now and then and may throw to stop waiting.
     */
    fun places(source: ObfSource, check: () -> Unit): PlaceNames {
        val file = of(source)
        file.places?.let { return it }
        while (!file.placesLock.tryLock(CHECK_MS, TimeUnit.MILLISECONDS)) check()
        val places = try {
            file.places ?: PlaceNames.Builder(source.name).also(source::places).build().also { file.places = it }
        } finally {
            file.placesLock.unlock()
        }
        finished(file)
        return places
    }

    private fun finished(file: PerFile) {
        if (file.ready) return
        synchronized(file) { file.ready = file.places != null && file.townsRead }
        synchronized(files) {
            var total = files.values.sumOf { it.bytes }
            val oldest = files.entries.iterator()
            while (total > maxBytes && oldest.hasNext()) {
                val entry = oldest.next().value
                if (entry === file) continue
                total -= entry.bytes
                oldest.remove()
            }
        }
    }

    private companion object {
        /** All of Texas is an estimated 25 MB, from the Austin and Dallas files' 5 and 9. */
        const val MAX_BYTES = 40_000_000L

        /** How often a search waiting for another thread's read asks whether it is still wanted. */
        const val CHECK_MS = 20L
    }
}
