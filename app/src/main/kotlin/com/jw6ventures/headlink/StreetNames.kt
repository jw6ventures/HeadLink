package com.jw6ventures.headlink

/** How a name matched what was typed: the same words, the same name, or the start of it. 0 is no match. */
internal object NameLevel {
    const val NONE = 0
    const val PREFIX = 1
    const val FULL = 2
    const val EXACT = 3
}

/** A street's name in every form the matcher compares. */
internal class StreetName(val street: ObfStreet) {
    /** The name without OsmAnd's "(Downtown)": the stretches of one street share it. */
    val base = baseName(street.name)
    val norm = AddressText.normalize(base)
    val forms: List<NameForms> = buildList {
        add(NameForms.of(base))
        street.nameEn?.takeIf { it.isNotBlank() && it != street.name }?.let { add(NameForms.of(baseName(it))) }
    }

    companion object {
        /** A trailing "(Downtown)": OsmAnd's tag for one of several stretches with one name in one city. */
        private val PAREN = Regex("""\s*\(([^()]*)\)\s*$""")

        private fun baseName(name: String): String = PAREN.replace(name, "").ifBlank { name }

        /** OsmAnd's neighbourhood for one stretch of a split street ("Downtown"), or "". */
        fun area(street: ObfStreet): String = PAREN.find(street.name)?.groupValues?.get(1)?.trim() ?: ""
    }
}

/** One spelling of a street's name, from its folded words. */
internal class NameForms(val rawWords: List<String>) {
    val words: List<String> = AddressText.canonical(rawWords)
    val norm: String = words.joinToString(" ")
    val dirs = words.filter(AddressText::isDirection).toSet()
    private val coreWords = words.filterNot(AddressText::isDirection)

    /** Without direction words: "s congress ave" is "congress ave". */
    val core = coreWords.joinToString(" ")

    /** The type word [core] ends in ("ave"), or null. */
    val type: String? = coreWords.lastOrNull()?.takeIf { coreWords.size > 1 && AddressText.isType(it) }

    /** [core] without [type]: "congress". */
    val coreNoType = (if (type != null) coreWords.dropLast(1) else coreWords).joinToString(" ")

    /** As written but folded, direction words dropped, for a word half typed ("congress aven"). */
    val rawCore = rawWords.filterNot(AddressText::isDirectionForm).joinToString(" ")

    companion object {
        fun of(name: String) = NameForms(AddressText.words(AddressText.fold(name)))
    }
}

/** The street part of one reading, compared with the names in the maps. */
internal class StreetQuery(q: AddressQuery) {
    private val typed = NameForms(q.streetRaw.split(' ').filter { it.isNotEmpty() })
    val isBlank = typed.norm.isEmpty()

    /** The word every direct match has a word starting with: what a town's names are first searched for. */
    val firstWords: List<String> = listOf(typed.core, typed.rawCore, typed.norm)
        .mapNotNull { it.substringBefore(' ').ifEmpty { null } }.distinct()

    /** The best [NameLevel] of a street's names. */
    fun level(name: StreetName): Int = name.forms.maxOf(::level)

    fun level(f: NameForms): Int {
        if (f.norm == typed.norm) return NameLevel.EXACT
        if (typed.core.isEmpty() || !f.dirs.containsAll(typed.dirs)) return NameLevel.NONE
        if (f.core == typed.core || f.coreNoType == typed.core) return NameLevel.FULL
        if (f.core.startsWith(typed.core) || f.norm.startsWith(typed.norm) ||
            (typed.rawCore.isNotEmpty() && f.rawCore.startsWith(typed.rawCore))) {
            return NameLevel.PREFIX
        }
        return NameLevel.NONE
    }

    // ---- similar names ---------------------------------------------------------------------

    /** A last word that is a type misspelled or half typed ("avnue"), read as that type. */
    private val mendedType: String? =
        if (typed.type == null && typed.coreNoType.contains(' ')) AddressText.typeLike(typed.coreNoType.substringAfterLast(' ')) else null
    private val type: String? = typed.type ?: mendedType

    /** The name alone, no direction and no type: what spelling is compared on. */
    val bareName: String = if (mendedType != null) typed.coreNoType.substringBeforeLast(' ') else typed.coreNoType
    private val matcher = Spelling.Matcher(bareName)
    val allowance = Spelling.allowance(bareName.count { it != ' ' })

    /** A road known by its number is that number or another road: "FM 1431" is never like "FM 1432". */
    private val numbers = numbersOf(bareName)

    /** How unlike the names of a street are, at best: 1 and up, or null when none is similar. */
    fun unlikeness(name: StreetName): Int? = name.forms.mapNotNull(::unlikeness).minOrNull()

    private fun unlikeness(f: NameForms): Int? {
        val edits = edits(f.coreNoType, 0, f.coreNoType.length) ?: return null
        val otherType = type != null && f.type != null && type != f.type
        val total = edits + (if (otherType) 1 else 0) + (if (mendedType != null) 1 else 0) +
            (if (f.dirs == typed.dirs) 0 else 1)
        return total.coerceAtLeast(1)
    }

    /** The edits from [bareName] to `text[from, to)`, or null when it isn't similar. */
    fun edits(text: String, from: Int, to: Int): Int? {
        if (bareName.isEmpty()) return null
        val edits = matcher.distance(text, from, to, allowance)
        if (edits > allowance) return null
        if (edits > 0 && numbers != numbersOf(text.substring(from, to))) return null
        return edits
    }

    private fun numbersOf(name: String): List<String> = name.split(' ').filter { word -> word.any(Char::isDigit) }
}
