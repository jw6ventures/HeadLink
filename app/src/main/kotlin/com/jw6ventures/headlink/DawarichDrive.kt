package com.jw6ventures.headlink

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps a session's latest fix and records it to [queue] once an interval: the car's while it
 * has one, else the phone's, the order guidance follows.
 *
 * [onCar] and [onPhone] are called on main, [record] on [DawarichDrive]'s thread.
 */
class DawarichSampler(
    private val settings: () -> DawarichSettings,
    private val queue: DawarichQueue,
    private val clock: DawarichClock,
) {
    @Volatile
    private var car: DawarichFix? = null

    @Volatile
    private var phone: DawarichFix? = null

    /** Main only: the drive's evidence for the car's speed and bearing scales, and its last GPS values. */
    private var scales = ScaleEvidence()
    private var carGps: List<Int?> = emptyList()

    /** [record]'s thread only. */
    private var lastFixMillis: Long? = null
    private var lastRecordedAt: Long? = null

    @Volatile
    var recorded = 0L
        private set

    /**
     * The car sends no time with a fix, so it is when the fix arrived. Its message repeats the
     * last fix whenever the speed or the gear changes, and still does once GPS is lost, so only
     * a change in the GPS values themselves is a new one.
     *
     * Its accuracy and altitude are left out: their units are not established
     * (docs/references.md), and a wrong number would be drawn as a real one.
     */
    fun onCar(reading: VehicleReading) {
        scales = scales.and(reading)
        val position = reading.position()
        if (position == null) {
            car = null
            return
        }
        val gps = listOf(
            reading.latitude?.raw, reading.longitude?.raw, reading.bearing?.raw, reading.gpsSpeed?.raw,
            reading.accuracyMetres, reading.altitudeMetres,
        )
        if (car != null && gps == carGps) return
        carGps = gps
        val scaled = reading.at(scales)
        car = DawarichFix(
            latitude = position.first,
            longitude = position.second,
            timeMillis = clock.wall(),
            speedMetresPerSecond = scaled.speed(),
            bearingDegrees = scaled.bearing?.takeIf { it.validated }?.value,
        )
    }

    fun onPhone(fix: DawarichFix) {
        phone = fix
    }

    /**
     * Records the current fix if the interval has passed since the last one recorded. With no
     * new fix it stays due, so a point follows as soon as there is one.
     */
    fun record() {
        val fix = car ?: phone ?: return
        if (fix.timeMillis == lastFixMillis) return
        val now = clock.elapsed()
        // Under the queue's lock, so that turning this off and then clearing the queue cannot
        // have a point land in between.
        synchronized(queue) {
            val s = settings()
            if (!s.usable) return
            // Half a tick early is on time, or a 5 s interval would often take 6.
            if (lastRecordedAt?.let { now - it < s.intervalSeconds * 1000L - DawarichDrive.TICK_MILLIS / 2 } == true) return
            queue.add(DawarichPoint(fix, s.deviceId))
        }
        lastFixMillis = fix.timeMillis
        lastRecordedAt = now
        recorded++
    }
}

/**
 * Dawarich for the length of one projection: every second [sampler] is asked for a point, and
 * [uploader] is set going when it may send. Each has a thread of its own, so a slow server
 * holds up neither the next point nor anything else, and neither is main or projection's.
 */
class DawarichDrive(
    private val sampler: DawarichSampler,
    private val uploader: DawarichUploader,
    private val queue: DawarichQueue,
) {
    private val ticker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { daemon(it, "dawarich-record") }
    private val sender: ExecutorService = Executors.newSingleThreadExecutor { daemon(it, "dawarich-upload") }
    private val sending = AtomicBoolean(false)
    private val countsBefore = uploader.counts
    private val droppedBefore = queue.dropped
    private val recordedBefore = sampler.recorded

    @Volatile
    private var active = true

    private val crashes = AtomicLong()

    fun start() {
        uploader.driveStarted()
        ticker.scheduleWithFixedDelay(::tick, 0, TICK_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** Never throws: an exception would silently end the ticks, or on another thread the app. */
    private fun tick() = contained {
        // First, so points left by an earlier drive are known, and any too old are gone.
        queue.refresh()
        sampler.record()
        if (queue.size > 0 && uploader.due() && sending.compareAndSet(false, true)) {
            sender.execute {
                contained { uploader.drain { active } }
                sending.set(false)
            }
        }
    }

    private inline fun contained(work: () -> Unit) {
        try {
            work()
        } catch (e: RuntimeException) {
            crashes.incrementAndGet()
        }
    }

    /** Returns at once. A request already sent is let finish, so that its points are not sent twice; no other follows. */
    fun stop() {
        active = false
        ticker.shutdown()
        sender.shutdown()
    }

    /** `key=value` lines for the session report: counts only, never a place, the server, the device id or the key. */
    fun report(enabled: Boolean): String {
        val counts = uploader.counts - countsBefore
        return "dawarich_on=$enabled dawarich_recorded=${sampler.recorded - recordedBefore} dawarich_sent=${counts.sent} " +
            "dawarich_failed=${counts.failures} dawarich_rejected=${counts.rejected} " +
            "dawarich_dropped=${queue.dropped - droppedBefore} dawarich_queued=${queue.size} " +
            "dawarich_key_refused=${uploader.status.keyRefused} dawarich_unsaved=${queue.unsaved} " +
            "dawarich_deleting=${queue.deleting} dawarich_crashes=${crashes.get()}\n"
    }

    companion object {
        const val TICK_MILLIS = 1_000L

        private fun daemon(work: Runnable, name: String) = Thread(work, name).apply { isDaemon = true }
    }
}
