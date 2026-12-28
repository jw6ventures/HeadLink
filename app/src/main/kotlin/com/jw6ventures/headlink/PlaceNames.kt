package com.jw6ventures.headlink

/** The words of a place search, folded, without the ones people leave out or add. */
internal class PlaceWords private constructor(val words: List<String>) {
    /** The words run together: "what a burger" is "whataburger". Null for one word. */
    private var joined: String? = null

    /** This query and, for several words, the same words written as one. */
    val spellings: List<PlaceWords> get() = listOf(this) + listOfNotNull(joined?.let { PlaceWords(listOf(it)) })

    companion object {
        /** Null when [typed] leaves nothing to look for: too short, or digits alone (a ZIP or a house number). */
        fun of(typed: List<String>): PlaceWords? {
            val words = wordsOf(typed)
            if (words.sumOf { it.length } < MIN_CHARS || words.all { word -> word.all(Char::isDigit) }) return null
            return PlaceWords(words).also { if (typed.size > 1) it.joined = typed.joinToString("") }
        }

        /** [typed] without its small words, unless it is nothing else. */
        fun wordsOf(typed: List<String>): List<String> = typed.filterNot { it in SMALL_WORDS }.ifEmpty { typed }

        private val SMALL_WORDS = setOf("the", "a", "an", "and", "of", "at")
        private const val MIN_CHARS = 2
    }
}

/**
 * The names of one place as one line to search: each name, and each name with its punctuated
 * words split ("H-E-B" is both "heb" and "h e b"), a segment after a '|', every word after a
 * space.
 */
internal object PlaceLine {
    fun of(vararg names: String?): String {
        val segments = LinkedHashSet<List<String>>()
        for (name in names) {
            val folded = AddressText.fold(name ?: continue)
            segments += PlaceWords.wordsOf(folded.split(' ').map { word -> word.filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() })
            segments += PlaceWords.wordsOf(AddressText.words(folded))
        }
        segments.remove(emptyList())
        return segments.joinToString("") { it.joinToString(" ", prefix = "| ") }
    }

    /**
     * EXACT when one of the names is [words], FULL for a line with them all, PREFIX when the
     * last is only a word's start. An earlier word is finished, so it must be whole
     * ("Congres Avenue" is a misspelling), but for a possessive left off ("Torchy Tacos").
     */
    fun level(line: String, words: List<String>): Int {
        for (word in words.dropLast(1)) {
            val possessive = !word.endsWith('s') && holds(line, " ${word}s", " |")
            if (!possessive && !holds(line, " $word", " |")) return NameLevel.NONE
        }
        val last = " " + words.last()
        if (!holds(line, last, " |")) return if (line.contains(last)) NameLevel.PREFIX else NameLevel.NONE
        return if (holds(line, words.joinToString(" ", prefix = "| "), "|")) NameLevel.EXACT else NameLevel.FULL
    }

    /** Whether [part] is in [line] with one of [ends], or the end of it, after. */
    private fun holds(line: String, part: String, ends: String): Boolean {
        var at = line.indexOf(part)
        while (at >= 0) {
            val after = at + part.length
            if (after == line.length || line[after] in ends) return true
            at = line.indexOf(part, at + 1)
        }
        return false
    }
}

/**
 * The places of one map file with their names packed for searching: no object per place, so
 * the 50,000 to 80,000 of a Texas file take a few megabytes. [poi] makes one of those found.
 *
 * Each place is one line of [text] ([PlaceLine]): its name, its English name and its brand.
 */
