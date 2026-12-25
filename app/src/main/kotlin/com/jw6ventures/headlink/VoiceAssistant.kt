package com.jw6ventures.headlink

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.SmsManager
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The voice assistant while a dashboard projects (spec §2.1 as amended 30 November 2026):
 * a press opens the conversation panel, [VoiceDialog] decides each turn, and this speaks
 * it ([Speaker.assistant]), listens through the car's microphone ([CarMic]),
 * transcribes on its own thread ([SpeechModel]), searches the maps ([AddressSearch]) and
 * acts. Main thread only. Notes carry the command kind, the step and the outcome; never a
 * word, a name, a number or a place.
 */
object VoiceAssistant {
    private enum class Phase { IDLE, SPEAKING, LISTENING, WORKING, ACTING, ENDING }

    /** How long the panel stays up after the last thing said. */
    private const val END_LINGER_MS = 2_000L

    /** Said when the speech model cannot be loaded, before listening or after. */
    private const val MODEL_FAILED = "The speech model couldn't be loaded."

    /** Said when a part was switched off on the phone between the request and its action. */
    private const val TURNED_OFF = "That was turned off in HeadLink's Voice input settings, so nothing was done."

    /** How often, and for how long, listening waits for a turn prompt to finish. */
    private const val GUIDANCE_RECHECK_MS = 250L
    private const val GUIDANCE_WAIT_MS = 10_000L

    /** Results kept for the pick list, and asked for when a road will re-rank them. */
    private const val MAX_PLACES = 5
    private const val ROAD_LIMIT = 10

    /** A result this close to a point of the road named is "on" it. */
    private const val ROAD_NEAR_M = 1_500.0

    val tally = VoiceTally()

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var unit = SpeedUnit.MPH
    private var media: (() -> MediaControl?)? = null
    private var panel: ((VoicePanelContent?) -> Unit)? = null
    private var executor: ExecutorService? = null
    private var search: AddressSearch? = null

    private var dialog: VoiceDialog? = null
    private var generation = 0

    /** The listen's capture: reserved before its start tone, given back after its stop tone ([ListenOrder]). */
    private var capture: CarMic.Capture? = null

    private val order = ListenOrder(
        object : ListenOrder.Parts {
            override fun reserveMic(): Boolean {
                capture = CarMic.reserve()
                return capture != null
            }

            override fun releaseMic() {
                capture?.release()
                capture = null
            }

            override fun startTone(then: () -> Unit) {
                val app = appContext ?: return
                Speaker.warmUp()
                ListenTones.start(app, then)
            }

            override fun stopTone(then: () -> Unit) = ListenTones.stop(then)

            override fun showStatus(text: String) = status(text)
        },
    )

    /** The listen whose start tone, or a turn prompt after it, holds the microphone back ([MicOpening]); null once it opens. */
    private var opening: MicOpening? = null
    private var phase = Phase.IDLE
    private var pendingListen: Next.Listen? = null
    private var shown: VoicePanelContent? = null
    private var notedCommand: String? = null
    private var notedStep: String? = null

    /** The sentence being said must be heard to the end ([Turn.mustHear]): a press cannot skip it. */
    private var speakingMustHear = false

    @Volatile
    private var contacts: List<Contact> = emptyList()

    /** The recognizer transcribing right now, so a cancel can stop it. */
    @Volatile
    private var engineInUse: Recognizer? = null

