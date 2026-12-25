package com.jw6ventures.headlink

/** What the card says of past uploads, kept across restarts. Times are wall-clock milliseconds, 0 for never. */
data class DawarichStatus(
    val lastSentMillis: Long = 0,
    val lastErrorMillis: Long = 0,
    val lastError: String = "",
    /** The server refused the key: nothing is sent until the address or the key is saved again. */
    val keyRefused: Boolean = false,
)

/** Points sent and dropped as refused, and uploads that failed; for the report. */
data class DawarichCounts(val sent: Long = 0, val rejected: Long = 0, val failures: Long = 0) {
    operator fun minus(other: DawarichCounts) =
        DawarichCounts(sent - other.sent, rejected - other.rejected, failures - other.failures)
}

/**
 * Empties [queue] to the server, a batch a request and oldest first, and decides after each
 * answer whether to go on, wait or stop. A batch leaves the queue once the server has
 * answered it, never before.
 *
 * One for the app's life, so a drive that starts while the last one's request is still
 * waiting for its answer cannot send the same points again: [drain] runs one at a time.
 */
class DawarichUploader(
    private val settings: () -> DawarichSettings,
    private val queue: DawarichQueue,
    private val client: DawarichClient,
    private val clock: DawarichClock,
    initial: DawarichStatus,
    /** Told after every change, on the thread that made it. */
    private val onStatus: (DawarichStatus) -> Unit,
) {
    /** Held by [drain] throughout, network included; [state] only for a moment. */
    private val draining = Any()
    private val state = Any()
    private var failuresInARow = 0
    private var retryAtMillis = Long.MIN_VALUE

    @Volatile
    var status = initial
        private set

    @Volatile
    var counts = DawarichCounts()
        private set

    /** Whether [drain] would try to send now, as far as is known without reading the queue's file. */
    fun due(): Boolean = settings().usable && !status.keyRefused && synchronized(state) { clock.elapsed() >= retryAtMillis }

    /** Sends batches while [active], until the queue is empty or an answer says to wait. Blocks on the network. */
    fun drain(active: () -> Boolean) = synchronized(draining) {
        while (active() && due()) {
            // Read on both sides of the points, which stay queued if this was turned off or the
            // account replaced in between: the old account's must not go to the new one, nor a
            // point recorded for the new one to the old. The loop then asks again.
            val used = settings()
            val batch = queue.batch(BATCH_SIZE) ?: break
            val now = settings()
            if (!now.usable || !now.sameAccount(used)) continue
            finish(batch, used, send(used, batch))
        }
    }

    private fun send(used: DawarichSettings, batch: DawarichQueue.Batch): DawarichUpload = try {
        client.upload(used, batch.points)
    } catch (e: RuntimeException) {
        // Android throws SecurityException, not IOException, where the network permission is withheld.
        DawarichUpload(DawarichVerdict.RETRY, "The request could not be made (${e.javaClass.simpleName})")
    }

    private fun finish(batch: DawarichQueue.Batch, used: DawarichSettings, upload: DawarichUpload) {
        if (upload.verdict == DawarichVerdict.SENT || upload.verdict == DawarichVerdict.REJECTED) queue.remove(batch)
        val points = batch.points.size
        val changed = synchronized(state) {
            counts = when (upload.verdict) {
                DawarichVerdict.SENT -> counts.copy(sent = counts.sent + points)
                DawarichVerdict.REJECTED -> counts.copy(rejected = counts.rejected + points, failures = counts.failures + 1)
                else -> counts.copy(failures = counts.failures + 1)
            }
            // A pause after a refused batch too: a mistyped path refuses everything, and
            // must not empty the queue before the card has been read.
            if (upload.verdict == DawarichVerdict.SENT) resetPause() else pause()
            status = if (upload.verdict == DawarichVerdict.SENT) {
                status.copy(lastSentMillis = clock.wall())
            } else {
                status.copy(
                    lastErrorMillis = clock.wall(),
                    lastError = upload.message,
                    // An answer about an account that has been replaced says nothing of the new one.
                    keyRefused = upload.verdict == DawarichVerdict.KEY_REFUSED && settings().sameAccount(used),
                )
            }
            status
        }
        onStatus(changed)
    }

    /** The address or the key was saved: whatever was wrong with the last is forgotten. */
    fun accountSaved() {
        val changed = synchronized(state) {
            resetPause()
            status = status.copy(lastErrorMillis = 0, lastError = "", keyRefused = false)
            status
        }
        onStatus(changed)
    }

    /** A new drive tries at once, however the last one ended. */
    fun driveStarted() = synchronized(state) { resetPause() }

    private fun resetPause() {
        failuresInARow = 0
        retryAtMillis = Long.MIN_VALUE
    }

    private fun pause() {
        failuresInARow++
        retryAtMillis = clock.elapsed() + pauseMillis(failuresInARow)
    }

    companion object {
        /** About 25 KB a request; a refused batch also loses no more than this. */
        const val BATCH_SIZE = 100
        private const val FIRST_PAUSE_MILLIS = 15_000L
        private const val LONGEST_PAUSE_MILLIS = 5 * 60_000L

        /** 15 s, doubling with each failure in a row, to 5 minutes. */
        fun pauseMillis(failuresInARow: Int): Long =
            (FIRST_PAUSE_MILLIS shl (failuresInARow - 1).coerceIn(0, 10)).coerceAtMost(LONGEST_PAUSE_MILLIS)
    }
}

/** The time: [wall] for what is stored and shown, [elapsed] for waits, which a clock change must not stretch. */
interface DawarichClock {
    fun wall(): Long
    fun elapsed(): Long
}
