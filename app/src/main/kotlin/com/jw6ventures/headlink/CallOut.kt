package com.jw6ventures.headlink

/** The sentences that say why a result is not what was asked for ([Suggestion.reason]). */
internal object CallOut {
    fun street(typed: String): String = "Closest street name to '$typed'."
    fun town(typed: String): String = "Closest town name to '$typed'."
    fun place(typed: String): String = "Closest place name to '$typed'."

    /** The place is named as typed; its [town] is only like the one typed. */
    fun place(townTyped: String, town: String): String = "In $town, the closest town name to '$townTyped'."

    /** The number isn't in the map, but lies between two that are. */
    const val ESTIMATED = "Position estimated from the house numbers around it."

    const val NO_NUMBERS = "The map has no house numbers on this street."

    /** [asked] isn't on the street; [found] is the nearest, or the nearest on the farther side of it ([word]). */
    fun number(asked: HouseNumber, found: KnownNumber, word: String): String {
        val side = if (asked.value % 2 != found.number.value % 2) ", across the street" else ""
        val estimated = if (found.estimated) ", position estimated" else ""
        return "No ${asked.text} on this street. Nearest$word is ${found.number.text}$side$estimated."
    }
}
