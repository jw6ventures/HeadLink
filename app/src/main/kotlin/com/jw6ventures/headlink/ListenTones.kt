package com.jw6ventures.headlink

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The two listening tones: rising when the microphone opens, falling when it closes. */
enum class ListenTone(val key: String) { START("start"), STOP("stop") }

/**
 * What each listening tone is, as samples, and how long the assistant waits on it
 * (docs/audio-and-speech.md, "Listening tones"). Pure, so the host test can check it.
 */
object ListenToneRules {
    const val SAMPLE_RATE = 48_000

    /** Silence first, so a Bluetooth link waking from idle does not clip the tone. Speaker's own figure. */
    const val LEAD_IN_MS = SpeechQueue.LEAD_IN_MS

    const val NOTE_MS = 90L
    const val GAP_MS = 30L

    /** Each note fades in and out over this, so it starts and ends without a click. */
    const val FADE_MS = 8L

    /**
     * After the start tone, before the microphone opens: Bluetooth's own delay, so the
     * car's microphone does not hear the tone as speech. A first guess, untuned on the truck.
     */
    const val ECHO_MS = 250L

    /** Peak level, as a fraction of full scale. */
    const val AMPLITUDE = 0.3

    const val LOW_HZ = 660.0
    const val HIGH_HZ = 990.0

    /** The two notes in order: low then high to start, high then low to stop. */
    fun notes(tone: ListenTone): List<Double> = when (tone) {
        ListenTone.START -> listOf(LOW_HZ, HIGH_HZ)
        ListenTone.STOP -> listOf(HIGH_HZ, LOW_HZ)
    }

    /** How long the clip plays, lead-in included. */
    const val PLAY_MS: Long = LEAD_IN_MS + 2 * NOTE_MS + GAP_MS

    /**
     * How long after the tone has played out (its last frame reached the output, not a
     * time since play() was called) the assistant goes on: the microphone after start, the
     * answer after stop.
     */
    fun afterMs(tone: ListenTone): Long = when (tone) {
        ListenTone.START -> ECHO_MS
        ListenTone.STOP -> 0L
    }

    /**
     * The most a tone may take to report itself played out, from play(): past this it is
     * taken as played (or never heard) and the assistant goes on, so a playback head that
     * never reaches the end cannot hold listening up.
     */
    const val PLAYED_LIMIT_MS: Long = PLAY_MS + 1_000L

    /** 16-bit mono PCM at [SAMPLE_RATE]: the lead-in, the first note, a gap, the second note. */
    fun pcm(tone: ListenTone): ShortArray {
        val (first, second) = notes(tone)
        val out = ShortArray(frames(PLAY_MS))
        val firstAt = frames(LEAD_IN_MS)
        note(out, firstAt, first)
        note(out, firstAt + frames(NOTE_MS + GAP_MS), second)
        return out
    }

    private fun note(out: ShortArray, from: Int, hz: Double) {
        val length = frames(NOTE_MS)
        val fade = frames(FADE_MS)
        val peak = AMPLITUDE * Short.MAX_VALUE
        for (i in 0 until length) {
            val envelope = min(1.0, min(i, length - 1 - i).toDouble() / fade)
            out[from + i] = (peak * envelope * sin(2 * PI * hz * i / SAMPLE_RATE)).roundToInt().toShort()
        }
    }

    private fun frames(ms: Long): Int = (SAMPLE_RATE * ms / 1000).toInt()
}

/**
 * When the assistant's microphone may open, once the start tone has played: never while a
 * turn prompt is being said (the car's microphone would hear it), unless the listen's
 * [deadlineMs] for waiting on prompts has passed, and never after a press or Done asked to
 * stop before it opened. One per listen. Pure, so the host test can play it out.
 */
class MicOpening(private val deadlineMs: Long) {
    enum class Step { OPEN, WAIT, NEVER }

    private var opened = false
    private var stopped = false

    /**
     * Asked when the start tone is over and again after each [Step.WAIT]: open the
     * microphone now, ask again shortly, or never (it is open already, or was stopped).
     */
    fun next(nowMs: Long, guidanceSpeaking: Boolean): Step = when {
        opened || stopped -> Step.NEVER
        guidanceSpeaking && nowMs < deadlineMs -> Step.WAIT
        else -> {
            opened = true
            Step.OPEN
        }
    }

    /**
     * A press or Done: true when the microphone had not opened and now never will, so
     * nothing was heard; false when it is already open (the capture is to be finished) or
     * this listen was stopped already.
     */
    fun stop(): Boolean {
        if (opened || stopped) return false
        stopped = true
        return true
    }
}

/**
 * The order of a listen's steps around [Parts], the microphone, tones and panel: the car's
 * microphone is reserved before the listen's focus and start tone, so a capture already
 * running (the microphone test in Settings) fails the listen as busy without a sound, and
 * is held until the stop tone has played, so no capture starts under it. As the microphone
 * closes, or a stop means it never opens, the panel leaves "Listening…" at once rather than
 * after the stop tone. Pure, so the host test can play it out with a tone that ends late.
 */
