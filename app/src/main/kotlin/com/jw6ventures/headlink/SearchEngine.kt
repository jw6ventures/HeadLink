package com.jw6ventures.headlink

import android.content.Context
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's one [AddressSearch], over [ObfLibrary]'s open files: the phone's search screen and
 * the voice assistant share it, and so the names it has read, which take seconds to read and
 * megabytes to keep.
 */
object SearchEngine {
    @Volatile
    private var engine: AddressSearch? = null
    private val warming = AtomicBoolean()

    fun of(context: Context): AddressSearch {
        val app = context.applicationContext
        return engine ?: synchronized(this) {
            engine ?: AddressSearch { ObfLibrary.sources(app) }.also { engine = it }
        }
    }

    /**
     * Reads the maps' names ahead of a search that is likely soon, starting around [near]. On a
     * thread of its own at background priority: a search asked for meanwhile is not queued
     * behind it, except for places still being read, and shares what it has read. Once at a time; quick when nothing is left to read.
     */
    fun warm(context: Context, near: Pair<Double, Double>?) {
        val search = of(context)
        if (!warming.compareAndSet(false, true)) return
        Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                search.warm(near?.first, near?.second)
            } finally {
                warming.set(false)
            }
        }, "search-names").apply { isDaemon = true }.start()
    }

    /** The phone is short of memory and nothing of the app shows: the names can be read again. */
    fun trim() {
        engine?.forget()
    }

    /** The engine's own counts, results by kind and query times: a line, or "" before any search. */
    fun report(): String = engine?.stats?.snapshot()?.line()?.let { "$it\n" } ?: ""
}
