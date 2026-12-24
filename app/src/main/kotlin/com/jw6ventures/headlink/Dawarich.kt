package com.jw6ventures.headlink

import android.content.Context
import android.location.Location
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors

/**
 * The app's one Dawarich queue and uploader, shared by the card on the Settings tab and the
 * drive under way, and the Android side of both: the queue's file, the clock and the
 * preferences. The rules are in the classes it joins, which the host tests cover.
 */
object Dawarich {
    /** The card's own work on the queue's file, off main. */
    private val background = Executors.newSingleThreadExecutor { work ->
        Thread(work, "dawarich-card").apply { isDaemon = true }
    }

    private val clock = object : DawarichClock {
        override fun wall(): Long = System.currentTimeMillis()
        override fun elapsed(): Long = SystemClock.elapsedRealtime()
    }

    private class Shared(val queue: DawarichQueue, val uploader: DawarichUploader)

    @Volatile
    private var shared: Shared? = null

    /** Told, on any thread, when the status or the queue may have changed. Set by the card while it is on screen. */
    @Volatile
    var listener: (() -> Unit)? = null

    private fun shared(context: Context): Shared = shared ?: synchronized(this) {
        shared ?: run {
            val app = context.applicationContext
            val queue = DawarichQueue(File(app.filesDir, "dawarich/queue"), clock::wall, DawarichPrefs.deletion(app))
            val uploader = DawarichUploader(
                settings = { DawarichPrefs.load(app) },
                queue = queue,
                client = DawarichClient(UrlConnectionServer()),
                clock = clock,
                initial = DawarichPrefs.loadStatus(app),
                onStatus = { status ->
                    DawarichPrefs.saveStatus(app, status)
                    listener?.invoke()
                },
            )
            Shared(queue, uploader).also { shared = it }
        }
    }

    fun sampler(context: Context): DawarichSampler {
        val app = context.applicationContext
        return DawarichSampler({ DawarichPrefs.load(app) }, shared(app).queue, clock)
    }

    fun drive(context: Context, sampler: DawarichSampler): DawarichDrive =
        shared(context).let { DawarichDrive(sampler, it.uploader, it.queue) }

    fun status(context: Context): DawarichStatus = shared(context).uploader.status

    /** Points waiting, as last known; [refresh] reads the file for it. */
    fun waiting(context: Context): Int = shared(context).queue.size

    /** Whether the waiting points could not be written to the phone's storage. */
    fun unsaved(context: Context): Boolean = shared(context).queue.unsaved

    /** Whether the waiting points are to be deleted and are not yet; none is sent meanwhile. */
    fun deleting(context: Context): Boolean = shared(context).queue.deleting

    /** Reads the queue's file, or finishes deleting it. */
    fun refresh(context: Context) = onQueue(context) { it.refresh() }

    fun clear(context: Context) = onQueue(context) { it.clear() }

    private fun onQueue(context: Context, work: (DawarichQueue) -> Unit) {
        val queue = shared(context).queue
        background.execute {
            work(queue)
            listener?.invoke()
        }
    }

    fun accountSaved(context: Context) = shared(context).uploader.accountSaved()

    /** Off the main thread only: asks the server. */
    fun check(context: Context): DawarichCheck = DawarichClient(UrlConnectionServer()).check(DawarichPrefs.load(context))

    /** Android's fix, with only what it says it has. */
    fun fix(location: Location) = DawarichFix(
        latitude = location.latitude,
        longitude = location.longitude,
        timeMillis = location.time,
        accuracyMetres = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
        speedMetresPerSecond = if (location.hasSpeed()) location.speed.toDouble() else null,
        bearingDegrees = if (location.hasBearing()) location.bearing.toDouble() else null,
        altitudeMetres = if (location.hasAltitude()) location.altitude else null,
    )
}
