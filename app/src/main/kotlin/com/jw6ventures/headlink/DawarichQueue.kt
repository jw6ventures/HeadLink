package com.jw6ventures.headlink

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Points waiting to be sent, oldest first, kept in [file] across drives and restarts: at most
 * [maxPoints], none older than [maxAgeMillis], the oldest dropped first.
 *
 * Memory is the truth while the app runs and the file follows it. A point is appended as one
 * line; anything that removes one rewrites the file beside itself and renames it over, so a
 * crash leaves the old file or the new, and at worst a last line cut short, which is skipped.
 * A write that fails is made good by the next call ([unsaved]). While the file cannot be read
 * it is not written either, so what it holds is not lost: points gather in memory, and join
 * the file's once a read succeeds. None is handed out before that, since the file's are older.
 *
 * [clear] is remembered in [deletion] until the files are gone. Until then every call tries
 * again, and the queue holds nothing, hands out nothing and takes no new point: one written
 * now would be deleted with the rest.
 *
 * **Threading:** any thread. Every call may read or write the file, so none belongs on main;
 * [size], [dropped], [unsaved] and [deleting] are plain reads.
 */
class DawarichQueue @JvmOverloads constructor(
    private val file: File,
    private val nowMillis: () -> Long,
    private val deletion: DawarichDeletion,
    private val maxPoints: Int = MAX_POINTS,
    private val maxAgeMillis: Long = MAX_AGE_MILLIS,
) {
    private class Entry(val id: Long, val point: DawarichPoint)

    /** Points handed out for one request; [remove] takes back exactly these. */
    class Batch internal constructor(val points: List<DawarichPoint>, internal val ids: LongRange)

    private val entries = ArrayDeque<Entry>()

    /** What a rewrite is written to before it replaces [file]; a crash can leave it behind. */
    private val next = File(file.path + ".new")
    private var loaded = false
    private var nextId = 0L

    /** How many points wait; 0 until the first call that reads the file. */
    @Volatile
    var size = 0
        private set

    /** Points dropped since the app started: for the cap, their age, or a deletion still to finish. */
    @Volatile
    var dropped = 0L
        private set

    /** Whether the last write failed, so the file is behind until the next one. */
    @Volatile
    var unsaved = false
        private set

    /** Whether [clear] was asked for and could not be finished yet. */
    val deleting: Boolean get() = deletion.pending

    /** Finishes a deletion, reads the file if it has not been, and drops what is too old. */
    @Synchronized
    fun refresh() {
        if (!finishDeletion()) return
        load()
        if (trim() || unsaved) rewrite()
    }

    @Synchronized
    fun add(point: DawarichPoint) {
        if (!finishDeletion()) {
            dropped++
            return
        }
        load()
        entries.addLast(Entry(nextId++, point))
        if (trim() || unsaved) rewrite() else append(point)
    }

    /** The oldest points, at most [limit], or null when none wait or the file is still to be read. They stay until [remove]. */
    @Synchronized
    fun batch(limit: Int): Batch? {
        refresh()
        if (!loaded || entries.isEmpty()) return null
        val taken = entries.take(limit)
        return Batch(taken.map { it.point }, taken.first().id..taken.last().id)
    }

    /** Takes [batch] out. Points the cap, the age or [clear] took meanwhile are already gone. */
    @Synchronized
    fun remove(batch: Batch) {
        if (!finishDeletion()) return
        entries.removeAll { it.id in batch.ids }
        rewrite()
    }

    /** Deletes every point, now or, if storage refuses, as soon as it can be done. */
    @Synchronized
    fun clear() {
        deletion.request()
        finishDeletion()
    }

    /** Carries out a deletion asked for in this run or an earlier one; false while it cannot be finished. */
    private fun finishDeletion(): Boolean {
        if (!deletion.pending) return true
        entries.clear()
        size = 0
        unsaved = false
        try {
            deleteFiles()
        } catch (e: IOException) {
            // Again, in case it could not be stored when it was first asked for.
            deletion.request()
            return false
        }
        // Nothing is left to read.
        loaded = true
        deletion.finished()
        return !deletion.pending
    }

    private fun deleteFiles() {
        Files.deleteIfExists(next.toPath())
        Files.deleteIfExists(file.toPath())
    }

    /** Drops the oldest over the cap and everything too old; whether anything went. */
    private fun trim(): Boolean {
        val before = entries.size
        while (entries.size > maxPoints) entries.removeFirst()
        // Not only from the front: a point's time is its fix's, and the clock can be set back.
        val oldest = nowMillis() - maxAgeMillis
        entries.removeAll { it.point.fix.timeMillis < oldest }
        val gone = before - entries.size
        dropped += gone
        size = entries.size
        return gone > 0
    }

    private fun load() {
        if (loaded) return
        val text = try {
            if (file.exists()) file.readText() else ""
        } catch (e: IOException) {
            unsaved = true
            return
        }
        loaded = true
        next.delete()
        val lines = text.split('\n').filter { it.isNotEmpty() }
        val saved = lines.mapNotNull(::parse)
        // Before any point recorded while the file could not be read. Those count up from 0, so
        // these take the ids below it.
        entries.addAll(0, saved.mapIndexed { at, point -> Entry(at.toLong() - saved.size, point) })
        size = entries.size
        // A line cut short must not have the next one appended to it.
        if (saved.size < lines.size || (text.isNotEmpty() && !text.endsWith('\n'))) rewrite()
    }

    private fun append(point: DawarichPoint) {
        size = entries.size
        save {
            file.parentFile?.mkdirs()
            file.appendText(line(point))
        }
    }

    private fun rewrite() {
        size = entries.size
        save {
            if (entries.isEmpty()) {
                deleteFiles()
            } else {
                file.parentFile?.mkdirs()
                next.bufferedWriter().use { out -> entries.forEach { out.write(line(it.point)) } }
                Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        }
    }

    private inline fun save(write: () -> Unit) {
        if (!loaded) return
        unsaved = try {
            write()
            false
        } catch (e: IOException) {
            true
        }
    }

    companion object {
        const val MAX_POINTS = 10_000
        const val MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
        private const val FIELDS = 8

        /** The fields, tab separated, empty for none; the device id holds no control character. */
        private fun line(point: DawarichPoint): String = with(point.fix) {
            listOf(
                timeMillis, latitude, longitude, accuracyMetres, speedMetresPerSecond, bearingDegrees, altitudeMetres,
                point.deviceId,
            ).joinToString("\t", postfix = "\n") { it?.toString() ?: "" }
        }

        private fun parse(line: String): DawarichPoint? {
            val parts = line.split('\t')
            if (parts.size != FIELDS) return null
            fun number(at: Int): Double? = parts[at].toDoubleOrNull()?.takeIf { it.isFinite() }
            return DawarichPoint(
                DawarichFix(
                    timeMillis = parts[0].toLongOrNull() ?: return null,
                    latitude = number(1)?.takeIf { it in -90.0..90.0 } ?: return null,
                    longitude = number(2)?.takeIf { it in -180.0..180.0 } ?: return null,
                    accuracyMetres = number(3),
                    speedMetresPerSecond = number(4),
                    bearingDegrees = number(5),
                    altitudeMetres = number(6),
                ),
                DawarichSettings.cleanDeviceId(parts[7]) ?: return null,
            )
        }
    }
}

/**
 * Whether the waiting points are to be deleted, kept where a restart cannot lose it. Android's
 * is in [DawarichPrefs], so that removing an account and asking for this are stored as one.
 */
interface DawarichDeletion {
    /** From [request] until [finished] has been stored. */
    val pending: Boolean

    /** Whether it was stored; if not, it holds until a restart. Asking again tries again. */
    fun request(): Boolean

    /** The files are gone. [pending] stays true if that could not be stored. */
    fun finished()
}