internal class PlaceNames private constructor(
    private val file: String,
    private val names: String,
    private val nameEnds: IntArray,
    private val text: String,
    private val starts: IntArray,
    private val latitudes: IntArray,
    private val longitudes: IntArray,
    private val ids: LongArray,
    private val whats: IntArray,
    private val whatTable: List<What>,
    private val hours: IntArray,
    private val hoursTable: List<String>,
) {
    val size: Int get() = ids.size
    val bytes: Long get() = names.length + text.length + size * BYTES_PER_PLACE

    /** What a place is, by the file's own keys. */
    class What(val category: String, val subcategory: String, val kind: PoiKind?) {
        val isStop: Boolean = isStop(category, subcategory, kind)
    }

    fun latitude(i: Int): Double = latitudes[i] / MICRO
    fun longitude(i: Int): Double = longitudes[i] / MICRO
    fun what(i: Int): What = whatTable[whats[i]]
    fun openingHours(i: Int): String? = hours[i].let { if (it < 0) null else hoursTable[it] }

    fun poi(i: Int): ObfPoi {
        val what = what(i)
        val name = names.substring(if (i == 0) 0 else nameEnds[i - 1], nameEnds[i])
        return ObfPoi(ids[i], latitude(i), longitude(i), name, null, what.category, what.subcategory, what.kind, null, openingHours(i), file)
    }

    /** Calls [found] with each place whose name holds every word of [query], and its [NameLevel]. */
    fun matching(query: PlaceWords, found: (Int, Int) -> Unit) {
        val longest = " " + query.words.maxBy { it.length }
        var at = text.indexOf(longest)
        while (at >= 0) {
            val i = placeAt(at)
            val level = PlaceLine.level(text.substring(starts[i], end(i)), query.words)
            if (level != NameLevel.NONE) found(i, level)
            at = if (i + 1 < size) text.indexOf(longest, starts[i + 1]) else -1
        }
    }

    /**
     * Calls [found] with each place whose name is like [query]'s, and how unlike it is: the
     * edits of its words, and [MISSING] for a word it hasn't. At least half the words must be
     * there, the first among them. [accept] is asked first, being quicker.
     */
    fun similar(query: PlaceWords, accept: (Int) -> Boolean, found: (Int, Int) -> Unit) {
        val matchers = query.words.map { Spelling.Matcher(it) }
        for (i in 0 until size) {
            if (!accept(i)) continue
            val end = end(i)
            var held = 0
            var unlikeness = 0
            for ((n, matcher) in matchers.withIndex()) {
                val edits = nearestWord(matcher, query.words[n], starts[i], end)
                if (edits != null) held++ else if (n == 0) break
                unlikeness += edits ?: MISSING
            }
            if (held > 0 && held * 2 >= matchers.size) found(i, unlikeness.coerceAtLeast(1))
        }
    }

    /** The fewest edits from [word] to one of the words in `text[from, end)`, or null when none is similar. */
    private fun nearestWord(matcher: Spelling.Matcher, word: String, from: Int, end: Int): Int? {
        // "7" is not nearly "8", nor "24" nearly "25".
        val allowed = if (word.any(Char::isDigit)) 0 else Spelling.allowance(word.length)
        var best = allowed + 1
        var start = from
        while (start < end) {
            if (text[start] == ' ' || text[start] == '|') { start++; continue }
            var stop = start
            while (stop < end && text[stop] != ' ' && text[stop] != '|') stop++
            best = minOf(best, matcher.distance(text, start, stop, allowed))
            if (best == 0) return 0
            start = stop
        }
        return best.takeIf { it <= allowed }
    }

    private fun end(i: Int): Int = if (i + 1 < size) starts[i + 1] else text.length

    private fun placeAt(position: Int): Int = starts.binarySearch(position).let { if (it >= 0) it else -it - 2 }

    /** Collects a file's places as [ObfSource.places] visits them. */
    class Builder(private val file: String) : PlaceVisitor {
        private val names = StringBuilder()
        private val text = StringBuilder()
        private val nameEnds = Ints()
        private val starts = Ints()
        private val latitudes = Ints()
        private val longitudes = Ints()
        private val whats = Ints()
        private val hours = Ints()
        private var ids = LongArray(1024)
        private val whatTable = ArrayList<What>()
        private val whatIndex = HashMap<String, Int>()
        private val hoursIndex = LinkedHashMap<String, Int>()
        /** Where each id was put: a place under two categories is one place, of the better kind. */
        private val byId = HashMap<Long, Int>()

        override fun visit(poi: ObfPoi) {
            val what = whatIndex.getOrPut(poi.category + '/' + poi.subcategory) {
                whatTable += What(poi.category, poi.subcategory, poi.kind)
                whatTable.size - 1
            }
            val known = if (poi.id == 0L) null else byId[poi.id]
            if (known != null) {
                if (rank(poi.kind) < rank(whatTable[whats[known]].kind)) whats[known] = what
                return
            }
            val i = whats.size
            if (poi.id != 0L) byId[poi.id] = i
            if (i == ids.size) ids = ids.copyOf(i * 2)
            ids[i] = poi.id
            whats += what
            names.append(PoiRules.name(poi))
            nameEnds += names.length
            starts += text.length
            text.append(PlaceLine.of(poi.name, poi.nameEn, poi.brand))
            latitudes += Math.round(poi.latitude * MICRO).toInt()
            longitudes += Math.round(poi.longitude * MICRO).toInt()
            hours += poi.openingHours?.let { text -> hoursIndex.getOrPut(text) { hoursIndex.size } } ?: -1
        }

        private fun rank(kind: PoiKind?): Int = kind?.ordinal ?: PoiKind.entries.size

        fun build() = PlaceNames(
            file, names.toString(), nameEnds.toArray(), text.toString(), starts.toArray(), latitudes.toArray(),
            longitudes.toArray(), ids.copyOf(whats.size), whats.toArray(), whatTable, hours.toArray(), hoursIndex.keys.toList(),
        )
    }

    /** A growing array of ints, unboxed. */
    private class Ints {
        private var values = IntArray(1024)
        var size = 0
            private set

        operator fun get(i: Int): Int = values[i]
        operator fun set(i: Int, value: Int) { values[i] = value }

        operator fun plusAssign(value: Int) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun toArray(): IntArray = values.copyOf(size)
    }

    companion object {
        /** A word of the query the place hasn't at all counts as this many edits. */
        const val MISSING = 3

        /** Millionths of a degree: a tenth of a metre, in an int. */
        private const val MICRO = 1e6

        /** Six ints and a long. */
        private const val BYTES_PER_PLACE = 32L

        private val STOP_WORDS = listOf("stop", "platform")

        /** A stop or platform: named after the place beside it, and never the place meant. */
        fun isStop(category: String, subcategory: String, kind: PoiKind?): Boolean =
            kind == null && category == "transportation" && STOP_WORDS.any { it in subcategory }
    }
}
