package com.jw6ventures.headlink

/** The words that ask for a kind of place rather than for one by name: "gas", "the nearest gas station". */
internal object PlaceCategory {
    private val PHRASES: Map<String, PoiKind> = buildMap {
        fun kind(kind: PoiKind, vararg phrases: String) = phrases.forEach { put(it, kind) }
        kind(PoiKind.GAS, "gas", "gas station", "gas stations", "gasoline", "fuel", "fuel station", "fuel stations",
            "petrol", "petrol station", "filling station", "service station")
        kind(PoiKind.FOOD, "food", "restaurant", "restaurants", "place to eat", "places to eat")
        kind(PoiKind.SHOP, "shop", "shops", "shopping", "store", "stores")
    }
    private val BEFORE = setOf("the", "a", "an", "any", "nearest", "closest", "nearby")
    private val AFTER = listOf(
        listOf("near", "me"), listOf("around", "me"), listOf("around", "here"), listOf("near", "here"),
        listOf("close", "by"), listOf("nearby"), listOf("in"), listOf("near"),
    )

    /** The kind [words] name, or null when they are something else. */
    fun of(words: List<String>): PoiKind? = PHRASES[bare(words).joinToString(" ")]

    /** Folded [words] without "the nearest" before and "near me" after, unless they are nothing else. */
    fun bare(words: List<String>): List<String> {
        var left = words.dropWhile { it in BEFORE }
        AFTER.firstOrNull { left.size > it.size && left.takeLast(it.size) == it }?.let { left = left.dropLast(it.size) }
        return left.ifEmpty { words }
    }
}
