package com.jw6ventures.headlink

import net.osmand.binary.BinaryMapIndexReader
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * OsmAnd's own readers over the open maps that have routing data, each on a file handle of
 * its own. A reader stays open while its map is in [maps] under the same id, so a map file
 * replaced on disk is reopened and one taken away is closed.
 *
 * Not thread-safe, as OsmAnd's reader is not: whoever reads roads on a thread of its own has
 * its own instance ([OsmAndRouter], [NearbyRoads]).
 */
class RoutingReaders(
    /** The maps to read, asked again at every [current]. */
    private val maps: () -> List<OsmAndRouter.MapFile>,
) {
    class Opened(val map: OsmAndRouter.MapFile, val file: RandomAccessFile, val reader: BinaryMapIndexReader)

    private val open = LinkedHashMap<String, Opened>()

    /** The maps open now, as the last [current] left them. */
    val opened: List<Opened> get() = open.values.toList()

    /** The ids of [opened]: a different set means different roads may be found. */
    val ids: Set<String> get() = open.keys.toSet()

    /** A reader for every map with routing data, opened or closed to match [maps]. */
    fun current(): List<BinaryMapIndexReader> {
        val wanted = maps()
        val wantedIds = wanted.map { it.id }.toSet()
        val gone = open.keys.filter { it !in wantedIds }
        for (id in gone) open.remove(id)?.let { closeQuietly(it.file) }
        for (map in wanted) {
            if (map.id !in open) open(map)?.let { open[map.id] = it }
        }
        return open.values.map { it.reader }
    }

    /**
     * Closes [reader], to be opened afresh by the next [current]: OsmAnd's decoder leaves its
     * input limits pushed when a read fails, and every later read through it would fail too.
     */
    fun drop(reader: BinaryMapIndexReader) {
        val id = open.entries.firstOrNull { it.value.reader === reader }?.key ?: return
        open.remove(id)?.let { closeQuietly(it.file) }
    }

    /** Closes every open map. */
    fun close() {
        for (entry in open.values) closeQuietly(entry.file)
        open.clear()
    }

    /** [map] opened, or null when it will not open or has nothing to route on (an address- or POI-only file). */
    private fun open(map: OsmAndRouter.MapFile): Opened? {
        var file: RandomAccessFile? = null
        try {
            file = map.open()
            // A File only for its name: OsmAnd reads the region from it, and the path
            // may say nothing of the file's own name.
            val named = object : File(map.path) {
                override fun getName(): String = map.name
            }
            val reader = BinaryMapIndexReader(file, named)
            if (reader.routingIndexes.isNotEmpty()) return Opened(map, file, reader)
        } catch (e: IOException) {
            ObfReaderFailures.note(e)
        } catch (e: RuntimeException) {
            // A malformed file is skipped, never a crash on the reading thread.
            ObfReaderFailures.note(e)
        }
        file?.let(::closeQuietly)
        return null
    }

    private fun closeQuietly(file: RandomAccessFile) {
        try {
            file.close()
        } catch (e: IOException) {
            // Nothing to do: the file was only read.
        }
    }
}
