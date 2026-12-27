package com.jw6ventures.headlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The search screen's searches (docs/phone-app.md, "Search"): 250 ms after the last keystroke,
 * or at once for a filter, and a newer one cancels a search still running.
 *
 * [AddressSearch] does the work on background threads over [ObfLibrary]'s open files; this
 * only debounces, cancels and counts. **Nothing typed, found or picked is kept or reported**
 * (P6.4): [report] carries counts only, and there is no history.
 */
object PhoneSearch {
    /** After the last keystroke, before a search starts. */
    const val DEBOUNCE_MS = 250L

    private val main = Handler(Looper.getMainLooper())

    // Two, so that a search overtaken while it reads a file's names, which can't be
    // stopped halfway, does not hold up the one that overtook it.
    private val workers: ExecutorService =
        Executors.newFixedThreadPool(2) { runnable ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            }, "phone-search").apply { isDaemon = true }
        }

    /** Bumped by every search asked for; one whose number is no longer current stops. */
    private val generation = AtomicLong()
    private var pending: Runnable? = null

    // Counts, for the report.
    private val queries = AtomicInteger()
    private val cancelled = AtomicInteger()
    private val failures = AtomicInteger()
    private val shown = AtomicInteger()
    private val notExactShown = AtomicInteger()
    private val empty = AtomicInteger()
    private val picks = AtomicInteger()
    private val notExactPicks = AtomicInteger()
    private val byType = AtomicInteger()
    private val byCategory = AtomicInteger()
    private val byPlace = AtomicInteger()
    private val byDistance = AtomicInteger()
    private val byHours = AtomicInteger()

    /**
     * Searches [delayMs] from now, forgetting any search under way. [request] makes the search
     * on the main thread when it starts. [deliver] gets the results there, first those known
     * while the maps' names are still being read (with false), then all; never those of a
     * search overtaken by a newer one. Main thread.
     */
    fun search(context: Context, delayMs: Long, request: () -> SearchRequest, deliver: (List<Suggestion>, Boolean) -> Unit) {
        val app = context.applicationContext
        cancel()
        val mine = generation.get()
        val start = Runnable {
            pending = null
            queries.incrementAndGet()
            val asked = request()
            workers.execute { run(app, asked, mine, deliver) }
        }
        pending = start
        main.postDelayed(start, delayMs)
    }

    private fun run(app: Context, request: SearchRequest, mine: Long, deliver: (List<Suggestion>, Boolean) -> Unit) {
        val stale = { generation.get() != mine }
        fun give(found: List<Suggestion>, whole: Boolean) = main.post { if (!stale()) deliver(found, whole) }
        val found = if (stale()) emptyList() else try {
            SearchEngine.of(app).search(request, stale) { give(it, false) }
        } catch (e: RuntimeException) {
            // A file replaced mid-read, a malformed one: no results this time.
            failures.incrementAndGet()
            emptyList()
        }
        if (stale()) {
            cancelled.incrementAndGet()
            return
        }
        shown.addAndGet(found.size)
        notExactShown.addAndGet(found.count { !it.isDirect })
        if (found.isEmpty()) empty.incrementAndGet()
        give(found, true)
    }

    /** Finds the town named [name], the largest and nearest [near] of several; null when no map has it. Main thread. */
    fun town(context: Context, name: String, near: Pair<Double, Double>?, deliver: (ObfCity?) -> Unit) {
        val app = context.applicationContext
        workers.execute {
            val town = SearchEngine.of(app).town(name, near?.first, near?.second)
            main.post { deliver(town) }
        }
    }

    /** Stops any search waiting or under way: the screen was left. */
    fun cancel() {
        generation.incrementAndGet()
        pending?.let(main::removeCallbacks)
        pending = null
    }

    /** A result was tapped; the place itself is not recorded. */
    fun picked(result: Suggestion) {
        picks.incrementAndGet()
        if (!result.isDirect) notExactPicks.incrementAndGet()
    }

    /** A filter was changed from [before] to [after]: which, never to what. */
    fun filtered(before: SearchFilters, after: SearchFilters) {
        if (before.type != after.type) byType.incrementAndGet()
        if (before.category != after.category) byCategory.incrementAndGet()
        if (before.where != after.where || before.town !== after.town) byPlace.incrementAndGet()
        if (before.maxMetres != after.maxMetres) byDistance.incrementAndGet()
        if (before.openNow != after.openNow) byHours.incrementAndGet()
    }

    /**
     * Text that already says where to go — coordinates, a `geo:` URI, an OsmAnd link, two
     * points — is not searched: it routes as it is.
     */
    fun looksLikeSearch(text: String): Boolean =
        RouteRequest.parse(text) == null && DestinationParser.parseText(text) !is ParsedDestination.Found

    /** `[routing]` lines: counts only, never what was typed or chosen. */
    fun report(): String =
        "search_queries=$queries search_cancelled=$cancelled search_failures=$failures " +
            "search_suggestions_shown=$shown search_not_exact_shown=$notExactShown search_empty=$empty " +
            "search_picks=$picks search_not_exact_picks=$notExactPicks\n" +
            "search_filters=type:$byType,category:$byCategory,where:$byPlace,distance:$byDistance,open_now:$byHours\n" +
            SearchEngine.report()
}
