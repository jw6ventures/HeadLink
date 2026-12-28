package com.jw6ventures.headlink

import kotlin.math.max
import kotlin.math.min

/**
 * Counts for the report: never a typed word, a place name or a position. Shared
 * across threads; every method is synchronized.
 */
class SearchStats {
    /** One frozen copy of the counts. [p50Ms] and [p95Ms] are over the last [WINDOW] finished queries. */
    data class Snapshot(
        val queries: Int,
        val cancelled: Int,
        val empty: Int,
        val sourcesFailed: Int,
        val results: Map<SuggestionKind, Int>,
        /** How many of [results] were not direct matches. */
        val notDirect: Int,
        val p50Ms: Long,
        val p95Ms: Long,
        val maxMs: Long,
    ) {
        /** One report line, counts only. */
        fun line(): String =
            "search queries=$queries cancelled=$cancelled empty=$empty failed_sources=$sourcesFailed " +
                SuggestionKind.values().joinToString(" ") { "${it.name.lowercase()}=${results[it] ?: 0}" } +
                " not_direct=$notDirect p50_ms=$p50Ms p95_ms=$p95Ms max_ms=$maxMs"
    }

    private var queries = 0
    private var cancelled = 0
    private var empty = 0
    private var sourcesFailed = 0
    private val results = IntArray(SuggestionKind.values().size)
    private var notDirect = 0
    private val times = LongArray(WINDOW)
    private var timesCount = 0
    private var maxMs = 0L

    @Synchronized internal fun failed() { sourcesFailed++ }

    @Synchronized internal fun cancelledQuery() { queries++; cancelled++ }

    @Synchronized internal fun finished(found: List<Suggestion>, ms: Long) {
        queries++
        if (found.isEmpty()) empty++
        for (s in found) results[s.kind.ordinal]++
        notDirect += found.count { !it.isDirect }
        times[timesCount % WINDOW] = ms
        timesCount++
        maxMs = max(maxMs, ms)
    }

    @Synchronized fun snapshot(): Snapshot {
        val n = min(timesCount, WINDOW)
        val sorted = times.copyOf(n).also { it.sort() }
        fun pct(p: Double): Long = if (n == 0) 0 else sorted[min(n - 1, (p * n).toInt())]
        return Snapshot(
            queries, cancelled, empty, sourcesFailed,
            SuggestionKind.values().associateWith { results[it.ordinal] },
            notDirect,
            pct(0.50), pct(0.95), maxMs,
        )
    }

    companion object {
        const val WINDOW = 200
    }
}
