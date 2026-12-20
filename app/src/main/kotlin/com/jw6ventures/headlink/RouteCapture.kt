package com.jw6ventures.headlink

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Diagnostics → Route capture: each route asked for the destination, re-routes included,
 * written down so the drive can be routed again on a desktop exactly as the phone asked
 * (docs/navigation.md, "Route capture"). Off by default.
 *
 * An entry holds where the vehicle was, its heading, the destination, any via point, the
 * Routing settings, and what came back (length, time, the re-route guard's and the toll
 * check's outcomes, the roads driven). Live traffic's points are counted, never written: they are made from
 * HERE's and TomTom's data, which is held in memory only (docs/navigation.md, "Live
 * traffic"), so a capture is replayed without traffic.
 *
 * The capture holds places, so it is its own file under the app's files, never part of
 * a report or the session's events. It leaves the phone only when exported from
 * Diagnostics, and Delete removes it. It keeps about [MAX_BYTES] twice over: past that the
 * file becomes the older half and a new one starts.
 *
 * Every write, export and delete runs in turn on one thread, in the order asked: an
 * export holds every entry saved before it and none deleted before it, and never reads a
 * file half begun again.
 *
 * The text format is [write] and [read]'s, one block per route; the host's replay tool
 * reads it back with [read].
 */
object RouteCapture {
    /** One route asked for, and its answer. [request] carries no traffic points. */
    class Entry(
        /** Wall-clock time the answer arrived, ms since 1970 (UTC). */
        val atMs: Long,
        /** [Routing.origin]: who asked (`reroute`, `closure`, `retry`, a destination source). */
        val origin: String,
        /** [Routing.start]: where the start came from (`vehicle`, `phone`). */
        val start: String,
        val request: RouteRequest,
        /** How many traffic points the request carried, and how many of them were closures. */
        val trafficPoints: Int,
        val closures: Int,
        /** The route's length and time, or null when none was found ([error]). */
        val distanceM: Int?,
        val seconds: Int?,
        val error: String?,
        val computeMs: Long,
        /** What the re-route guard did, as [RoadAhead.Outcome] says it, or null when it did not run. */
        val guard: String?,
        /** What the toll check did, as [TollCheck] says it, or null when it did not run. */
        val tolls: String?,
        /** The roads the route drives, in order, a name once per stretch. */
        val roads: List<String>,
    )

    /** The current file is begun again past this size, the previous one kept, bytes. */
    const val MAX_BYTES = 1_000_000L

    private const val DIR = "route-capture"
    private const val CURRENT = "capture.txt"
    private const val OLDER = "capture.old.txt"

    /** The lines a block holds between `capture` and `end`, each at most once. */
    private val FIELDS = setOf("from", "to", "via", "options", "traffic", "route", "failed", "took", "guard", "tolls", "roads")

    /** The settings an `options` line holds, each once; entries written before the toll saving lack `tollsave`. */
    private val OPTIONS = setOf("highways", "tolls", "unpaved", "towns", "tracks", "top", "eta", "tollsave")
    private val OLDER_OPTIONS = OPTIONS - "tollsave"

    /** One thread for every write, export and delete, so they happen in the order asked. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "route-capture").apply { isDaemon = true }
    }

    /**
     * The entry to save for a finished request for the held destination ([trip]), or null
     * when capture is off or the request was not a trip's. Every answer is one, failures and
     * automatic retries included: those are what a replay is for, and the switch's
     * description says so.
     */
    fun record(enabled: Boolean, trip: Boolean, atMs: Long, origin: String, start: String, request: RouteRequest?, result: RouteResult): Entry? =
        if (enabled && trip && request != null) entry(atMs, origin, start, request, result) else null

    /** [entry] for a route request, read off the request and its result. */
    fun entry(atMs: Long, origin: String, start: String, request: RouteRequest, result: RouteResult): Entry {
        val route = result.route
        return Entry(
            atMs, origin, start, request.withNogos(emptyList()), request.nogos.size, request.nogos.count { it.hard },
            route?.distanceM, route?.seconds, if (route == null) result.error ?: "no route" else null,
            result.computeMs, result.ahead?.toString(), route?.tollCheck?.toString(),
            route?.roadNames?.filterNotNull()?.fold(ArrayList()) { roads, name ->
                if (roads.lastOrNull() != name) roads += name
                roads
            } ?: emptyList(),
        )
    }

    /** Appends [entry] to the capture under [filesDir], on the capture's own thread. */
    fun save(filesDir: File, entry: Entry) {
        worker.execute {
            try {
                append(File(filesDir, DIR), entry)
            } catch (e: IOException) {
                // A diagnostic: a full disk loses entries, never the route.
            }
        }
    }

    /**
     * Appends [entry] to [dir]'s capture, making the current file the older one past
     * [MAX_BYTES]. A file the phone stopped writing mid-line is ended first, before it can
     * become the older one, so the next block's `capture` begins a line and the cut one is
     * dropped on [read], not joined to it.
     */
    @Throws(IOException::class)
    fun append(dir: File, entry: Entry) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot make the capture folder")
        val current = File(dir, CURRENT)
        if (endsMidLine(current)) current.appendText("\n", Charsets.UTF_8)
        if (current.length() >= MAX_BYTES) {
            val older = File(dir, OLDER)
            if ((older.exists() && !older.delete()) || !current.renameTo(older)) throw IOException("cannot begin a new capture file")
        }
        current.appendText(write(entry), Charsets.UTF_8)
    }

    /** Whether [file] is there, not empty, and does not end with a line's end. */
    private fun endsMidLine(file: File): Boolean {
        val length = file.length()
        return length > 0 && RandomAccessFile(file, "r").use { raf ->
            raf.seek(length - 1)
            raf.read() != '\n'.code
        }
    }

    /**
     * Everything captured under [filesDir], oldest first (empty when nothing is), read on
     * the capture's thread after every save and delete asked before it. [Future.get] throws
     * the read's failure wrapped in an [java.util.concurrent.ExecutionException].
     */
    fun export(filesDir: File): Future<String> = worker.submit(Callable { exportFrom(File(filesDir, DIR)) })

    /**
     * Everything in [dir]'s capture, oldest first. A file that ends mid-line (an older one
     * from a build that rotated without ending it) is ended here, so the next file's first
     * block is not joined to its last line.
     */
    fun exportFrom(dir: File): String =
        listOf(OLDER, CURRENT).map { File(dir, it) }.filter { it.isFile }.joinToString("") { file ->
            file.readText(Charsets.UTF_8).let { if (it.isEmpty() || it.endsWith('\n')) it else it + '\n' }
        }

    /**
     * Deletes everything captured under [filesDir], after every save asked before it: true
     * once neither file is left, false when one could not be deleted.
     */
    fun delete(filesDir: File): Future<Boolean> = worker.submit(Callable {
        val dir = File(filesDir, DIR)
        val files = listOf(OLDER, CURRENT).map { File(dir, it) }
        files.forEach { it.delete() }
        dir.delete()
        files.none { it.exists() }
    })

    /**
     * [entry] as text: one block, a line per field, ending in `end`. Coordinates and the
     * heading are written exactly ([Double.toString] reads back as the same number), as the
     * re-route guard's cutoffs turn on fractions of a degree.
     */
    fun write(entry: Entry): String {
        val r = entry.request
        val o = r.options
        return buildString {
            append("capture ").append(Instant.ofEpochMilli(entry.atMs)).append(' ').append(entry.origin).append(' ').append(entry.start).append('\n')
            append("from ").append(r.fromLat).append(' ').append(r.fromLon)
            append(" bearing ").append(r.startBearing?.toString() ?: "-").append('\n')
            append("to ").append(r.toLat).append(' ').append(r.toLon).append('\n')
            append("via ").append(if (r.viaLat != null) "${r.viaLat} ${r.viaLon}" else "-").append('\n')
            append("options highways=").append(o.avoidHighways).append(" tolls=").append(o.avoidTolls)
            append(" unpaved=").append(o.avoidUnpaved).append(" towns=").append(o.bypassTowns)
            append(" tracks=").append(o.allowTracks).append(" top=").append(o.topSpeedKmh).append(" eta=").append(o.etaPercent)
            append(" tollsave=").append(o.tollSavingPercent).append('\n')
            append("traffic ").append(entry.trafficPoints).append(" points ").append(entry.closures).append(" closures\n")
            if (entry.distanceM != null && entry.seconds != null) {
                append("route ").append(entry.distanceM).append(" m ").append(entry.seconds).append(" s\n")
            } else {
                append("failed ").append(oneLine(entry.error ?: "no route")).append('\n')
            }
            append("took ").append(entry.computeMs).append(" ms\n")
            entry.guard?.let { append("guard ").append(oneLine(it)).append('\n') }
            entry.tolls?.let { append("tolls ").append(oneLine(it)).append('\n') }
            if (entry.roads.isNotEmpty()) append("roads ").append(entry.roads.joinToString(" | ") { oneLine(it).replace("|", "/") }).append('\n')
            append("end\n")
        }
    }

    /**
     * Every whole entry in [text], in order. A block cut short (the phone stopped
     * mid-write), one with a line it should not hold or a line twice, or one that cannot be
     * read is skipped, not the rest. A block begins only with a line starting `capture`.
     */
    fun read(text: String): List<Entry> {
        val entries = ArrayList<Entry>()
        // The block being read; null between blocks and once its lines are found wrong.
        var fields: HashMap<String, String>? = null
        for (line in text.lineSequence()) {
            val word = line.substringBefore(' ')
            val rest = line.substringAfter(' ', "")
            if (word == "capture") {
                fields = hashMapOf(word to rest)
                continue
            }
            val block = fields ?: continue
            if (line == "end") {
                parse(block)?.let { entries += it }
                fields = null
            } else if (word !in FIELDS || block.put(word, rest) != null) {
                fields = null
            }
        }
        return entries
    }

    private fun parse(fields: Map<String, String>): Entry? = try {
        val head = parts(fields.getValue("capture"), 3)
        val from = parts(fields.getValue("from"), 4)
        require(from[2] == "bearing")
        val to = parts(fields.getValue("to"), 2)
        val via = fields.getValue("via").let { if (it == "-") null else parts(it, 2) }
        // Entries written before the toll saving have seven options and mean none. Every
        // setting is there exactly once, so a block with one twice is skipped, not misread.
        val pairs = fields.getValue("options").split(' ').map { it.split('=').also { kv -> require(kv.size == 2) } }
        val options = pairs.associate { (key, value) -> key to value }
        require(options.size == pairs.size && (options.keys == OPTIONS || options.keys == OLDER_OPTIONS))
        val traffic = parts(fields.getValue("traffic"), 4)
        require(traffic[1] == "points" && traffic[3] == "closures")
        val route = fields["route"]?.let { parts(it, 4) }
        require(route == null || (route[1] == "m" && route[3] == "s"))
        // A route or a failure, never both.
        require((route == null) != (fields["failed"] == null))
        val took = parts(fields.getValue("took"), 2)
        require(took[1] == "ms")
        RouteCapture.Entry(
            atMs = Instant.parse(head[0]).toEpochMilli(),
            origin = head[1],
            start = head[2],
            request = RouteRequest(
                from[0].toDouble(), from[1].toDouble(), to[0].toDouble(), to[1].toDouble(),
                from[3].takeIf { it != "-" }?.toDouble(),
                RouteOptions(
                    avoidHighways = options.getValue("highways").toBooleanStrict(),
                    avoidTolls = options.getValue("tolls").toBooleanStrict(),
                    avoidUnpaved = options.getValue("unpaved").toBooleanStrict(),
                    bypassTowns = options.getValue("towns").toBooleanStrict(),
                    allowTracks = options.getValue("tracks").toBooleanStrict(),
                    topSpeedKmh = options.getValue("top").toInt(),
                    etaPercent = options.getValue("eta").toInt(),
                    tollSavingPercent = options["tollsave"]?.toInt() ?: 0,
                ),
                via?.get(0)?.toDouble(),
                via?.get(1)?.toDouble(),
            ),
            trafficPoints = traffic[0].toInt(),
            closures = traffic[2].toInt(),
            distanceM = route?.get(0)?.toInt(),
            seconds = route?.get(2)?.toInt(),
            error = fields["failed"],
            computeMs = took[0].toLong(),
            guard = fields["guard"],
            tolls = fields["tolls"],
            roads = fields["roads"]?.split(" | ") ?: emptyList(),
        )
    } catch (e: RuntimeException) {
        // A missing field, a word or number out of place, or a request out of range.
        null
    }

    /** [value]'s space-separated words, which must be [count]. */
    private fun parts(value: String, count: Int): List<String> = value.split(' ').also { require(it.size == count) }

    private fun oneLine(text: String): String = text.replace('\n', ' ').replace('\r', ' ')
}