class ListenOrder(private val parts: Parts) {
    /** What a listen acts on. Main thread. */
    interface Parts {
        /** Reserves the car's microphone for the listen: false when a capture holds it. */
        fun reserveMic(): Boolean

        /** Gives the reservation back. */
        fun releaseMic()

        /** Takes the listen's focus and plays the start tone; [then] once it has been heard. */
        fun startTone(then: () -> Unit)

        /** Plays the stop tone and gives the focus back; [then] once it has been heard. */
        fun stopTone(then: () -> Unit)

        /** The conversation panel's status line. */
        fun showStatus(text: String)
    }

    /**
     * Begins a listen: the microphone, "Getting ready…", then the start tone and
     * [toneHeard]. False, with no focus, tone or status, when the microphone is busy.
     */
    fun start(toneHeard: () -> Unit): Boolean {
        if (!parts.reserveMic()) return false
        parts.showStatus(VoiceSay.LISTENING_READY)
        parts.startTone(toneHeard)
        return true
    }

    /** The microphone closed, or will never open: "One moment…", the stop tone, then the microphone back and [heard]. */
    fun closed(heard: () -> Unit) {
        parts.showStatus(VoiceSay.WORKING)
        parts.stopTone {
            parts.releaseMic()
            heard()
        }
    }
}

/**
 * Whether the listen holds its audio focus now, as Android tells its request: held once
 * [granted], given up by any loss, for good (`AUDIOFOCUS_LOSS`) or for a while
 * (`AUDIOFOCUS_LOSS_TRANSIENT`, `_CAN_DUCK`: another app, or a turn prompt), and held
 * again by a gain after a transient loss. A tone plays only while it is [held]. One per
 * listen. Pure, so the host test can play it out.
 */
class ListenFocus {
    var held = false
        private set

    /** The listen's request was granted. */
    fun granted() {
        held = true
    }

    /**
     * Android's focus [change] for the request (an `AUDIOFOCUS_` value: gains are positive,
     * losses negative). True when it takes away focus held until now, so a tone playing
     * must end at once.
     */
    fun changed(change: Int): Boolean {
        val was = held
        held = change > 0
        return was && !held
    }
}

/**
 * Plays the listening tones, so the driver hears when the voice assistant starts and stops
 * listening without looking at the screen. The same truck-only rule as [Speaker]: only to an
 * A2DP output, never the phone's speaker, and not during a call or over a turn prompt.
 *
 * It also owns the listen's audio focus, the only focus held from before the start tone
 * to the end of the stop tone: the capture between them asks for none of its own
 * ([CarMic.start]'s `holdFocus`), since a second grant would take it from the listen and
 * hand it back only as the stop tone was due. The request has its own listener, so Android
 * keeps it apart from the app's other grants and says when it is lost and regained
 * ([ListenFocus]). Main thread only.
 */
object ListenTones {
    private val main = Handler(Looper.getMainLooper())
    private var audio: AudioManager? = null
    private var focus: AudioFocusRequest? = null

    /** Whether [focus] is held now; null with no grant. */
    private var focusState: ListenFocus? = null
    private var track: AudioTrack? = null

    /** The timer of the tone playing: its [ListenToneRules.PLAYED_LIMIT_MS] bound, then the wait after it. */
    private var pending: Runnable? = null

    /** Ends the tone playing as though played out, for a focus loss; null with none playing. */
    private var endTone: (() -> Unit)? = null
    private val clips = HashMap<ListenTone, ShortArray>()

    /** The guidance stream, the one turn prompts and the assistant's voice use, so all share one volume. */
    private val toneAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** The listen's focus is the assistant's: the capture is what it is held for. */
    private val focusAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /**
     * Takes the listen's focus, plays the start tone and calls [then] once it has been
     * heard; at once when it cannot be played. The focus is held until [stop]'s tone has
     * played, or [cancel].
     */
    fun start(context: Context, then: () -> Unit) {
        cancel()
        val manager = context.applicationContext.getSystemService(AudioManager::class.java)
        audio = manager
        takeFocus(manager)
        play(ListenTone.START, then)
    }

    /** Plays the stop tone, gives focus back once it has been heard, then calls [then]. */
    fun stop(then: () -> Unit) {
        stopTrack()
        play(ListenTone.STOP) {
            abandonFocus()
            then()
        }
    }

    /** Silences any tone, gives focus back and drops the waiting callback; it is never called. */
    fun cancel() {
        stopTrack()
        abandonFocus()
    }

    /**
     * Transient exclusive focus for the whole listen, so music neither masks the start tone,
     * plays into the car's microphone, nor returns before the stop tone. Lost meanwhile (a
     * turn prompt, a call, another app), a tone playing ends and none plays until it is
     * regained, as it is when a turn prompt is done. Refused (a call, or another app holding
     * it exclusively), nothing is held and both tones are skipped; listening goes on, as it
     * did before there were tones.
     */
    private fun takeFocus(manager: AudioManager?) {
        val state = ListenFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(focusAttributes)
            .setOnAudioFocusChangeListener({ change -> focusChanged(state, change) }, main)
            .build()
        if (manager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            state.granted()
            focus = request
            focusState = state
        } else {
            SessionController.note("voice focus refused")
        }
    }