    /** Ready for presses for one projection; preloads the speech model when one is chosen. */
    fun start(context: Context, unit: SpeedUnit, media: () -> MediaControl?, panel: (VoicePanelContent?) -> Unit) {
        val app = context.applicationContext
        appContext = app
        this.unit = unit
        this.media = media
        this.panel = panel
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "voice").apply { isDaemon = true } }
        this.executor = executor
        search = AddressSearch { ObfLibrary.sources(app) }
        if (SpeechModel.file(app) != null) executor.execute { SpeechModel.engine(app) }
    }

    /** Ends any conversation silently and lets the model go; the projection is over. */
    fun stop() {
        if (dialog != null) {
            tally.outcome("session_end")
            SessionController.note("voice: outcome session_end")
        }
        reset(cancelDialog = false)
        panel?.invoke(null)
        executor?.let { executor ->
            try {
                executor.execute { SpeechModel.release() }
            } catch (e: RejectedExecutionException) {
                // Already shut down.
            }
            executor.shutdown()
        }
        executor = null
        search = null
        media = null
        panel = null
        appContext = null
    }

    /**
     * The mic bubble, the steering-wheel button or its key: start, stop listening, or skip a
     * question. While the last answer lingers on the panel, a press starts a new request at
     * once rather than being lost (the emulator lab pressed again 1.5 s after "Sent.").
     */
    fun press() {
        val app = appContext ?: return
        when (phase) {
            Phase.IDLE -> begin(app, VoiceDialog::start)
            Phase.LISTENING -> finishListening()
            // A question may be skipped to answer at once; a read-back or "Calling" may not.
            Phase.SPEAKING -> if (pendingListen != null && !speakingMustHear) Speaker.stopAssistant()
            Phase.ENDING -> {
                // The linger's own close would come later; this one replaces it.
                generation++
                finishEnd()
                press()
            }
            Phase.WORKING, Phase.ACTING -> {}
        }
    }

    /**
     * Reply on a notification's card: a conversation that opens at the dictation of a reply
     * to exactly that offer of its reply action. Like a press, it starts over the last
     * answer still lingering; the panel covers the card in every other phase, so a tap that
     * meets one is late and is dropped.
     */
    fun reply(to: Repliable) {
        val app = appContext ?: return
        if (phase == Phase.ENDING) {
            generation++
            finishEnd()
        }
        if (phase == Phase.IDLE) begin(app) { it.startReply(to) }
    }

    /** What Reply on a notification's card needs now, this projection's assistant included. */
    fun replyConditions(): ReplyConditions {
        val app = appContext ?: return ReplyConditions()
        return ReplyConditions(
            voiceInput = VoiceInputPrefs.enabled(app),
            modelChosen = SpeechModel.file(app) != null,
            replyPart = parts(app).reply,
        )
    }

    /** Starts a conversation, whose first turn is [open]'s, once the speech model has loaded. */
    private fun begin(app: Context, open: (VoiceDialog) -> Turn) {
        if (!VoiceInputPrefs.enabled(app)) return
        val parts = parts(app)
        val dialog = VoiceDialog(parts, unit, tally)
        this.dialog = dialog
        notedCommand = null
        notedStep = null
        if (SpeechModel.file(app) == null) {
            apply(dialog.failed("Voice input needs a speech model. Choose one in HeadLink's Voice input settings.", "model_missing"))
            return
        }
        if (parts.text == PartState.ON || parts.call == PartState.ON) {
            offMain { contacts = VoiceContacts.load(app) }
        }
        // The model must load before the microphone opens: a file that is not a model, or
        // a processor that cannot run it, is said at once rather than after the driver spoke.
        val opening = open(dialog)
        phase = Phase.WORKING
        publish(opening.panel?.copy(status = VoiceSay.LISTENING_READY))
        val gen = generation
        offMain {
            val ready = SpeechModel.engine(app) is SpeechModel.Loaded.Ready
            main.post {
                if (gen != generation) return@post
                if (ready) apply(opening) else apply(dialog.failed(MODEL_FAILED, "model_failed"))
            }
        }
    }

    /**
     * Settings changed on the phone while this projects: with Voice input turned off, a
     * conversation in progress ends at once and sends nothing. A single part turned off is
     * checked again just before its action ([stillOn]).
     */
    fun settingsChanged() {
        val app = appContext ?: return
        if (dialog != null && !VoiceInputPrefs.enabled(app)) {
            SessionController.note("voice: voice input turned off during a conversation")
            reset(cancelDialog = true)
        }
    }

    /** The head unit took its screen back: the panel and its Cancel are gone, so is the conversation. */
    fun focusLost() {
        if (dialog == null) return
        SessionController.note("voice: video focus lost during a conversation")
        reset(cancelDialog = true)
    }

    /** A tap on the conversation panel or one of its pins. */
    fun panelAction(action: VoicePanelAction) {
        val dialog = dialog ?: return
        when (action) {
            VoicePanelAction.Cancel -> reset(cancelDialog = true)
            VoicePanelAction.Primary -> {
                val turn = dialog.primary()
                if (turn != null) {
                    abandonCaptureAndSpeech()
                    apply(turn)
                } else {
                    finishListening()
                }
            }
            is VoicePanelAction.Row -> dialog.row(action.index)?.let { turn ->
                abandonCaptureAndSpeech()
                apply(turn)
            }
        }
    }

    /** Which parts may be used now: each switch, then what it needs. */
    fun parts(context: Context): VoiceParts {
        if (!VoiceInputPrefs.enabled(context)) {
            return VoiceParts(PartState.OFF, PartState.OFF, PartState.OFF, PartState.OFF, PartState.OFF)
        }
        fun state(on: Boolean, ready: () -> Boolean) = when {
            !on -> PartState.OFF
            !ready() -> PartState.NO_PERMISSION
            else -> PartState.ON
        }
        fun granted(vararg permissions: String) =
            permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        return VoiceParts(
            destinations = state(VoiceInputPrefs.destinations(context)) { ObfLibrary.chosen(context) },
            text = state(VoiceInputPrefs.textContacts(context)) {
                granted(Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS)
            },
            call = state(VoiceInputPrefs.callContacts(context)) {
                granted(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
            },
            reply = state(VoiceInputPrefs.replyMessages(context)) {
                MediaAccessService.enabled(context) && AppSettings.load(context).notificationsOnDashboard
            },
            media = state(VoiceInputPrefs.media(context)) { true },
        )
    }

    /** The report's `[voice_assistant]` section: which parts are usable, then counts. */
    fun report(context: Context): String {
        val p = parts(context)
        fun word(state: PartState) = state.name.lowercase()
        return "voice_parts=destinations:${word(p.destinations)},text:${word(p.text)},call:${word(p.call)}," +
            "reply:${word(p.reply)},media:${word(p.media)}\n" + tally.report()
    }

    /** Stops listening, speaking and recognising; with [cancelDialog], the dialog records the cancel. */
    private fun reset(cancelDialog: Boolean) {
        generation++
        capture?.cancel()
        ListenTones.cancel()
        capture = null
        opening = null
        Speaker.stopAssistant()
        speakingMustHear = false
        engineInUse?.cancel()
        if (cancelDialog) dialog?.cancel()?.let { noteOutcome() }
        if (shown != null) publish(null)
        dialog = null
        phase = Phase.IDLE
        pendingListen = null
        contacts = emptyList()
    }

    private fun abandonCaptureAndSpeech() {
        generation++
        capture?.cancel()
        ListenTones.cancel()
        capture = null
        opening = null
        Speaker.stopAssistant()
    }

    private fun publish(content: VoicePanelContent?) {
        shown = content
        panel?.invoke(content)
    }

    private fun status(text: String) {
        shown?.let { publish(it.copy(status = text)) }
    }

    private fun apply(turn: Turn) {
        val dialog = dialog ?: return
        dialog.lastCommand?.let { command ->
            if (command != notedCommand) {
                notedCommand = command
                SessionController.note("voice: command $command")
            }
        }
        if (dialog.stepName != notedStep) {
            notedStep = dialog.stepName
            SessionController.note("voice: step ${dialog.stepName}")
        }
        // A read-back shows no Send until it has been heard; the panel gets it back after.
        publish(if (turn.mustHear) turn.panel?.copy(primary = null) else turn.panel)
        val say = turn.say
        if (say == null) {
            afterSay(turn)
            return
        }
        phase = Phase.SPEAKING
        pendingListen = turn.next as? Next.Listen
        speakingMustHear = turn.mustHear
        val gen = generation
        Speaker.assistant(say) { heard ->
            if (gen != generation) return@assistant
            speakingMustHear = false
            if (turn.mustHear) {
                // Not heard to the end: nothing is sent or called.
                this.dialog?.said(heard)?.let { stop ->
                    apply(stop)
                    return@assistant
                }
                publish(turn.panel)
            }
            afterSay(turn)
        }
    }

    private fun afterSay(turn: Turn) {
        pendingListen = null
        when (val next = turn.next) {
            is Next.Listen -> waitForGuidance(next, generation, SystemClock.elapsedRealtime() + GUIDANCE_WAIT_MS)
            is Next.Search -> search(next.query)
            is Next.Act -> {
                val dialog = dialog ?: return
                if (!stillOn(next.action)) {
                    apply(dialog.failed(TURNED_OFF, "part_off"))
                    return
                }
                phase = Phase.ACTING
                val gen = generation
                perform(next.action) { outcome ->
                    if (gen == generation) this.dialog?.let { apply(it.acted(outcome)) }
                }
            }
            Next.End -> end()
        }
    }

    /** The action's part is still switched on and usable now, not only when the conversation began. */
    private fun stillOn(action: VoiceAction): Boolean {
        val app = appContext ?: return false
        val now = parts(app)
        return when (action) {
            is VoiceAction.Route -> now.destinations
            is VoiceAction.SendSms -> now.text
            is VoiceAction.Reply -> now.reply
            is VoiceAction.Call -> now.call
            is VoiceAction.Media, is VoiceAction.PlaySearch -> now.media
        } == PartState.ON
    }

    /** Listening waits for a turn prompt to finish, re-checking until [deadline]. */
    private fun waitForGuidance(next: Next.Listen, gen: Int, deadline: Long) {
        if (gen != generation) return
        if (Speaker.speakingGuidance && SystemClock.elapsedRealtime() < deadline) {
            phase = Phase.SPEAKING
            main.postDelayed({ waitForGuidance(next, gen, deadline) }, GUIDANCE_RECHECK_MS)
            return
        }
        listen(next, deadline)
    }

    /**
     * The start tone, then the microphone; once it closes, the stop tone, then what was
     * heard. The tones tell the driver when to speak without looking ([ListenTones]). The
     * speech engine is warmed meanwhile, so the answer is not held up by its cold start.
     * A turn prompt that begins during the tone holds the microphone back until it ends
     * or [deadline], the same wait as before the tone ([MicOpening]). The microphone is
     * reserved first: with the Settings test recording, the listen fails as busy without
     * focus or a tone ([ListenOrder]).
     */
    private fun listen(next: Next.Listen, deadline: Long) {
        if (appContext == null) return
        val gen = generation
        val opening = MicOpening(deadline)
        phase = Phase.LISTENING
        // Before the tone: it may be skipped, and the microphone opened, at once.
        this.opening = opening
        if (!order.start { openMic(next, opening, gen) }) {
            this.opening = null
            heard(MicResult.Failed(MicFailure.BUSY, null), next, gen)
        }
    }

    /**
     * After the start tone: the microphone, once no turn prompt is being said. The capture
     * takes no focus of its own; the listen's is [ListenTones]'.
     */
    private fun openMic(next: Next.Listen, opening: MicOpening, gen: Int) {
        if (gen != generation) return
        when (opening.next(SystemClock.elapsedRealtime(), Speaker.speakingGuidance)) {
            MicOpening.Step.NEVER -> return
            MicOpening.Step.WAIT -> {
                main.postDelayed({ openMic(next, opening, gen) }, GUIDANCE_RECHECK_MS)
                return
            }
            MicOpening.Step.OPEN -> this.opening = null
        }
        val app = appContext ?: return
        val capture = capture ?: return
        CarMic.start(app, capture, holdFocus = false, onListening = { if (gen == generation) status(VoiceSay.LISTENING) }) { result ->
            if (gen != generation) return@start
            order.closed { if (gen == generation) heard(result, next, gen) }
        }
    }

    /**
     * A press or Done while listening: an open microphone keeps what it heard. Before it
     * opened (the start tone, or a turn prompt after it) it never opens: the stop tone,
     * and the turn goes on as though nothing was said.
     */
    private fun finishListening() {
        val opening = opening
        if (opening == null || !opening.stop()) {
            capture?.finish()
            return
        }
        this.opening = null
        SessionController.note("voice: stopped before the microphone opened")
        val gen = generation
        order.closed { if (gen == generation) dialog?.let { apply(it.silence()) } }
    }

    private fun heard(result: MicResult, next: Next.Listen, gen: Int) {
        val dialog = dialog ?: return
        when (result) {
            is MicResult.Failed -> {
                if (result.failure == MicFailure.CANCELLED) return
                val app = appContext ?: return
                apply(dialog.failed(MicTestText.failure(app, result.failure), "mic_failed"))
            }
            is MicResult.Heard -> {
                if (result.end == MicEnd.NO_SPEECH) {
                    apply(dialog.silence())
                    return
                }
                phase = Phase.WORKING
                val prompt = VoiceListenPrompt.build(next.kind, next.extra, ContactMatch.names(contacts))
                val samples = result.clip.samples
                offMain {
                    val transcript = transcribe(samples, prompt)
                    main.post {
                        if (gen != generation) return@post
                        val current = this.dialog ?: return@post
                        when (transcript) {
                            null -> apply(current.failed(MODEL_FAILED, "model_failed"))
                            is Transcript.Text -> apply(current.heard(transcript.text, world()))
                            is Transcript.Silence -> apply(current.silence())
                            Transcript.Cancelled -> {}
                            is Transcript.Failed ->
                                if (transcript.reason == Transcript.TOO_SHORT) {
                                    apply(current.silence())
                                } else {
                                    apply(current.failed("Speech recognition failed.", "recognizer_failed"))
                                }
                        }
                    }
                }
            }
        }
    }

    /** On the voice thread: the transcript, or null when the model could not be loaded. The audio is zeroed after. */
    private fun transcribe(samples: ShortArray, prompt: String?): Transcript? {
        try {
            val app = appContext ?: return Transcript.Cancelled
            return when (val loaded = SpeechModel.engine(app)) {
                is SpeechModel.Loaded.Unavailable -> null
                is SpeechModel.Loaded.Ready -> {
                    engineInUse = loaded.engine
                    try {
                        loaded.engine.transcribe(samples, samples.size, prompt)
                    } finally {
                        engineInUse = null
                    }
                }
            }
        } finally {
            samples.fill(0)
        }
    }

    private fun search(query: PlaceQuery) {
        val search = search ?: return
        phase = Phase.WORKING
        status(VoiceSay.WORKING)
        val near = Navigation.vehicleFix?.invoke()
        val gen = generation
        offMain {
            val started = SystemClock.elapsedRealtime()
            val places = findPlaces(search, query, near)
            val ms = SystemClock.elapsedRealtime() - started
            main.post {
                if (gen != generation) return@post
                tally.searched(ms)
                dialog?.let { apply(it.found(places)) }
            }
        }
    }

    /**
     * On the voice thread. A named town becomes the search's centre wherever the car is,
     * since POIs are searched only around the centre; a named road re-ranks what was found
     * by nearness to its streets.
     */
    private fun findPlaces(search: AddressSearch, query: PlaceQuery, near: Pair<Double, Double>?): List<Place> {
        val what = query.what
        val road = query.road
        val numbered = what.firstOrNull()?.isDigit() == true
        val limit = if (road != null && !numbered) ROAD_LIMIT else MAX_PLACES
        val withRoad = if (road != null && numbered) "$what $road" else what
        var centre = near
        val found = if (query.town != null) {
            val town = search.town(query.town, near?.first, near?.second)
            if (town != null) {
                centre = town.latitude to town.longitude
                if (numbered) {
                    search.suggest("$withRoad, ${query.town}", near?.first, near?.second, limit)
                } else {
                    search.suggest(what, town.latitude, town.longitude, limit)
                }
            } else {
                search.suggest("$what, ${query.town}", near?.first, near?.second, limit)
            }
        } else {
            search.suggest(withRoad, near?.first, near?.second, limit)
        }
        val ranked = if (road != null && !numbered && centre != null) byRoad(found, search.roadPoints(road, centre.first, centre.second)) else found
        return ranked.take(MAX_PLACES).map { s ->
            Place(s.label, s.detail, s.latitude, s.longitude, near?.let { PoiRules.metres(it.first, it.second, s.latitude, s.longitude) })
        }
    }

    /** Results within [ROAD_NEAR_M] of the road first, nearest first; the rest after, in their own order. */
    private fun byRoad(found: List<Suggestion>, points: List<Pair<Double, Double>>): List<Suggestion> {
        if (points.isEmpty()) return found
        val metres = found.associateWith { s -> points.minOf { (lat, lon) -> PoiRules.metres(lat, lon, s.latitude, s.longitude) } }
        val (on, off) = found.partition { metres.getValue(it) <= ROAD_NEAR_M }
        return on.sortedBy { metres.getValue(it) } + off
    }

    private fun perform(action: VoiceAction, done: (ActOutcome) -> Unit) {
        val app = appContext ?: return
        fun ok(success: Boolean) = done(if (success) ActOutcome.OK else ActOutcome.FAILED)
        when (action) {
            is VoiceAction.Route -> {
                val place = action.place
                Navigation.set(app, Destination(place.latitude, place.longitude, place.label), DestinationSource.VOICE)
                done(ActOutcome.OK)
            }
            is VoiceAction.SendSms -> VoiceSms.send(app, action.number, action.text, done)
            is VoiceAction.Reply -> ok(NotificationFeed.reply(action.key, action.revision)?.send(action.text) == true)
            is VoiceAction.Call -> ok(VoiceCalls.place(app, action.number))
            is VoiceAction.Media -> {
                val control = media?.invoke()
                control?.transport(action.action)
                ok(control != null)
            }
            is VoiceAction.PlaySearch -> ok(media?.invoke()?.playFromSearch(action.query) == true)
        }
    }

    private fun end() {
        phase = Phase.ENDING
        noteOutcome()
        val gen = generation
        if (shown == null) {
            finishEnd()
        } else {
            main.postDelayed({ if (gen == generation) finishEnd() }, END_LINGER_MS)
        }
    }

    private fun finishEnd() {
        if (shown != null) publish(null)
        dialog = null
        phase = Phase.IDLE
        contacts = emptyList()
    }

    private fun noteOutcome() {
        dialog?.lastOutcome?.let { SessionController.note("voice: outcome $it") }
    }

    /** What the next answer may name: contacts, repliable notifications and favourites with their distances. */
    private fun world(): VoiceWorld {
        val app = appContext ?: return VoiceWorld(emptyList(), emptyList(), emptyList())
        val near = Navigation.vehicleFix?.invoke()
        val favorites = Favorites.list(app).map { f ->
            Place(f.name, "favorite", f.latitude, f.longitude, near?.let { PoiRules.metres(it.first, it.second, f.latitude, f.longitude) })
        }
        return VoiceWorld(contacts, NotificationFeed.replyable(), favorites)
    }

    private fun offMain(task: () -> Unit) {
        try {
            executor?.execute(task)
        } catch (e: RejectedExecutionException) {
            // The projection ended; nothing is waiting.
        }
    }
}

