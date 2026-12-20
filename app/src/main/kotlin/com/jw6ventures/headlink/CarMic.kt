package com.jw6ventures.headlink

import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/*
 * Voice input's microphone: the head unit's own, carried on the projection link's
 * `av_input` channel (spec §2.1 and §5.2 as amended), the way Android Auto listens. The
 * audio arrives as bytes from the native session, never through Android's audio stack, so
 * it needs no Microphone permission and Android's background-capture rules cannot silence
 * it. The phone's own microphone is never used: with no projection, or a head unit that
 * offers no microphone or sends nothing, capture fails with a reason and returns no audio.
 *
 * One push-to-talk press gives one [VoiceClip]: 16 kHz mono 16-bit signed PCM, held in
 * memory only, at most 30 s, which the speech engine takes as it is. Nothing here writes
 * audio anywhere, and the report keeps counts, durations, levels and outcomes only.
 *
 * Everything below the session glue ([CarMic]) is pure Kotlin and host-tested
 * (MicCaptureTest), as is [MicLabClip], a debug build's stand-in for the car's microphone
 * in the emulator lab.
 */

/** One utterance as captured: 16 kHz mono 16-bit signed PCM, in memory only. */
class VoiceClip(val samples: ShortArray, val sampleRate: Int = MicRules.SAMPLE_RATE) {
    val durationMs: Long get() = samples.size * 1000L / sampleRate
}

/** Why listening ended with audio worth transcribing (or, for [NO_SPEECH], with none). */
enum class MicEnd {
    /** Speech, then enough silence to call the utterance over. */
    UTTERANCE_END,

    /** The caller ended it ([CarMic.Capture.finish]): a button released or tapped again. */
    FINISHED,

    /** The 30 s cap, the speech engine's own limit. */
    MAX_LENGTH,

    /** No speech before the no-speech timeout. The clip is empty. */
    NO_SPEECH,
}

/** Why listening could not start or stopped without a clip. Each is said to the operator. */
enum class MicFailure {
    /** A call is ringing or connected; the head unit's microphone belongs to it. */
    IN_CALL,

    /** No projection is running, or the head unit offers no microphone or refused it. */
    NO_CAR_MIC,

    /** The head unit was asked for its microphone and sent no audio. */
    NO_AUDIO,

    /** The head unit's audio stopped, or the projection ended, while listening. What was heard is discarded. */
    LOST,

    /** Another capture is already running. */
    BUSY,

    /** The operator cancelled. */
    CANCELLED,
}

sealed class MicResult {
    data class Heard(val clip: VoiceClip, val end: MicEnd, val stats: MicStats) : MicResult()
    data class Failed(val failure: MicFailure, val stats: MicStats?) : MicResult()
}

/**
 * Numbers about one capture, for the report and the Diagnostics test. Levels are dBFS of
 * 20 ms frames. No audio or transcript.
 */
data class MicStats(
    /** From the press to the head unit's first audio; 0 for a lab clip. */
    val openMs: Long,
    /** Audio kept, in ms. */
    val heardMs: Long,
    /** Frames judged speech. */
    val speechMs: Long,
    /** From the first audio to the first frame that was not digital silence; -1 if none was. */
    val firstSoundMs: Long,
    val peakDbfs: Double,
    val noiseDbfs: Double,
)

object MicRules {
    const val SAMPLE_RATE = 16_000

    /** 20 ms frames: the unit the end-of-speech logic counts in. */
    const val FRAME_SAMPLES = SAMPLE_RATE / 50
    const val FRAME_MS = 20L

    /** The speech engine refuses more than 30 s (480 000 samples), so capture stops there. */
    const val MAX_SAMPLES = SAMPLE_RATE * 30

    /** The head unit sent nothing at all this long after the press: it is not going to. */
    const val FIRST_AUDIO_MS = 3_000L

    /** Its audio stopped for this long while listening: treat the microphone as lost. */
    const val STALL_MS = 1_000L

