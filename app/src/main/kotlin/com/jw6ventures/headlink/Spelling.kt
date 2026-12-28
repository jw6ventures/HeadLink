package com.jw6ventures.headlink

import kotlin.math.abs
import kotlin.math.min

/**
 * How far apart two names are spelled: the letters to change, add, drop or swap with their
 * neighbour. What typed search and the voice assistant call "similar" (docs/navigation.md,
 * "Typed search").
 */
object Spelling {
    /**
     * Edits a name of [length] letters may be off by and still be offered: none under four
     * letters, where one edit makes most names any other, one to seven letters, two from eight.
     */
    fun allowance(length: Int): Int = when {
        length < 4 -> 0
        length < 8 -> 1
        else -> 2
    }

    /** The edits between [a] and [b], or `max + 1` once they are known to be more than [max]. */
    fun distance(a: String, b: String, max: Int): Int = Matcher(a).distance(b, 0, b.length, max)

    /**
     * [word] compared with many others: its working rows are kept between calls, so a scan
     * over every name in a map allocates nothing. One thread at a time.
     */
    class Matcher(private val word: String) {
        private var beforeLast = IntArray(word.length + 1)
        private var last = IntArray(word.length + 1)
        private var row = IntArray(word.length + 1)

        /** The edits to `text[from, to)`, or `max + 1` once they are known to be more than [max]. */
        fun distance(text: String, from: Int, to: Int, max: Int): Int {
            val over = max + 1
            if (abs(to - from - word.length) > max) return over
            for (j in last.indices) last[j] = j
            for (i in 1..to - from) {
                val c = text[from + i - 1]
                row[0] = i
                var best = i
                for (j in 1..word.length) {
                    val same = word[j - 1] == c
                    var cost = min(min(last[j], row[j - 1]) + 1, last[j - 1] + if (same) 0 else 1)
                    val swapped = i > 1 && j > 1 && word[j - 2] == c && word[j - 1] == text[from + i - 2]
                    if (swapped) cost = min(cost, beforeLast[j - 2] + 1)
                    row[j] = cost
                    best = min(best, cost)
                }
                if (best > max) return over
                val spare = beforeLast
                beforeLast = last
                last = row
                row = spare
            }
            return min(last[word.length], over)
        }
    }
}