/**
 * One confirmed text by SMS (spec §2.1 as amended): sent through [SmsManager] and confirmed
 * by the radio's sent broadcast for every part. [send]'s callback runs once, on main.
 */
object VoiceSms {
    const val ACTION_SENT = "com.jw6ventures.headlink.VOICE_SMS_SENT"
    const val CONFIRM_TIMEOUT_MS = 20_000L

    private const val EXTRA_SEND = "send"
    private val sends = AtomicInteger()

    fun send(context: Context, number: String, text: String, done: (ActOutcome) -> Unit) {
        val app = context.applicationContext
        val manager = app.getSystemService(SmsManager::class.java)
        if (manager == null) {
            done(ActOutcome.FAILED)
            return
        }
        val parts = try {
            manager.divideMessage(text)
        } catch (e: IllegalArgumentException) {
            null
        }
        if (parts.isNullOrEmpty()) {
            done(ActOutcome.FAILED)
            return
        }
        Pending(app, parts.size, done).send(manager, number, parts)
    }

    private class Pending(private val app: Context, private val count: Int, private val done: (ActOutcome) -> Unit) {
        private val main = Handler(Looper.getMainLooper())
        private val id = sends.incrementAndGet()
        private var confirmed = 0
        private var finished = false
        private val timeout = Runnable { finish(ActOutcome.UNCONFIRMED) }

        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(EXTRA_SEND, -1) != id) return
                if (resultCode != Activity.RESULT_OK) {
                    finish(ActOutcome.FAILED)
                } else if (++confirmed >= count) {
                    finish(ActOutcome.OK)
                }
            }
        }

        fun send(manager: SmsManager, number: String, parts: ArrayList<String>) {
            app.registerReceiver(receiver, IntentFilter(ACTION_SENT), Context.RECEIVER_NOT_EXPORTED)
            main.postDelayed(timeout, CONFIRM_TIMEOUT_MS)
            val intents = ArrayList<PendingIntent>(count)
            for (i in 0 until count) {
                val intent = Intent(ACTION_SENT).setPackage(app.packageName).putExtra(EXTRA_SEND, id)
                // A request code of its own per send and part, so no earlier PendingIntent is reused.
                intents += PendingIntent.getBroadcast(app, id * 64 + i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            }
            try {
                if (count == 1) {
                    manager.sendTextMessage(number, null, parts[0], intents[0], null)
                } else {
                    manager.sendMultipartTextMessage(number, null, parts, intents, null)
                }
            } catch (e: SecurityException) {
                finish(ActOutcome.FAILED)
            } catch (e: IllegalArgumentException) {
                finish(ActOutcome.FAILED)
            }
        }

        private fun finish(outcome: ActOutcome) {
            if (finished) return
            finished = true
            main.removeCallbacks(timeout)
            try {
                app.unregisterReceiver(receiver)
            } catch (e: IllegalArgumentException) {
                // Not registered.
            }
            done(outcome)
        }
    }
}

/** One call to the matched contact's number through Telecom (spec §2.1 as amended). */
object VoiceCalls {
    fun place(context: Context, number: String): Boolean {
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return false
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        return try {
            telecom.placeCall(Uri.fromParts("tel", number, null), Bundle())
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