    /**
     * Converts [bytes] bytes of the head unit's little-endian 16-bit PCM at [sampleRate]
     * and [channels] into 16 kHz mono at [out]`[at]`, averaging channels and each run of
     * `sampleRate / 16000` frames. Only whole runs are converted; returns how many input
     * bytes were used and how many samples were written, so a caller carries the rest
     * over to the next read. Stops when [out] is full.
     */
    fun toSpeech(pcm: ByteArray, bytes: Int, sampleRate: Int, channels: Int, out: ShortArray, at: Int): Pair<Int, Int> {
        val step = sampleRate / SAMPLE_RATE
        val runBytes = 2 * channels * step
        val runs = minOf(bytes / runBytes, out.size - at)
        for (r in 0 until runs) {
            var sum = 0
            val base = r * runBytes
            for (i in 0 until step * channels) {
                val o = base + 2 * i
                sum += (pcm[o].toInt() and 0xff) or (pcm[o + 1].toInt() shl 8)
            }
            out[at + r] = (sum / (step * channels)).toShort()
        }
        return runs * runBytes to runs
    }

    /** Whether [toSpeech] can read this format: 16-bit, a whole multiple of 16 kHz, mono or stereo. */
    fun usable(sampleRate: Int, bitDepth: Int, channels: Int): Boolean =
        bitDepth == 16 && sampleRate >= SAMPLE_RATE && sampleRate % SAMPLE_RATE == 0 && channels in 1..2

    /** Root-mean-square level of [count] samples from [offset], in dBFS; -120 for digital silence. */
    fun dbfs(samples: ShortArray, offset: Int = 0, count: Int = samples.size - offset): Double {
        if (count <= 0) return SILENCE_DB
        var sum = 0.0
        for (i in offset until offset + count) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        val rms = sqrt(sum / count) / 32768.0
        return if (rms <= 0.0) SILENCE_DB else max(SILENCE_DB, 20.0 * log10(rms))
    }

    /** Peak absolute sample of a frame, in dBFS. */
    fun peakDbfs(samples: ShortArray, offset: Int, count: Int): Double {
        var peak = 0
        for (i in offset until offset + count) {
            val v = samples[i].toInt()
            val a = if (v < 0) -v else v
            if (a > peak) peak = a
        }
        return if (peak == 0) SILENCE_DB else max(SILENCE_DB, 20.0 * log10(peak / 32768.0))
    }

    const val SILENCE_DB = -120.0
}

/** End-of-speech tuning. The defaults are a first guess; the car will say whether they hold. */
data class UtteranceTuning(
    /** Speech is this far above the running noise floor. */
    val speechAboveNoiseDb: Double = 10.0,
    /** And at least this loud, so a silent cabin's hiss never counts. */
    val speechFloorDb: Double = -50.0,
    /** Frames in a row above the threshold before speech is said to have started. */
    val startFrames: Int = 3,
    /** Quiet after speech that ends the utterance. */
    val endSilenceMs: Long = 900,
    /** No speech by then: stop with [MicEnd.NO_SPEECH]. */
    val noSpeechMs: Long = 6_000,
)

/**
 * Decides, frame by frame, when an utterance has ended. Pure: fed 20 ms frame levels in
 * dBFS, it takes the noise floor from the quietest of the first [CALIBRATION_FRAMES]
 * (the microphone has opened and the driver has not started yet), then follows it: quickly
 * down, steadily up through quiet frames so changing road noise settles it, and at most
 * [RISE_DB_PER_LOUD_FRAME] through loud ones, so a long sentence never becomes the floor.
 * Speech is a run of frames over the floor; quiet after speech ends the utterance.
 */
class UtteranceDetector(private val tuning: UtteranceTuning = UtteranceTuning()) {
    var noiseDb: Double = Double.NaN
        private set
    var speechFrames: Int = 0
        private set
    var started: Boolean = false
        private set
    private var frames = 0
    private var run = 0
    private var quietMs = 0L

    /** Feeds one frame's level; returns the end, or null to keep listening. */
    fun feed(levelDb: Double): MicEnd? {
        frames++
        if (frames <= CALIBRATION_FRAMES) {
            noiseDb = if (noiseDb.isNaN()) levelDb else minOf(noiseDb, levelDb)
            return null
        }
        val threshold = max(noiseDb + tuning.speechAboveNoiseDb, tuning.speechFloorDb)
        val loud = levelDb >= threshold
        noiseDb = when {
            levelDb < noiseDb -> noiseDb + (levelDb - noiseDb) * 0.5
            loud -> noiseDb + minOf(RISE_DB_PER_LOUD_FRAME, levelDb - noiseDb)
            else -> noiseDb + (levelDb - noiseDb) * 0.05
        }
        if (loud) {
            run++
            quietMs = 0
            if (started) speechFrames++
            if (!started && run >= tuning.startFrames) {
                started = true
                speechFrames += run
            }
        } else {
            run = 0
            if (started) quietMs += MicRules.FRAME_MS
        }
        if (started && quietMs >= tuning.endSilenceMs) return MicEnd.UTTERANCE_END
        if (!started && frames * MicRules.FRAME_MS >= tuning.noSpeechMs) return MicEnd.NO_SPEECH
        return null
    }