    /** A focus change for the listen whose focus is [state]; an earlier listen's is ignored. */
    private fun focusChanged(state: ListenFocus, change: Int) {
        if (state !== focusState || !state.changed(change)) return
        SessionController.note("voice focus lost")
        endTone?.invoke()
    }

    /**
     * Whether a tone may play now, and where: the A2DP output, a lab stand-in for one, or
     * null when the listen does not hold focus now, a call holds the car's audio, a turn
     * prompt is being said, or there is no A2DP output.
     */
    private fun gate(manager: AudioManager?): Output? {
        if (focusState?.held != true || CarMic.inCall(manager) || Speaker.speakingGuidance) return null
        val a2dp = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        return when {
            a2dp != null -> Output(a2dp)
            Speaker.labBluetooth -> Output(null)
            else -> null
        }
    }

    /** Where a tone plays: [device], to which it is held, or null for the lab's stand-in, where it plays anywhere. */
    private class Output(val device: AudioDeviceInfo?)

    /**
     * Plays [tone] and calls [then] [ListenToneRules.afterMs] after it is over: its last
     * frame reached (the playback marker), cut short because it was routed off Bluetooth
     * or the listen lost focus, or [ListenToneRules.PLAYED_LIMIT_MS] after play() with
     * neither. Silent until the platform reports it actually routed to the A2DP output.
     */
    private fun play(tone: ListenTone, then: () -> Unit) {
        val output = gate(audio)
        if (output == null) {
            SessionController.note("voice tone ${tone.key} skipped")
            then()
            return
        }
        val pcm = clips.getOrPut(tone) { ListenToneRules.pcm(tone) }
        val playing = prepare(pcm, output)
        if (playing == null) {
            SessionController.note("voice tone ${tone.key} failed")
            then()
            return
        }
        track = playing
        val heard = Runnable {
            pending = null
            then()
        }
        val over = {
            if (track === playing) {
                stopTrack()
                pending = heard
                main.postDelayed(heard, ListenToneRules.afterMs(tone))
            }
        }
        endTone = over
        // The bound first: anything below may end the tone at once.
        val bound = Runnable { over() }
        pending = bound
        main.postDelayed(bound, ListenToneRules.PLAYED_LIMIT_MS)
        playing.setPlaybackPositionUpdateListener(
            object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) = over()

                override fun onPeriodicNotification(track: AudioTrack) = Unit
            },
            main,
        )
        playing.setNotificationMarkerPosition(pcm.size)
        if (output.device != null) {
            playing.addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener { routed(playing, it.routedDevice, over) }, main)
        }
        try {
            playing.play()
        } catch (e: IllegalStateException) {
            stopTrack()
            SessionController.note("voice tone ${tone.key} failed")
            then()
            return
        }
        // Routed already as play() returned: the listener may never be told.
        if (output.device != null) routed(playing, playing.routedDevice, over)
    }

    /**
     * The tone's track for [output]: written, held to its device and silent until [routed]
     * hears it is there, since a preferred device is only a preference; null when the
     * platform refuses any of it.
     */
    private fun prepare(pcm: ShortArray, output: Output): AudioTrack? {
        var built: AudioTrack? = null
        return try {
            val playing = AudioTrack.Builder()
                .setAudioAttributes(toneAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(ListenToneRules.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            built = playing
            val device = output.device
            val ready = playing.write(pcm, 0, pcm.size) == pcm.size &&
                (device == null || (playing.setVolume(0f) == AudioTrack.SUCCESS && playing.setPreferredDevice(device)))
            if (ready) {
                playing
            } else {
                playing.release()
                null
            }
        } catch (e: RuntimeException) {
            // UnsupportedOperationException or IllegalStateException from the platform.
            built?.release()
            null
        }
    }

    /**
     * Where [playing] actually plays, as the platform reports it: heard once that is the
     * A2DP output, ended at once ([over]) anywhere else, the phone's speaker above all,
     * which covers Bluetooth going mid-tone. Null is not yet routed: still silent.
     */
    private fun routed(playing: AudioTrack, device: AudioDeviceInfo?, over: () -> Unit) {
        if (track !== playing || device == null) return
        if (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
            playing.setVolume(1f)
        } else {
            SessionController.note("voice tone off bluetooth")
            over()
        }
    }

    /** Stops and frees the tone playing, and drops its timer. */
    private fun stopTrack() {
        pending?.let(main::removeCallbacks)
        pending = null
        endTone = null
        val playing = track ?: return
        track = null
        try {
            playing.stop()
        } catch (e: IllegalStateException) {
            // Never started.
        }
        playing.release()
    }

    private fun abandonFocus() {
        focusState = null
        val request = focus ?: return
        audio?.abandonAudioFocusRequest(request)
        focus = null
    }
}