    companion object {
        /** 100 ms: long enough to hear the cabin, short enough to miss nothing said. */
        const val CALIBRATION_FRAMES = 5

        /** 1 dB a second while loud. */
        const val RISE_DB_PER_LOUD_FRAME = 0.02
    }
}

/**
 * Turns 16 kHz mono samples, as they arrive, into an utterance: frame levels through an
 * [UtteranceDetector], the loudest frame, the first sound, and where listening ended.
 * Pure, so the car's audio and a lab clip go through exactly the same steps.
 */
class UtteranceCapture(tuning: UtteranceTuning) {
    private val detector = UtteranceDetector(tuning)
    val samples = ShortArray(MicRules.MAX_SAMPLES)
    var count = 0
        private set
    private var framed = 0
    private var peak = MicRules.SILENCE_DB
    private var firstSound = -1L
    var end: MicEnd? = null
        private set

    /** Room left in [samples] from [count]. */
    val room: Int get() = MicRules.MAX_SAMPLES - count

    /** [added] samples were written at [count]; feeds every whole 20 ms frame now complete. */
    fun added(added: Int) {
        count += added
        while (end == null && count - framed >= MicRules.FRAME_SAMPLES) {
            val level = MicRules.dbfs(samples, framed, MicRules.FRAME_SAMPLES)
            peak = max(peak, MicRules.peakDbfs(samples, framed, MicRules.FRAME_SAMPLES))
            if (firstSound < 0 && level > MicRules.SILENCE_DB) firstSound = framed * 1000L / MicRules.SAMPLE_RATE
            framed += MicRules.FRAME_SAMPLES
            end = detector.feed(level)
        }
        if (end == null && count >= MicRules.MAX_SAMPLES) end = MicEnd.MAX_LENGTH
    }

    /** The result, ended by [end] or by [stopped] when the caller stopped first. */
    fun result(stopped: MicEnd, openMs: Long): MicResult.Heard {
        val ended = end ?: stopped
        val clip = VoiceClip(samples.copyOf(if (ended == MicEnd.NO_SPEECH) 0 else framed))
        return MicResult.Heard(
            clip,
            ended,
            MicStats(
                openMs = openMs,
                heardMs = clip.durationMs,
                speechMs = detector.speechFrames * MicRules.FRAME_MS,
                firstSoundMs = firstSound,
                peakDbfs = peak,
                noiseDbfs = if (detector.noiseDb.isNaN()) MicRules.SILENCE_DB else detector.noiseDb,
            ),
        )
    }
}

/**
 * Counts for the report's `[voice_mic]` section: how many captures, each outcome, and the
 * slowest first audio. Never audio or text.
 */
class MicTally {
    private val outcomes = sortedMapOf<String, Int>()
    var captures = 0
        private set
    var lastOpenMs = -1L
        private set
    var maxOpenMs = -1L
        private set
    var heardMs = 0L
        private set
    var labClips = 0
        private set

    /** Counts [result]; [labClip] when it came from a debug build's lab clip ([MicLabClip]). */
    @JvmOverloads
    @Synchronized
    fun record(result: MicResult, labClip: Boolean = false) {
        captures++
        if (labClip) labClips++
        val stats = when (result) {
            is MicResult.Heard -> {
                bump(result.end.name.lowercase())
                heardMs += result.clip.durationMs
                result.stats
            }
            is MicResult.Failed -> {
                bump(result.failure.name.lowercase())
                result.stats
            }
        }
        if (stats != null && !labClip) {
            lastOpenMs = stats.openMs
            maxOpenMs = max(maxOpenMs, stats.openMs)
        }
    }

    private fun bump(key: String) {
        outcomes[key] = (outcomes[key] ?: 0) + 1
    }

    @Synchronized
    fun report(): String = buildString {
        appendLine("mic_captures=$captures")
        appendLine("mic_outcomes=${outcomes.entries.joinToString(",") { "${it.key}:${it.value}" }.ifEmpty { "-" }}")
        appendLine("mic_open_ms_last=${if (lastOpenMs < 0) "-" else lastOpenMs}")
        appendLine("mic_open_ms_max=${if (maxOpenMs < 0) "-" else maxOpenMs}")
        appendLine("mic_heard_ms_total=$heardMs")
        appendLine("mic_lab_clips=$labClips")
    }
}

/**
 * The emulator lab's microphone (debug builds only): a recorded clip played through the
 * same end-of-speech logic as the car's microphone, so the lab can speak to the assistant
 * where there is no car. [CarMic] takes the clip from `files/lab-voice/` and paces it
 * in real time; this part is pure and host-tested (MicCaptureTest).
 */
object MicLabClip {
    /** The queue directory under the app's files directory; the first `*.pcm` by name plays next. */
    const val DIR = "lab-voice"

    /** A clip file's samples: raw signed 16-bit little-endian, mono, 16 kHz. An odd last byte is dropped. */
    fun samples(pcm: ByteArray): ShortArray {
        val out = ShortArray(pcm.size / 2)
        for (i in out.indices) {
            out[i] = ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
        }
        return out
    }

    /**
     * Feeds [samples] 20 ms frame by frame through an [UtteranceCapture], as capture feeds
     * the car's audio, and stops where it ends the utterance, at the 30 s cap, or at the
     * clip's end ([MicEnd.FINISHED]). [next] is called before each frame with its index,
     * to pace it; returning false stops there, as a released button does
     * ([MicEnd.FINISHED]). The clip is cut where listening stopped, and empty for
     * [MicEnd.NO_SPEECH]; the stats have a 0 ms open.
     */
    fun play(samples: ShortArray, tuning: UtteranceTuning, next: (frame: Int) -> Boolean): MicResult.Heard {
        val capture = UtteranceCapture(tuning)
        var at = 0
        var frame = 0
        while (capture.end == null && at < samples.size && next(frame)) {
            val n = minOf(MicRules.FRAME_SAMPLES, samples.size - at, capture.room)
            samples.copyInto(capture.samples, capture.count, at, at + n)
            at += n
            frame++
            capture.added(n)
        }
        return capture.result(MicEnd.FINISHED, 0)
    }
}

/**
 * The car's microphone, one capture at a time, held from before it opens until its caller
 * is done with it: the voice assistant's listen reserves it before its focus and start
 * tone and gives it back after its stop tone, so the microphone test in Settings, whether
 * already recording or started meanwhile, never hears a tone, and whichever comes second
 * finds it [MicFailure.BUSY]. A capture given back while its microphone is still open
 * keeps it until that has closed. Pure, so the host test can race the two.
 */
class MicSlot {
    private var holder: Any? = null
    private var capturing = false
    private var given = false

    /** Reserves it for [owner]: false when another holds it. */
    @Synchronized
    fun reserve(owner: Any): Boolean {
        if (holder != null) return false
        holder = owner
        capturing = false
        given = false
        return true
    }

    /** [owner]'s capture opens the microphone: false when it no longer holds it (given back first). */
    @Synchronized
    fun open(owner: Any): Boolean {
        if (holder !== owner) return false
        capturing = true
        return true
    }

    /** [owner]'s capture has closed the microphone: free if it was given back meanwhile. */
    @Synchronized
    fun closed(owner: Any) {
        if (holder !== owner) return
        capturing = false
        if (given) holder = null
    }

    /** [owner] is done with it: free now, or once its capture has closed the microphone. Safe twice. */
    @Synchronized
    fun release(owner: Any) {
        if (holder !== owner) return
        given = true
        if (!capturing) holder = null
    }
}

/**
 * The session side: asks the native session for the head unit's microphone, reads its PCM,
 * converts it to 16 kHz mono, stops at the end of the utterance, and always releases the
 * microphone so the head unit closes its voice session.
 *
 * [ready] and [gone] follow the session's `MicReady` and `MicGone` events, so whether a
 * microphone exists is known before anyone presses. A debug build with a clip queued in
 * `files/lab-voice/` plays it instead ([MicLabClip]); with none queued, capture goes the
 * real way.
 */
object CarMic {
    val tally = MicTally()

    /** The running projection's microphone: its session handle and format. */
    private data class Source(val handle: Long, val sampleRate: Int, val channels: Int)

    @Volatile
    private var source: Source? = null

    private val slot = MicSlot()

    /** The session's `MicReady` event: the head unit's microphone is set up. */
    fun ready(handle: Long, fields: Map<String, String>) {
        val rate = fields["sample_rate"]?.toIntOrNull() ?: return
        val depth = fields["bit_depth"]?.toIntOrNull() ?: return
        val channels = fields["channels"]?.toIntOrNull() ?: return
        if (!MicRules.usable(rate, depth, channels)) return
        source = Source(handle, rate, channels)
    }

    /** The session's `MicGone` event, or the session ending: no microphone until the next one. */
    fun gone(handle: Long) {
        if (source?.handle == handle) source = null
    }

    /** Whether the running projection offers a microphone. Cheap; for a status line. */
    fun available(): Boolean = source != null

    /**
     * A capture: reserved ([reserve]), then started ([start]). [finish] keeps what was heard;
     * [cancel] drops it and gives the microphone back; [release] gives it back once the
     * caller is done with it. Each is safe twice.
     */
    class Capture internal constructor() {
        @Volatile internal var finishing = false

        @Volatile internal var cancelled = false

        fun finish() {
            finishing = true
        }

        fun cancel() {
            cancelled = true
            release()
        }

        fun release() {
            slot.release(this)
        }
    }

    /**
     * Reserves the microphone for a capture, before anything that must not be heard by
     * another (the assistant's focus and start tone); null when one holds it already
     * ([MicFailure.BUSY]). The caller gives it back with [Capture.release] or [Capture.cancel].
     */
    fun reserve(): Capture? = Capture().takeIf { slot.reserve(it) }

    /**
     * Starts listening with [capture], from [reserve], on its own thread and calls
     * [onResult] once, on the main thread; a capture given back first never opens and ends
     * [MicFailure.CANCELLED]. The microphone stays reserved after the result until the
     * caller releases it, so the assistant holds it through its stop tone.
     * [onListening] is called once, on the main thread, when the head unit's audio first
     * arrives, so a screen can switch from "getting ready" to "listening".
     * [holdFocus] false when the caller already holds the audio focus for the capture
     * (the voice assistant's [ListenTones]): a second grant would take it from the caller.
     */
    fun start(
        context: Context,
        capture: Capture,
        tuning: UtteranceTuning = UtteranceTuning(),
        holdFocus: Boolean = true,
        onListening: () -> Unit = {},
        onResult: (MicResult) -> Unit,
    ) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        if (!slot.open(capture)) {
            val cancelled = MicResult.Failed(MicFailure.CANCELLED, null)
            main.post { onResult(cancelled) }
            return
        }
        Thread({
            var labClip = false
            val result = try {
                val clip = takeLabClip(app)
                if (clip != null) {
                    labClip = true
                    SessionController.note("voice mic: lab clip")
                    playLabClip(clip, capture, tuning) { main.post { onListening() } }
                } else {
                    run(app, capture, tuning, holdFocus) { main.post { onListening() } }
                }
            } finally {
                slot.closed(capture)
            }
            tally.record(result, labClip)
            SessionController.note("voice mic: ${describe(result)}")
            main.post { onResult(result) }
        }, "voice-mic").start()
    }

    /**
     * Debug builds only: the first `*.pcm` by name in `files/lab-voice/`, read and deleted,
     * or null when none is queued (or it cannot be read), so capture goes the real way.
     */
    private fun takeLabClip(context: Context): ShortArray? {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        val file = File(context.filesDir, MicLabClip.DIR)
            .listFiles { f -> f.isFile && f.name.endsWith(".pcm") }
            ?.minByOrNull { it.name }
            ?: return null
        return try {
            val bytes = file.readBytes()
            file.delete()
            MicLabClip.samples(bytes)
        } catch (e: IOException) {
            null
        }
    }

    /** Plays a lab clip in real time, one 20 ms frame at a time, honouring finish and cancel. */
    private fun playLabClip(samples: ShortArray, capture: Capture, tuning: UtteranceTuning, listening: () -> Unit): MicResult {
        listening()
        val started = SystemClock.elapsedRealtime()
        return try {
            val heard = MicLabClip.play(samples, tuning) { frame ->
                // A frame is there once its 20 ms have passed, as from a microphone.
                val wait = started + (frame + 1) * MicRules.FRAME_MS - SystemClock.elapsedRealtime()
                if (wait > 0) Thread.sleep(wait)
                !capture.cancelled && !capture.finishing
            }
            if (capture.cancelled) MicResult.Failed(MicFailure.CANCELLED, null) else heard
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            MicResult.Failed(MicFailure.CANCELLED, null)
        }
    }

    /** One line for the event log: the outcome and numbers, nothing heard. */
    fun describe(result: MicResult): String = when (result) {
        is MicResult.Heard -> with(result.stats) {
            "${result.end.name.lowercase()} heard=${heardMs}ms speech=${speechMs}ms open=${openMs}ms " +
                "first_sound=${firstSoundMs}ms peak=${peakDbfs.toInt()}dBFS noise=${noiseDbfs.toInt()}dBFS"
        }
        is MicResult.Failed -> result.failure.name.lowercase() +
            (result.stats?.let { " open=${it.openMs}ms" } ?: "")
    }

    /**
     * With [holdFocus], holds transient exclusive audio focus while listening, so music
     * pauses and nothing the phone plays talks over the driver into the car's microphone.
     * The request has its own listener, so Android keeps it apart from the assistant's
     * listen ([ListenTones]): giving either back never gives back the other. Refused focus
     * is noted and listening goes on: the driver asked to be heard.
     */
    private fun run(context: Context, capture: Capture, tuning: UtteranceTuning, holdFocus: Boolean, listening: () -> Unit): MicResult {
        val audio = context.getSystemService(AudioManager::class.java)
        if (inCall(audio)) return MicResult.Failed(MicFailure.IN_CALL, null)
        val src = source ?: return MicResult.Failed(MicFailure.NO_CAR_MIC, null)
        val pressed = SystemClock.elapsedRealtime()
        if (NativeBridge.micOpen(src.handle, true) != 0) return MicResult.Failed(MicFailure.NO_CAR_MIC, null)
        val focus = if (holdFocus) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener { change ->
                    if (change < 0) SessionController.note("voice mic: focus lost")
                }
                .build()
                .takeIf { audio?.requestAudioFocus(it) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
                .also { if (it == null) SessionController.note("voice mic: focus refused") }
        } else {
            null
        }
        try {
            val utterance = UtteranceCapture(tuning)
            val pcm = ByteArray(READ_BYTES)
            var held = 0
            var openMs = -1L
            var lastAudio = pressed
            while (true) {
                if (capture.cancelled) return MicResult.Failed(MicFailure.CANCELLED, null)
                if (capture.finishing) return utterance.result(MicEnd.FINISHED, openMs.coerceAtLeast(0))
                val read = NativeBridge.micRead(src.handle, pcm, held, READ_BYTES - held, READ_WAIT_MS)
                val now = SystemClock.elapsedRealtime()
                when {
                    read < 0 -> return MicResult.Failed(MicFailure.LOST, stats(openMs))
                    read == 0 -> {
                        if (openMs < 0 && now - pressed >= MicRules.FIRST_AUDIO_MS) {
                            return MicResult.Failed(MicFailure.NO_AUDIO, null)
                        }
                        if (openMs >= 0 && now - lastAudio >= MicRules.STALL_MS) {
                            return MicResult.Failed(MicFailure.LOST, stats(openMs))
                        }
                        continue
                    }
                }
                lastAudio = now
                if (openMs < 0) {
                    openMs = now - pressed
                    listening()
                }
                held += read
                val (used, written) = MicRules.toSpeech(pcm, held, src.sampleRate, src.channels, utterance.samples, utterance.count)
                pcm.copyInto(pcm, 0, used, held)
                held -= used
                utterance.added(written)
                if (utterance.end != null) return utterance.result(MicEnd.FINISHED, openMs)
            }
        } finally {
            NativeBridge.micOpen(src.handle, false)
            focus?.let { audio?.abandonAudioFocusRequest(it) }
        }
    }

    /**
     * A call, a ringing phone, or another app's voice call holds the head unit's microphone,
     * as Speaker judges it: [CallControl]'s phase while Call controls is on, and the audio
     * mode, which needs no permission, whether it is or not.
     */
    internal fun inCall(audio: AudioManager?): Boolean {
        val phase = CallControl.state.phase
        if (phase != CallPhase.NONE && phase != CallPhase.ENDED) return true
        return when (audio?.mode) {
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING -> true
            else -> false
        }
    }

    private fun stats(openMs: Long) = MicStats(
        openMs = openMs.coerceAtLeast(0),
        heardMs = 0,
        speechMs = 0,
        firstSoundMs = -1,
        peakDbfs = MicRules.SILENCE_DB,
        noiseDbfs = MicRules.SILENCE_DB,
    )

    /** 100 ms of 48 kHz stereo, the largest format accepted; a read is never larger. */
    private const val READ_BYTES = 19_200
    private const val READ_WAIT_MS = 100
}
