package com.jw6ventures.headlink

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Owns a started session: the connectedDevice foreground promotion and notification,
 * the accessory descriptor, the native handle, and, while projecting, the encoder and
 * scene renderer. All native calls run in order on one control thread; state changes
 * happen on the main thread. The native transport is the only reader and writer of the
 * descriptor; this service only keeps the original descriptor open and closes it after
 * the native session is released.
 */
/** What the head unit was last told is playing, as the projected scene also shows it. */
private data class NowPlaying(
    /** Whether notification access was held at the poll that produced this. */
    val access: Boolean,
    val state: String,
    val source: String,
    val title: String,
    val artist: String,
    /** App-owned, already scaled cover art, or null. Never sent on the wire. */
    val art: android.graphics.Bitmap? = null,
    /** Position in the track as of [atMillis], or -1; drawn on the media pane only. */
    val positionMs: Long = -1L,
    /** Track length, or -1 when the player does not say (a live stream). */
    val durationMs: Long = -1L,
    /** Wall-clock time [positionMs] was read, so a replay carries it forward. */
    val atMillis: Long = 0L,
    val album: String = "",
)

class ProjectionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val control: ExecutorService =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "aap-native-control") }
    private var running: Running? = null
    private var detachRegistered = false
    /** The call phase last noted, so the event log gets a line per change, not per update. */
    private var lastCallPhase: CallPhase = CallPhase.NONE

    /** The notification's sentence as last posted, so it is re-posted only when it changes. */
    private var notifiedText: String? = null
    private val renderNotification: () -> Unit = { updateNotification() }

    /** Every change to the saved places or the newest recent one reaches the dashboard being projected, if any. */
    private val favoritesChanged: (List<Favorite>, Favorite?) -> Unit = { list, recent ->
        running?.pipeline?.favorites(list, recent)
    }

    /** Main-thread record of the one session this service owns. */
    private class Running(val attempt: Attempt, val accessory: UsbAccessory?) {
        var handle = 0L
        var descriptor: ParcelFileDescriptor? = null
        /** Lab transport for the emulator run; never used with a head unit. */
        var labSocket: LocalSocket? = null
        var pipeline: ProjectionPipeline? = null
        /**
         * Whether the head unit shows the projection now (the last video focus event). Voice
         * requests are taken only while it does, since the panel and its Cancel are drawn there.
         */
        var focused = false
        /** Present only while the media integration is enabled for this attempt. */
        var media: MediaControl? = null
        /** Present between the audio start and stop events (P5.3). */
        var audio: AudioSource? = null
        /** Phone battery, network and position fallback for the dashboard (P5.5). */
        var phone: PhoneStatus? = null
        /** Dawarich's view of the session's fixes, or null on a lab attempt, whose position is made up. */
        var dawarichFixes: DawarichSampler? = null
        /** Dawarich recording and sending, for the length of the projection. */
        var dawarich: DawarichDrive? = null
        /** The idle media pane's player apps (P7.5), beside [phone] and for as long. */
        var players: MediaPlayers? = null
        /** The flex tile's feeds (P7.8, P7.9), registered with [phone] and removed with it. */
        var notificationsListener: ((List<DashNotification>) -> Unit)? = null
        var callListener: ((CallState) -> Unit)? = null
        /** P8.2: tells the dashboard once a second whether speech can happen, for the toggle. */
        var speechCheck: Runnable? = null
        /** P10: weather's report, kept when projection stopped and the feed was reset. */
        var weatherReport: String? = null

        /** P11.5: the POI markers' query thread, for the length of the projection. */
        var poiExecutor: java.util.concurrent.ExecutorService? = null
        /** P11.5a: search ahead on the route, for the length of the projection. */
        var ahead: AheadSearcher? = null
        /** The limit of the road under the vehicle, for the length of the projection. */
        var speedLimits: RoadLimits? = null
        /**
         * Latest vehicle position and motion, and the latest restriction.
         *
         * Held for the same reason as [nowPlaying]: the sensor channel opens and the
         * head unit answers it **before** the video start indication arrives, so the
         * first readings land while there is still no pipeline to give them to. The
         * native side only emits a vehicle event when a value *changes*, so a dropped
         * first reading is not resent — a stationary vehicle would leave the map
         * blank for the whole drive.
         */
        var vehicle: VehicleReading? = null
        var restriction: Pair<String, String>? = null
        /**
         * The last position guidance was given this drive (the car's, else the phone's),
         * saved as the parking spot when the session ends ([ParkingSpot]).
         */
        var lastPosition: Pair<Double, Double>? = null
        /**
         * Latest published now-playing. Media control starts with the session but the
         * encoder only at video start, so without this the scene would show nothing until
         * the next poll after projection began.
         */
        var nowPlaying: NowPlaying? = null
        var nativeFinished = false
        var stopRequested = false
        var shutdownRequested = false
        var releaseScheduled = false
        var finalReport: Map<String, String> = emptyMap()
    }

    private val detachReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != UsbManager.ACTION_USB_ACCESSORY_DETACHED) return
                val detached = intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
                val session = running ?: return
                val accessory = session.accessory ?: return
                if (detached == null || Accessories.same(detached, accessory)) requestStop(session, "accessory detached")
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent.getLongExtra(EXTRA_GENERATION, 0L))
            ACTION_STOP -> running?.let { requestStop(it, "stop requested") } ?: stopIfIdle()
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    /**
     * Promotes to a connectedDevice foreground service, adding the location type while a
     * location permission is granted: without it Android stops delivering the phone's
     * position, the map's fallback, once no activity is visible. Android may refuse
     * location for a start from the background (a wireless start); the session then runs
     * on connectedDevice alone. Voice input needs no type of its own: it listens through
     * the head unit's microphone on the projection link ([CarMic]), not Android's.
     */
    private fun promote() {
        val connected = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val location = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (location) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification(), connected or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                return
            } catch (e: SecurityException) {
                SessionController.note("foreground location type refused: $e")
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification(), connected)
    }

    private fun start(generation: Long) {
        val attempt = SessionController.attempt
        // The lab transport has no connected device, and the platform refuses a
        // connectedDevice foreground service without one, so that debug-only path runs as
        // an ordinary started service while its activity is in the foreground.
        val foreground = attempt?.settings?.labSocket == null
        // Promote first: startForegroundService obliges it even for a stale request.
        if (foreground) {
            try {
                promote()
            } catch (e: RuntimeException) {
                // ForegroundServiceStartNotAllowedException, SecurityException
                // (connectedDevice prerequisites), or invalid type exceptions.
                if (attempt != null && attempt.generation == generation) {
                    endWirelessLink(attempt, "FGS_START_FAILED")
                    SessionController.finish(attempt, "FGS_START_FAILED", e.toString())
                }
                stopIfIdle()
                return
            }
        }
        if (attempt == null || attempt.generation != generation || !SessionController.isCurrent(attempt) ||
            SessionController.stage != Stage.PERMISSION || running != null
        ) {
            SessionController.note("ignored stale service start for generation $generation")
            stopIfIdle()
            return
        }
        if (foreground) {
            SessionController.completed(attempt, "foreground")
        } else {
            SessionController.note("lab transport: no foreground promotion (no connected device)")
        }
        val usb = getSystemService(UsbManager::class.java)
        val lab = attempt.settings.labSocket
        // W2: a wireless attempt arrives with its TCP connection already open (WirelessLink).
        val wireless = attempt.settings.wireless
        val accessory = if (lab == null && !wireless) Accessories.current(usb, attempt.accessory) else null
        if (lab == null && !wireless && accessory == null) {
            SessionController.finish(attempt, "NO_ACCESSORY", "accessory no longer enumerated before open")
            return stopIfIdle()
        }
        val session = Running(attempt, accessory)
        if (lab == null) session.dawarichFixes = Dawarich.sampler(this)
        running = session
        if (!detachRegistered) {
            registerReceiver(detachReceiver, IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED), RECEIVER_NOT_EXPORTED)
            detachRegistered = true
        }
        SessionController.addListener(renderNotification)
        Favorites.addListener(favoritesChanged)
        val callback = SessionCallback { eventGeneration, kind, report ->
            // Native session thread: post only. Stale generations are dropped on main.
            main.post { onNativeEvent(session, eventGeneration, kind, report) }
        }
        control.execute {
            val result = openAndStart(usb, attempt, accessory, callback)
            main.post { onStarted(session, result) }
        }
    }

    private sealed interface StartResult {
        data class Started(
            val descriptor: ParcelFileDescriptor,
            val handle: Long,
            val labSocket: LocalSocket?,
        ) : StartResult

        /** [identityExpired] as [Attempt.identityExpired], when the native start got that far. */
        data class Failed(val category: String, val detail: String, val identityExpired: Boolean? = null) : StartResult
    }

    /**
     * Control thread. Opens the accessory (or, in a debug build asked to use the lab
     * transport, an abstract local socket) and transfers exactly one duplicate to native.
     */
    private fun openAndStart(
        usb: UsbManager,
        attempt: Attempt,
        accessory: UsbAccessory?,
        callback: SessionCallback,
    ): StartResult {
        NativeBridge.loadError?.let { return StartResult.Failed("NATIVE_START_FAILED", "library not loaded: $it") }
        val lab = attempt.settings.labSocket
        var labSocket: LocalSocket? = null
        val descriptor: ParcelFileDescriptor
        if (lab != null) {
            val socket = LocalSocket()
            try {
                socket.connect(LocalSocketAddress(lab, LocalSocketAddress.Namespace.ABSTRACT))
                descriptor = ParcelFileDescriptor.dup(socket.fileDescriptor)
            } catch (e: IOException) {
                socket.close()
                return StartResult.Failed("USB_OPEN_FAILED", "lab socket $lab failed: $e")
            }
            labSocket = socket
        } else if (attempt.settings.wireless) {
            // The socket stays WirelessLink's; native gets a duplicate of its descriptor,
            // like the accessory's, and WirelessLink closes the original when the session ends.
            val socket = WirelessLink.socket()
                ?: return StartResult.Failed("WIRELESS_NOT_CONNECTED", "no TCP connection to the head unit at open")
            descriptor =
                try {
                    ParcelFileDescriptor.fromSocket(socket)
                } catch (e: RuntimeException) {
                    return StartResult.Failed("WIRELESS_NOT_CONNECTED", "fromSocket threw $e")
                } ?: return StartResult.Failed("WIRELESS_NOT_CONNECTED", "the TCP socket has no descriptor")
        } else {
            if (accessory == null) {
                return StartResult.Failed("NO_ACCESSORY", "no accessory at open")
            }
            if (!usb.hasPermission(accessory)) {
                return StartResult.Failed("USB_PERMISSION_DENIED", "permission no longer held at open")
            }
            descriptor =
                try {
                    usb.openAccessory(accessory)
                } catch (e: RuntimeException) {
                    return StartResult.Failed("USB_OPEN_FAILED", "openAccessory threw $e")
                } ?: return StartResult.Failed("USB_OPEN_FAILED", "openAccessory returned null")
        }
        val duplicate =
            try {
                descriptor.dup()
            } catch (e: IOException) {
                descriptor.close()
                labSocket?.close()
                return StartResult.Failed("USB_OPEN_FAILED", "descriptor dup failed: $e")
            }
        val settings = attempt.settings
        val config = NativeBridge.config(
            attempt.generation,
            attempt.sessionUuid,
            SessionSettings(
                profile = settings.profile,
                stopAfter = settings.stopAfter,
                tlsProfile = settings.tlsProfile,
                identityDir = IdentityWork.directory(this).absolutePath,
                firstUse = settings.armedFirstUse,
                pins = settings.pins,
                captureDiscovery = settings.captureDiscovery,
                captureUnhandled = settings.captureUnhandled,
                openAllChannels = settings.openAllChannels,
                requestFocus = settings.requestFocus,
                setupField = settings.setupField,
                keepalive = settings.keepalive,
                projectionMs = settings.projectionMs,
                sensors = settings.sensors,
                sensorLocation = settings.sensorLocation,
                mediaInfo = settings.mediaInfo,
                audio = settings.audio,
                navigation = settings.navigation,
                navigationUnits = settings.navigationUnits,
                navigationForce = settings.navigationForce,
                navigationLanes = settings.navigationLanes,
                navigationScript = settings.navigationScript,
                videoPreference = settings.videoPreference,
                encoderFps = settings.encoderFps,
                congestionRestart = settings.congestionRestart,
                allowExpiredIdentity = settings.allowExpiredIdentity,
                carMic = settings.stopAfter == SessionSettings.STOP_AFTER_PROJECTION && VoiceInputPrefs.enabled(this),
            ),
        )
        // Ownership of the detached number passes to native on this call.
        var refusal = emptyMap<String, String>()
        val handle = NativeBridge.start(duplicate.detachFd(), config) { generation, kind, report ->
            // A refusal arrives here on this thread, before start returns.
            if (kind == NativeBridge.EVENT_START_REFUSED) {
                refusal = parseReport(report)
            } else {
                callback.onNativeEvent(generation, kind, report)
            }
        }
        if (handle <= 0) {
            descriptor.close()
            labSocket?.close()
            return StartResult.Failed(
                "NATIVE_START_FAILED",
                listOfNotNull(NativeBridge.startResultName(handle), refusal["identity_error"]).joinToString(": "),
                refusal[SourceIdentity.EXPIRED]?.toBooleanStrictOrNull(),
            )
        }
        return StartResult.Started(descriptor, handle, labSocket)
    }

    private fun onStarted(session: Running, result: StartResult) {
        when (result) {
            is StartResult.Failed -> {
                running = null
                session.attempt.identityExpired = result.identityExpired
                endWirelessLink(session.attempt, result.category, operator = session.stopRequested)
                SessionController.finish(session.attempt, result.category, result.detail)
                stopIfIdle()
            }
            is StartResult.Started -> {
                session.handle = result.handle
                session.descriptor = result.descriptor
                session.labSocket = result.labSocket
                // Now-playing is independent of video: it starts with the session, not
                // with the encoder, and keeps publishing while the head unit shows its
                // own screen. Publications before the channel opens are simply held.
                if (session.attempt.settings.mediaInfo) {
                    val media = MediaControl(
                        this,
                        result.handle,
                        { SessionController.note(it) },
                    ) { access, state, source, title, artist, art, positionMs, durationMs, album ->
                        // Read here, on the media thread, so the time the position was
                        // true is not shifted by however long main takes to get to it.
                        val at = System.currentTimeMillis()
                        // Media thread: the pipeline and the scene are owned on main.
                        main.post {
                            if (running === session) {
                                session.nowPlaying = NowPlaying(access, state, source, title, artist, art, positionMs, durationMs, at, album)
                                session.pipeline?.nowPlaying(access, state, source, title, artist, art, positionMs, durationMs, at, album)
                            }
                        }
                    }
                    session.media = media
                    media.start()
                    SessionController.note(
                        if (MediaAccessService.enabled(this)) {
                            getString(R.string.media_access_granted)
                        } else {
                            getString(R.string.media_access_none)
                        },
                    )
                }
                if (SessionController.isCurrent(session.attempt) && SessionController.stage == Stage.PERMISSION) {
                    SessionController.completed(session.attempt, "descriptor")
                    SessionController.move(Stage.VERSION, "native session ${result.handle} started")
                    SessionController.syncNativeStage(session.attempt)
                }
                releaseIfDone(session)
            }
        }
    }

    private fun onNativeEvent(session: Running, generation: Long, kind: Int, report: ByteArray) {
        if (running !== session || generation != session.attempt.generation) return
        when (kind) {
            NativeBridge.EVENT_PROGRESS, NativeBridge.EVENT_FINISHED -> {
                SessionController.nativeProgress(session.attempt, report)
                if (kind == NativeBridge.EVENT_FINISHED) {
                    session.nativeFinished = true
                    session.finalReport = parseReport(report)
                    releaseIfDone(session)
                }
            }
            else -> projectionEvent(session, kind, parseReport(report))
        }
    }

    /** Main thread: projection events from the native session drive the app's encoder. */
    private fun projectionEvent(session: Running, kind: Int, fields: Map<String, String>) {
        when (kind) {
            // The head unit's microphone, for voice input; see CarMic.
            NativeBridge.EVENT_MIC_READY -> {
                CarMic.ready(session.handle, fields)
                SessionController.note("car microphone ready: ${fields["sample_rate"]}/${fields["bit_depth"]}/${fields["channels"]}")
            }
            NativeBridge.EVENT_MIC_GONE -> {
                CarMic.gone(session.handle)
                SessionController.note("car microphone gone: ${fields["reason"] ?: "-"}")
            }
            NativeBridge.EVENT_VIDEO_START -> {
                // The native session starts video only once the head unit granted focus; later
                // losses and regains come as EVENT_FOCUS.
                session.focused = true
                startProjection(session, fields)
            }
            NativeBridge.EVENT_VIDEO_GEOMETRY -> {
                val pipeline = session.pipeline
                val updated = VideoStartParams.parse(fields)
                if (pipeline == null || updated == null) {
                    SessionController.note("video geometry event before the encoder started; ignored")
                } else {
                    pipeline.relayout(updated)
                    noteProjectedScreen(pipeline, updated)
                    SessionController.note(
                        "content rectangle moved to ${updated.contentX},${updated.contentY}" +
                            "+${updated.contentWidth}x${updated.contentHeight}",
                    )
                }
            }
            NativeBridge.EVENT_VIDEO_STOP -> {
                SessionController.note("video stopped: ${fields["reason"] ?: "-"}")
                session.focused = false
                stopProjection(session)
            }
            NativeBridge.EVENT_KEYFRAME_REQUEST -> session.pipeline?.requestKeyframe()
            NativeBridge.EVENT_VIDEO_RESTART -> {
                // The native session restarted the stream because the head unit kept falling
                // behind; the encoder is rebuilt as on a focus regain.
                SessionController.note("video restarted: ${fields["reason"] ?: "-"}")
                session.pipeline?.restartEncoder()
            }
            NativeBridge.EVENT_FOCUS -> {
                val projected = fields["projected"] == "true"
                SessionController.note("video focus projected=$projected mode=${fields["mode"]}")
                session.focused = projected
                session.pipeline?.let {
                    it.setFocused(projected)
                    // A held keypad key was let go with the screen, and no touch will come to say so.
                    dispatchCallActions(it)
                }
                if (!projected) VoiceAssistant.focusLost()
            }
            NativeBridge.EVENT_TOUCH -> {
                val pipeline = session.pipeline ?: return
                val action = fields["action"] ?: return
                // Every pointer the event carried, not just the first: the map pane's
                // pinch and twist are the difference between one pointer and two, and
                // the native side has validated and mapped them all already.
                val pointers = TouchPoint.parse(fields["pointers"])
                if (pointers.isEmpty()) return
                // An on-screen media button is dispatched exactly as a factory
                // transport button is, through the same permission-free path (P5.1).
                val pressed = pipeline.touch(action, pointers)
                if (pressed != null) {
                    session.media?.transport(pressed)
                    pipeline.transport(pressed)
                    SessionController.note("dashboard media button $pressed")
                }
                // P6.4: a long press on the map is a destination, routed like a share.
                // What the phone would have said goes nowhere: the driver is looking at
                // the head unit, and the route line appearing is the answer.
                pipeline.takeMapPick()?.let { (lat, lon) ->
                    Navigation.set(this, Destination(lat, lon), DestinationSource.MAP)
                }
                // A tap on the favorites tile is a destination too, with the place's
                // own name as its label; the note says only that one was tapped.
                pipeline.takeFavoritePick()?.let { favorite ->
                    SessionController.note("dashboard favorite tapped")
                    Navigation.set(this, Destination(favorite.latitude, favorite.longitude, favorite.name), DestinationSource.FAVORITE)
                }
                // P11.5: the POI buttons, and Go on the card a marker opened, routed like a
                // favourite with the place's own name as its label. The notes name a kind or
                // the button, never a place.
                // P11.5a: a press that lights one while a route is followed also searches the
                // route ahead, and Add stop on that card makes the place the route's stop.
                for ((kind, on) in pipeline.takePoiToggles()) {
                    SessionController.note("dashboard poi ${kind.label} ${if (on) "on" else "off"}")
                    session.ahead?.pressed(kind, on)
                }
                pipeline.takePoiAction()?.let { action ->
                    SessionController.note("dashboard poi ${action.primary.label} pressed")
                    when (action.tag) {
                        PoiCardContent.TAG_MAP -> {
                            val poi = action.entry.poi
                            Navigation.set(this, Destination(poi.latitude, poi.longitude, PoiRules.drawnTitle(poi, pipeline.words)), DestinationSource.MAP_POI)
                        }
                        PoiCardContent.TAG_AHEAD -> session.ahead?.addStop(action.entry)
                    }
                }
                // P7.4: End route on the trip panel is the phone's Clear route, pressed
                // from the car: the route line, the card and the panel go, and the cluster
                // is told INACTIVE through Guide.clear(). The note names no destination.
                // A live alternative's bubble: follow that route instead, as the phone's
                // preview would. The note says how much longer it was, never where.
                pipeline.takeAlternativePick()?.let { LiveAlternatives.choose(this, it) }
                // Routes on the trip panel: the other ways to the destination asked for, bubbles
                // shown whatever the setting, until it closes. The note says only which.
                pipeline.takeRoutesRequest()?.let { open ->
                    SessionController.note("dashboard routes ${if (open) "opened" else "closed"}")
                    if (open) LiveAlternatives.ask(this) else LiveAlternatives.unask(this)
                }
                if (pipeline.takeEndRoute()) {
                    SessionController.note("dashboard end route pressed")
                    Navigation.clear()
                }
                // P8.2: the voice toggle beside End route. Saved at once like day/night, so
                // the next route and the next session start as it was left; off stops a
                // prompt being spoken, on says the current step's prompt as confirmation.
                pipeline.takeVoiceToggle()?.let { on ->
                    AppSettings.update(this) { it.withVoiceGuidance(on) }
                    Guide.voiceToggled(on)
                    pipeline.speechAvailable(Speaker.canSpeak())
                    // Noted last (P8.3): the note redraws the phone's screen, whose Speak turn
                    // prompts switch then shows the saved value to a Speaker already told, so
                    // the phone passes nothing back. On, the confirming prompt is noted first.
                    SessionController.note("dashboard voice guidance ${if (on) "on" else "off"}")
                }
                // P7.8, P8.1: a notification row tapped to be read aloud, or stopped by a
                // second tap. Speaker notes what it did, never which one or what it said.
                pipeline.takeReadAloud()?.let { notification -> Speaker.read(notification) }
                // Dismiss hides the notification here and never touches the phone's; Reply
                // opens the voice conversation on it. The notes say only which was pressed.
                when (val cardAction = pipeline.takeNotificationCardAction()) {
                    is NotificationCardAction.Dismiss -> {
                        SessionController.note("dashboard notification dismissed")
                        Speaker.stopReading(cardAction.key)
                        NotificationFeed.dismiss(cardAction.key)
                    }
                    is NotificationCardAction.Reply -> {
                        SessionController.note("dashboard notification reply pressed")
                        VoiceAssistant.reply(cardAction.to)
                    }
                    null -> Unit
                }
                // Voice input: the mic bubble starts a conversation (or ends listening), and
                // the panel's rows, pins and buttons answer it. VoiceAssistant notes kinds only.
                if (pipeline.takeVoicePress()) VoiceAssistant.press()
                pipeline.takeVoicePanelAction()?.let(VoiceAssistant::panelAction)
                dispatchCallActions(pipeline)
                // P7.5: a Resume row. The answer comes back on aap-players and is posted,
                // like everything else the pipeline hears, to main; which app it was is
                // never noted (Player's KDoc).
                // The Home Assistant button: the saved service, called once, off main. The
                // note says only how it ended; the bubble shows it in green or red.
                if (pipeline.takeHomeAssistantPress()) {
                    val client = HomeAssistantPrefs.client(this)
                    Thread({
                        val result = try {
                            client.press()
                        } catch (e: RuntimeException) {
                            HomeAssistantResult(false, e.javaClass.simpleName)
                        }
                        main.post {
                            SessionController.note("dashboard home assistant ${if (result.ok) "called" else "failed"}")
                            if (running === session) session.pipeline?.homeAssistantResult(result.ok)
                        }
                    }, "home-assistant-press").start()
                }
                pipeline.takeResumePick()?.let { player ->
                    val players = session.players
                    if (players == null) {
                        pipeline.resumeResult(player.key, ResumeResult.NOT_FOUND)
                    } else {
                        players.resume(player) { result ->
                            main.post { if (running === session) session.pipeline?.resumeResult(player.key, result) }
                        }
                    }
                }
            }
            NativeBridge.EVENT_KEY -> {
                val pipeline = session.pipeline ?: return
                val keycode = fields["keycode"]?.toIntOrNull() ?: return
                val down = fields["down"] == "true"
                // The steering wheel's search and voice-assist keys are push-to-talk while
                // voice input is on: a press on the down edge, and neither edge goes on.
                if ((keycode == KeyEvent.KEYCODE_SEARCH || keycode == KeyEvent.KEYCODE_VOICE_ASSIST) && VoiceInputPrefs.enabled(this)) {
                    if (down && session.focused) VoiceAssistant.press()
                    return
                }
                pipeline.key(keycode, down)
            }
            // The head unit's voice button as a VOICE_SESSION_REQUEST, never answered on the
            // wire (spec §2.1 as amended 30 November 2026). Stop is only noted.
            NativeBridge.EVENT_VOICE_SESSION -> {
                val type = fields["type"] ?: "unknown"
                SessionController.note("head unit voice request $type")
                val start = type == "start" || type == "unknown"
                if (start && session.focused && VoiceInputPrefs.enabled(this)) VoiceAssistant.press()
            }
            NativeBridge.EVENT_VEHICLE -> {
                val reading = VehicleReading.parse(fields)
                session.vehicle = reading
                session.dawarichFixes?.onCar(reading)
                session.pipeline?.vehicle(reading)
                Navigation.onVehicleFix(this)
                // P6.5: every vehicle fix moves guidance along the route, if there is one.
                // P8.2: with the speed its prompts are timed by, read at the scale the drive
                // supports when a dashboard is keeping that evidence.
                val speed = session.pipeline?.guidanceSpeed() ?: reading.speed()
                session.speedLimits?.onCarSpeed(session.pipeline?.carSpeed() ?: reading.ownSpeed())
                reading.position()?.let { (lat, lon) ->
                    session.lastPosition = lat to lon
                    session.speedLimits?.onFix(lat, lon, speed)
                    Guide.onFix(this, lat, lon, "vehicle", speed)
                }
            }
            NativeBridge.EVENT_RESTRICTION -> {
                val restriction = (fields["driving_status"] ?: "-") to (fields["night"] ?: "-")
                session.restriction = restriction
                session.pipeline?.restriction(restriction.first, restriction.second)
            }
            // Audio focus is granted and the audio start indication is out, so the head
            // unit's mixer already has a route open for what this produces (P5.3).
            NativeBridge.EVENT_AUDIO_START -> startAudio(session, fields)
            NativeBridge.EVENT_AUDIO_STOP -> {
                SessionController.note("audio stopped: ${fields["reason"] ?: "-"}")
                stopAudio(session)
            }
            NativeBridge.EVENT_TRANSPORT -> {
                val action = fields["action"] ?: return
                // The button goes to whatever is playing; the scene only records it, so
                // the projected picture shows that the press arrived.
                session.media?.transport(action)
                session.pipeline?.transport(action)
                SessionController.note("transport button $action")
            }
        }
    }

    /**
     * P7.9: the call card and the keypad, in the order they were pressed (a keypad tap is a
     * tone start, then its stop). Every control goes through CallControl from here, on main,
     * never from the render thread; a key's note is null, so no digit reaches the event log.
     */
    private fun dispatchCallActions(pipeline: ProjectionPipeline) {
        for (callAction in pipeline.takeCallActions()) {
            callAction.note?.let { SessionController.note(it) }
            when (callAction.kind) {
                CallActionKind.ANSWER -> CallControl.answer()
                CallActionKind.DECLINE -> CallControl.decline()
                CallActionKind.HANG_UP -> CallControl.hangUp()
                CallActionKind.MUTE -> CallControl.setMuted(true)
                CallActionKind.UNMUTE -> CallControl.setMuted(false)
                CallActionKind.KEY_DOWN -> CallControl.dtmfDown(callAction.key)
                CallActionKind.KEY_UP -> CallControl.dtmfUp()
            }
        }
    }

    private fun startProjection(session: Running, fields: Map<String, String>) {
        if (session.pipeline != null) return
        val params = VideoStartParams.parse(fields)
        if (params == null) {
            SessionController.note("video start event was incomplete; no encoder started")
            return
        }
        // P7.2, P7.3, P7.6: the dashboard's display choices are the driver's, so they are
        // read from the saved settings even on a lab attempt, whose AttemptSettings come
        // from its extras. Nothing here reaches the wire.
        val saved = AppSettings.load(this)
        val dashboardScene = session.attempt.settings.scene == SessionSettings.SCENE_DASHBOARD
        val pipeline = ProjectionPipeline(
            session.handle, params, dashboardWords(resources), session.attempt.sessionUuid, session.attempt.settings.softwareEncoder,
            session.attempt.settings.encoderFps, session.attempt.settings.sceneArea,
            // Never with voice input on: the conversation panel draws message drafts and
            // contact names into the frames a capture would keep in files/video/.
            if (session.attempt.settings.captureVideo && !(dashboardScene && VoiceInputPrefs.enabled(this))) {
                java.io.File(filesDir, "video/session-${session.attempt.generation}.h264")
            } else {
                if (session.attempt.settings.captureVideo) SessionController.note("video capture off: voice input is on")
                null
            },
            session.attempt.settings.keyframeSeconds,
            session.attempt.settings.rebuildOnRegain,
            session.attempt.settings.scene,
            session.attempt.settings.mapOnLeft,
            session.attempt.settings.speedUnit,
            MapPreferences.orientation(this),
            { MapPreferences.saveOrientation(this, it) },
            DashboardChoices(
                markerColour = saved.markerColour,
                dayNight = saved.dayNight,
                diagnostics = saved.diagnostics,
                notificationsPaused = saved.notificationsPaused,
                rememberedNight = AppSettings.lastNight(this),
                voiceGuidance = saved.voice.enabled,
                weather = saved.weather.enabled,
                alertLevel = saved.weather.alertLevel,
                clockFormat = saved.clockFormat,
                homeAssistant = dashboardScene && HomeAssistantPrefs.load(this).usable,
                adaptiveZoom = saved.adaptiveZoom,
                speedLimit = saved.speedLimit,
                voiceInput = dashboardScene && VoiceInputPrefs.enabled(this),
                panes = saved.panes,
                pressGuardMillis = PaneRules.PRESS_GUARD_MS,
                laneGuidance = saved.laneGuidance,
                textFloor = saved.textFloor,
            ),
            dashboardSaves(),
            java.time.ZoneId.systemDefault(),
        ) { detail ->
            // Encoder thread: tell the session, which ends with ENCODER_FAILED.
            NativeBridge.videoFailed(session.handle, detail)
        }
        // P11: OsmAnd's maps stay open for the drive (docs/navigation.md). Held before the
        // markers' first query, which opens nothing without a hold.
        ObfLibrary.hold(MAPS_HOLDER, true)
        // The pane reads the same open files; with no maps folder chosen it has no map
        // data and draws its no-data background.
        val mapsContext = applicationContext
        MapEngine.obfMaps = if (ObfLibrary.chosen(mapsContext)) ({ ObfLibrary.routingMaps(mapsContext) }) else null
        // P11.5: the map's Gas, Food and Shop markers, read from OsmAnd's maps on a thread of
        // their own, one query at a time; the files stay open while this projects. Buttons
        // start off and are not saved; a debug build's lab may light some (lab-poi).
        if (dashboardScene) {
            val app = applicationContext
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "aap-poi").apply { isDaemon = true }
            }
            session.poiExecutor = executor
            pipeline.poiFeed = PoiFeed({ ObfLibrary.sources(app) }, { PoiSettings.markersPerKind(app) }, executor)
            session.speedLimits = roadLimits(app).also {
                pipeline.dashboard?.roadLimit = it::limit
                it.show(saved.speedLimit.shown)
            }
            session.ahead = AheadSearcher(app, executor, session.attempt.settings.speedUnit, pipeline.words, { pipeline.poiFeed }, { pipeline.dashboard })
            // Voice input's assistant, for the length of the projection; its panel is drawn
            // over the media pane and stopped in stopProjection before speech is released.
            if (VoiceInputPrefs.enabled(this)) {
                VoiceAssistant.start(app, session.attempt.settings.speedUnit, { session.media }) { content ->
                    if (running === session) session.pipeline?.voicePanel(content)
                }
            }
            if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                val lab = java.io.File(filesDir, LAB_POI_FILE)
                val kinds = if (lab.isFile) PoiRules.parseKinds(runCatching { lab.readText() }.getOrNull()) else emptySet()
                if (kinds.isNotEmpty()) {
                    pipeline.poiKinds(kinds)
                    SessionController.note("lab poi buttons on: ${kinds.joinToString(",") { it.label }} (debug build)")
                }
            }
        }
        // What the sensor channel already said about night, before the first frame: it
        // opens before the video start indication, so NIGHT_DATA has normally arrived by
        // now, and handing it over after start() themed the map from the fallback and
        // then switched it, reloading every tile, a moment later (P7.6).
        session.restriction?.let { pipeline.restriction(it.first, it.second) }
        val failure = pipeline.start()
        session.pipeline = pipeline
        // Where a route starts while this projects: the same fix the map follows.
        Navigation.vehicleFix = { pipeline.vehiclePosition() }
        // The header shows the next turn.
        Guide.turnListener = { turn ->
            pipeline.upcomingTurn(turn)
            session.ahead?.guidance(turn)
        }
        // The live alternatives' bubbles, starting with any already found, and whether those
        // Routes asked for are still being looked for.
        LiveAlternatives.listener = { list, finding ->
            pipeline.alternatives(list.map { AlternativeMark(it.id, it.labelLat, it.labelLon, it.drawnLabel(pipeline.words), it.route) }, finding)
        }
        LiveAlternatives.listener?.invoke(LiveAlternatives.shown, false)
        // P9.3, P9.4, P9.6: live traffic's colours, delay and offer, starting with what the
        // loop already holds, and Take or Keep on the divided turn card back to it. Both
        // on main: the loop publishes there, and touch() calls the listener there.
        Traffic.listener = { display -> pipeline.traffic(display) }
        pipeline.traffic(Traffic.display())
        pipeline.offerListener = { id, take -> Traffic.answer(id, take) }
        // P8.3: the phone's Voice guidance switch, shown on the trip panel's toggle.
        Guide.voiceListener = { on ->
            SessionController.note("phone voice guidance ${if (on) "on" else "off"}")
            pipeline.voiceGuidance(on)
            pipeline.speechAvailable(Speaker.canSpeak())
        }
        // The saved places and the newest recent one, so the first projected frame lists them.
        pipeline.favorites(Favorites.list(this), Favorites.recents(this).firstOrNull())
        // The cluster hears what guidance says from here on, starting with what it
        // already knows (P6.5).
        Guide.attach(session.handle)
        // Whatever was last published, so the first projected frame already shows it.
        session.nowPlaying?.let {
            pipeline.nowPlaying(it.access, it.state, it.source, it.title, it.artist, it.art, it.positionMs, it.durationMs, it.atMillis, it.album)
        }
        // The same for anything the sensor channel already reported: it opens before
        // the video start indication, so these normally arrive before this pipeline
        // exists and are never resent. (The restriction went in before start().)
        session.vehicle?.let { pipeline.vehicle(it) }
        // A destination set before projecting was waiting for exactly this fix, and a
        // parked vehicle sends no second one to wake it.
        Navigation.onVehicleFix(this)
        // Dawarich: the fixes seen so far and to come, recorded and sent only from here to
        // stopProjection, and only while its card has it on.
        session.dawarich = session.dawarichFixes?.let { Dawarich.drive(this, it) }?.also(DawarichDrive::start)
        // The phone's own contribution to the header. Started with the encoder rather
        // than with the session because nothing draws it until there is a scene, and
        // stopped in stopProjection for the same reason.
        if (dashboardScene) {
            val phone = PhoneStatus(applicationContext, onFix = { session.dawarichFixes?.onPhone(Dawarich.fix(it)) }) { snapshot ->
                session.pipeline?.phone(snapshot)
                // The phone guides only while the vehicle has no fix of its own, the same
                // order the dashboard follows for the map.
                if (session.vehicle?.position() == null) {
                    val lat = snapshot.latitude
                    val lon = snapshot.longitude
                    if (lat != null && lon != null) {
                        session.lastPosition = lat to lon
                        val speed = session.pipeline?.guidanceSpeed() ?: snapshot.speedMetresPerSecond
                        session.speedLimits?.onFix(lat, lon, speed)
                        Guide.onFix(this, lat, lon, "phone", speed)
                    }
                }
            }
            session.phone = phone
            phone.start()
            // P7.5's player list for the idle media pane, running with the dashboard.
            val players = MediaPlayers(applicationContext) { list ->
                // aap-players thread: the pipeline is owned on main.
                main.post { if (running === session) session.pipeline?.players(list) }
            }
            session.players = players
            players.start()
            // Whether the idle pane should say the phone could list more (P7.5). Media
            // info, when it runs, updates this with every poll.
            pipeline.mediaAccess(MediaAccessService.enabled(this))
            // P7.8, P7.9: the flex tile follows the feed and the call. Registered before
            // the feed is turned on, so the first read of the shade reaches the tile. Both
            // may call from main or from whichever thread changed a flag, so both post.
            val notificationsListener: (List<DashNotification>) -> Unit = { list ->
                main.post { if (running === session) session.pipeline?.notifications(list) }
            }
            val callListener: (CallState) -> Unit = { state ->
                main.post {
                    if (running === session) {
                        // The phase only, for the event log and the lab: never the caller.
                        if (state.phase != lastCallPhase) {
                            lastCallPhase = state.phase
                            SessionController.note("call ${state.phase.name.lowercase()} (${state.source.name.lowercase()})")
                        }
                        session.pipeline?.call(state)
                    }
                }
            }
            lastCallPhase = CallPhase.NONE
            session.notificationsListener = notificationsListener
            session.callListener = callListener
            NotificationFeed.addListener(notificationsListener)
            CallControl.addListener(callListener)
            pipeline.notifications(NotificationFeed.items())
            pipeline.call(CallControl.state)
            // P7.8: the listener reads notifications only while this is on, and only for
            // the length of the projection; stopProjection turns it off again.
            NotificationFeed.exclusions = saved.notificationExclusions
            NotificationFeed.paused = saved.notificationsPaused
            // Voice replies: the listener keeps a notification's reply action only while
            // the part is usable, and only for the projection.
            NotificationFeed.beginSession()
            NotificationFeed.repliesWanted = VoiceAssistant.parts(this).reply == PartState.ON
            NotificationFeed.enabled = saved.notificationsOnDashboard
            // P8.1: the speech engine, bound for the length of the projection
            // and released in stopProjection. The row being read stays lit.
            Speaker.readingListener = { key -> if (running === session) session.pipeline?.reading(key) }
            Speaker.bind(this, saved)
            // P8.2: turn prompts, with the saved voice settings (the toggle is Speaker's,
            // set by bind) in the header's speed unit; and the toggle's warning mark kept
            // current, since the engine readies and Bluetooth comes and goes on their own.
            Guide.voiceSettings(saved.voice, session.attempt.settings.speedUnit)
            val speechCheck = object : Runnable {
                override fun run() {
                    if (running !== session) return
                    session.pipeline?.speechAvailable(Speaker.canSpeak())
                    // Kept current with no card open too, so one opens with its buttons in place.
                    // Reply actions are kept or let go with the settings the same way.
                    val reply = VoiceAssistant.replyConditions()
                    NotificationFeed.repliesWanted = reply.replyPart == PartState.ON
                    // Turned off on the phone mid-drive, nothing more is read or shown. After
                    // repliesWanted, so turning both on reads the shade once.
                    NotificationFeed.enabled =
                        AppSettings.load(this@ProjectionService).notificationsOnDashboard
                    NotificationFeed.expireGroupAlerts(System.currentTimeMillis())
                    session.pipeline?.replyConditions(reply)
                    main.postDelayed(this, SPEECH_CHECK_MS)
                }
            }
            session.speechCheck = speechCheck
            speechCheck.run()
            // P10: weather from Breezy (docs/dashboard.md), read now, on its notifier and
            // every 15 min, only while this projects and only with Show weather on. After
            // Speaker.bind, since an alert in the first read may be spoken.
            Weather.listener = { state -> if (running === session) session.pipeline?.weather(state) }
            Weather.choicesListener = { settings ->
                if (running === session) session.pipeline?.weatherChoices(settings.enabled, settings.alertLevel)
            }
            session.weatherReport = null
            Weather.start(this, saved.weather) { session.pipeline?.followPosition() }
            // The display settings that show at once, as the settings screen saves them.
            LiveDisplay.listener = { change -> if (running === session) displayChanged(session, change) }
            // The Home Assistant button, shown or hidden as the phone's card changes it.
            HomeAssistantPrefs.listener = { settings ->
                main.post { if (running === session) session.pipeline?.homeAssistantShown(settings.usable) }
            }
            // P7.9: the in-call component is enabled only while projecting, and only with
            // the setting on; releaseIfDone turns it off at the session's end.
            if (saved.callControls) {
                val route = CallControl.setEnabled(this, true)
                SessionController.note("call controls on: ${route.name.lowercase()}")
            }
        }
        SessionController.projectionPipelineReport(projectionReport(session, pipeline))
        // Debug builds: the lab's `lab_report` extra brings the dashboard's and the map's part
        // of the saved report up to date mid-projection (P9 lab); otherwise it is taken only at
        // the start and the end. The note after it writes the report out.
        labReport = {
            main.post {
                val live = session.pipeline
                if (running === session && live != null) {
                    SessionController.projectionPipelineReport(projectionReport(session, live))
                    SessionController.note("lab report refreshed (debug build)")
                }
            }
        }
        if (failure != null) {
            SessionController.note("encoder unavailable: $failure")
            NativeBridge.videoFailed(session.handle, failure)
            return
        }
        noteProjectedScreen(pipeline, params)
        SessionController.note(
            "projecting ${params.width}x${params.height}@${pipeline.fps} token=${pipeline.scene?.token ?: pipeline.dashboard?.token} " +
                "content=${params.contentX},${params.contentY}+${params.contentWidth}x${params.contentHeight}",
        )
    }

    /** Keeps the size of the screen the dashboard is on, for the settings screen's text sizes in pixels. */
    private fun noteProjectedScreen(pipeline: ProjectionPipeline, params: VideoStartParams) {
        val layout = pipeline.dashboard?.layout ?: return
        AppSettings.saveProjectedScreen(this, ProjectedScreen(params.width, params.height, layout.height))
    }

    /** The settings screen changed how the running dashboard looks. The speed unit reaches what is spoken too. */
    private fun displayChanged(session: Running, change: DisplayChange) {
        session.pipeline?.displayChanged(change)
        change.speedUnit?.let { unit ->
            session.ahead?.unit = unit
            VoiceAssistant.speedUnitChanged(unit)
            Guide.speedUnitChanged(unit)
        }
        change.speedLimit?.let { session.speedLimits?.show(it.shown) }
    }

    private fun startAudio(session: Running, fields: Map<String, String>) {
        if (session.audio != null) return
        val params = AudioStartParams.parse(fields)
        if (params == null) {
            SessionController.note("audio start event was incomplete; no audio started")
            return
        }
        val source = AudioSource(session.handle, params) { detail ->
            // Audio thread: tell the session, which stops audio and keeps projecting.
            NativeBridge.audioFailed(session.handle, detail)
        }
        session.audio = source
        source.start()
        SessionController.note(
            "audio ${params.sampleRate}/${params.bitDepth}/${params.channels} on channel " +
                "${params.channel}, ${params.bufferBytes} bytes a buffer",
        )
    }

    private fun stopAudio(session: Running) {
        val source = session.audio ?: return
        session.audio = null
        // Keep the app-side evidence before the source is torn down.
        SessionController.projectionAudioReport(source.report())
        control.execute { source.release() }
    }

    private fun stopProjection(session: Running) {
        // P10: weather's counts into the report before its reading is dropped.
        session.weatherReport = Weather.report()
        Weather.listener = null
        Weather.choicesListener = null
        LiveDisplay.listener = null
        HomeAssistantPrefs.listener = null
        Weather.stop()
        // Speech first, so its report counts what projection's end cut off and shows the
        // focus grant given back (P8.1). Its counts outlive the release. The voice assistant
        // stops before it, so nothing it says outlives the session.
        VoiceAssistant.stop()
        CarMic.gone(session.handle)
        NotificationFeed.repliesWanted = false
        Speaker.readingListener = null
        Speaker.release()
        session.speechCheck?.let(main::removeCallbacks)
        session.speechCheck = null
        // The phone-side sources' evidence, kept before they are released.
        val backends = backendsReport(session)
        session.phone?.release()
        session.phone = null
        session.dawarich?.stop()
        session.dawarich = null
        session.players?.let { players -> control.execute { players.release() } }
        session.players = null
        // Between drives the listener reads nothing.
        NotificationFeed.enabled = false
        session.notificationsListener?.let(NotificationFeed::removeListener)
        session.notificationsListener = null
        session.callListener?.let(CallControl::removeListener)
        session.callListener = null
        stopAudio(session)
        val pipeline = session.pipeline ?: return
        session.pipeline = null
        // P11.5: no more marker queries; the files close once nothing else holds them.
        stopPoi(session)
        Navigation.vehicleFix = null
        Guide.turnListener = null
        LiveAlternatives.listener = null
        // Routes went with the dashboard; the bubbles it asked for go as the setting says.
        LiveAlternatives.unask(this)
        Traffic.listener = null
        labReport = null
        pipeline.offerListener = null
        Guide.voiceListener = null
        Guide.detach(session.handle)
        // Keep the app-side evidence before the pipeline is torn down.
        SessionController.projectionPipelineReport(pipeline.report() + backends)
        control.execute { pipeline.release() }
    }

    /** The pipeline's section of the report, then the phone-side sources'. */
    private fun projectionReport(session: Running, pipeline: ProjectionPipeline): String =
        pipeline.report() + backendsReport(session)

    /**
     * `key=value` lines from the phone-side sources the dashboard draws from: signal and
     * battery, the player list, the notification feed, speech (P8.1) and call controls.
     * Counts and levels only; each source's own report keeps names, text and numbers out
     * (spec §10). Speech names the engine's package, as docs/audio-and-speech.md asks, and nothing said.
     */
    private fun backendsReport(session: Running): String = buildString {
        session.phone?.let { append(it.report()) }
        session.players?.let { append(it.report()) }
        append(NotificationFeed.report())
        append(Speaker.report())
        append(CallControl.report())
        // P11.5a: search ahead, counts and times only.
        session.ahead?.let { append(it.report()) }
        // Counts and times only.
        session.speedLimits?.let { append(it.report()) }
        session.dawarich?.let { append(it.report(DawarichPrefs.load(this@ProjectionService).enabled)) }
        // P10: counts only; the report taken as it stopped, once it has.
        append(session.weatherReport ?: Weather.report())
    }

    /**
     * Where the dashboard's own choices go (P7.3, P7.6): ☀/☾ and Ⓟ into the saved
     * settings, one field each, and the palette in use for the next session's first
     * frame. Posted, so the settings write happens after the dashboard's lock is released
     * and never under it; each is an in-memory read and an `apply()`, as the compass's
     * orientation save is.
     */
    private fun dashboardSaves(): DashboardSaves = DashboardSaves(
        dayNight = { mode ->
            main.post {
                AppSettings.update(this) { it.copy(dayNight = mode) }
                LiveDisplay.dayNightListener?.invoke(mode)
            }
        },
        notificationsPaused = { paused ->
            main.post {
                NotificationFeed.paused = paused
                AppSettings.update(this) { it.copy(notificationsPaused = paused) }
            }
        },
        resolvedNight = { night -> main.post { AppSettings.saveLastNight(this, night) } },
    )

    /**
     * Stop from the notification, the activity, or a detach. After TLS, in the hold or a
     * projection stage, the session first stops the stream and asks the head unit to shut
     * down, so its own interface comes back; the hard release follows either the native
     * end or [SHUTDOWN_GRACE_MS].
     */
    private fun requestStop(session: Running, reason: String) {
        if (session.stopRequested) return
        val graceful = session.handle > 0 && !session.nativeFinished &&
            SessionController.stage in GRACEFUL_STAGES
        if (graceful && !session.shutdownRequested) {
            session.shutdownRequested = true
            SessionController.stopping(session.attempt, "$reason; asking the head unit to shut down")
            val handle = session.handle
            control.execute { NativeBridge.requestShutdown(handle) }
            main.postDelayed({ if (running === session) forceStop(session, "shutdown grace expired") }, SHUTDOWN_GRACE_MS)
            return
        }
        forceStop(session, reason)
    }

    private fun forceStop(session: Running, reason: String) {
        if (session.stopRequested) return
        session.stopRequested = true
        SessionController.stopping(session.attempt, reason)
        releaseIfDone(session)
    }

    /** Stops and releases the native session once it has started and is finished or stopping. */
    private fun releaseIfDone(session: Running) {
        if (session.handle <= 0 || session.releaseScheduled || !(session.nativeFinished || session.stopRequested)) return
        session.releaseScheduled = true
        SessionController.stopping(session.attempt, "releasing native session")
        stopProjection(session)
        // P7.9: the in-call component goes back to disabled with the session, so nothing
        // binds it between drives.
        if (CallControl.wanted) CallControl.setEnabled(this, false)
        session.media?.let { media ->
            session.media = null
            // Kept before the handle goes away, like the pipeline's evidence.
            SessionController.projectionMediaReport(media.report())
            control.execute { media.release() }
        }
        val handle = session.handle
        val descriptor = session.descriptor
        val labSocket = session.labSocket
        control.execute {
            // Joins the worker, which has delivered Finished before this returns.
            NativeBridge.stop(handle)
            descriptor?.close()
            labSocket?.close()
            main.post { onReleased(session) }
        }
    }

    private fun onReleased(session: Running) {
        if (running === session) running = null
        val report = session.finalReport
        // A lab-socket attempt never pins: its peer is the lab receiver, not a head unit.
        if (session.attempt.settings.armedFirstUse && session.attempt.settings.labSocket == null) {
            pinFirstUse(report)
        }
        val category = report["final_category"] ?: "CANCELLED"
        val detail = report["final_detail"] ?: "native session released without a final report"
        // Stopped from the phone (Home or the notification), a standby link waits for the button only.
        val operator = session.stopRequested || session.shutdownRequested
        endWirelessLink(session.attempt, category, report["auth_status"], operator)
        // Before finish, whose render shows Home's parked-car card.
        saveParkingSpot(session)
        SessionController.finish(session.attempt, category, detail)
        stopIfIdle()
    }

    /**
     * Tells the link behind a wireless [attempt] that its session ended as [category], or
     * never started: until then Home says "Connected wirelessly" and Connect wirelessly does
     * nothing. [operator] when it was stopped from the phone.
     */
    private fun endWirelessLink(attempt: Attempt, category: String, authStatus: String? = null, operator: Boolean = false) {
        if (!attempt.settings.wireless) return
        WirelessLink.sessionEnded(
            attempt.generation,
            StatusText.sessionEnded(category),
            operator,
            shown = StatusText.wirelessEnding(category, authStatus),
        )
    }

    /**
     * The drive is over, so the car is where it last was. A drive with no position keeps
     * the last spot rather than clearing it, and the lab receiver's made-up position is
     * never saved. Only the outcome is noted, never the place.
     */
    private fun saveParkingSpot(session: Running) {
        if (session.attempt.settings.labSocket != null) return
        val (lat, lon) = session.lastPosition ?: return
        session.lastPosition = null
        ParkingSpot.save(this, lat, lon, System.currentTimeMillis())
        SessionController.note("parking spot saved from the drive's last position")
    }

    /**
     * Trial C2 → C3: an attempt armed for first use pins the head-unit certificate it
     * accepted, once the TLS handshake completed. Later attempts require that pin unless
     * first use is explicitly armed again.
     */
    private fun pinFirstUse(report: Map<String, String>) {
        val fingerprint = TrustStore.acceptedFirstUse(report)
        if (fingerprint == null) {
            SessionController.note("first-use trust was armed; no head-unit certificate was pinned")
            return
        }
        try {
            val added = IdentityWork.trust(this).addPin(fingerprint)
            SessionController.note("head-unit certificate $fingerprint ${if (added) "pinned" else "already pinned"}")
        } catch (e: IOException) {
            SessionController.note("pinning head-unit certificate failed: $e")
        }
    }

    /** Looks up the road under the vehicle on a thread of its own, over its own handles on the maps this projection holds. */
    private fun roadLimits(app: Context): RoadLimits {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread({
                // As the routing thread: below the scene's and encoder's, which have frames to meet.
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4 * Process.THREAD_PRIORITY_LESS_FAVORABLE)
                runnable.run()
            }, "aap-speed-limit").apply { isDaemon = true }
        }
        return RoadLimits(executor) { thread ->
            SpeedLimitLookup(NearbyRoads { ObfLibrary.routingMaps(app) }, thread, SystemClock::elapsedRealtime)
        }
    }

    /**
     * Ends the projection's marker queries, search ahead and speed limit lookups, and lets go of OsmAnd's maps.
     * The thread is shut down, never interrupted: an interrupt mid-read closes the file's
     * channel, which the library shares with the connection screen's search, and keeps
     * it cached closed. A query already queued runs out and opens nothing ([ObfLibrary.sources]).
     */
    private fun stopPoi(session: Running) {
        session.ahead?.stop()
        session.ahead = null
        session.poiExecutor?.shutdown()
        session.poiExecutor = null
        session.speedLimits?.end()
        session.speedLimits = null
        MapEngine.obfMaps = null
        ObfLibrary.hold(MAPS_HOLDER, false)
    }

    private fun stopIfIdle() {
        if (running != null) return
        SessionController.removeListener(renderNotification)
        Favorites.removeListener(favoritesChanged)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        SessionController.removeListener(renderNotification)
        if (detachRegistered) unregisterReceiver(detachReceiver)
        running?.let { session ->
            // Destroyed with a live session (not the normal path): release in order.
            if (session.handle > 0 && !session.releaseScheduled) {
                val handle = session.handle
                val descriptor = session.descriptor
                val labSocket = session.labSocket
                val pipeline = session.pipeline
                val media = session.media
                val players = session.players
                session.phone?.release()
                session.dawarich?.stop()
                VoiceAssistant.stop()
                CarMic.gone(handle)
                NotificationFeed.repliesWanted = false
                Speaker.readingListener = null
                Speaker.release()
                Weather.listener = null
                Weather.choicesListener = null
                HomeAssistantPrefs.listener = null
                Weather.stop()
                stopPoi(session)
                NotificationFeed.enabled = false
                session.notificationsListener?.let(NotificationFeed::removeListener)
                session.callListener?.let(CallControl::removeListener)
                if (CallControl.wanted) CallControl.setEnabled(this, false)
                control.execute {
                    players?.release()
                    media?.release()
                    pipeline?.release()
                    NativeBridge.stop(handle)
                    descriptor?.close()
                    labSocket?.close()
                }
            }
            if (session.attempt.settings.wireless) WirelessLink.sessionEnded(session.attempt.generation, "service destroyed", operator = false)
            saveParkingSpot(session)
            SessionController.finish(session.attempt, "CANCELLED", "service destroyed")
        }
        running = null
        control.shutdown()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, ConnectionActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            // The Home card's sentence (P7), not the stage's enum name. The
            // destination's label may appear: this notification is the operator's own.
            .setContentText(notificationText())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification), getString(R.string.stop), stop,
                ).build(),
            )
            .build()
    }

    private fun notificationText(): String =
        StatusText.notification(SessionController.stage, Navigation.destination?.let(Navigation::describe))

    private fun updateNotification() {
        // Keyed on the sentence rather than the stage, since a new destination changes it
        // too; every note (a route requested or cleared among them) brings this here.
        val text = notificationText()
        if (running == null || notifiedText == text) return
        notifiedText = text
        // Without POST_NOTIFICATIONS the session continues; Stop remains in the activity.
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        /** Refreshes the projection's part of the saved report, while one projects; see [ConnectionActivity]'s `lab_report`. */
        @Volatile
        var labReport: (() -> Unit)? = null

        /** A projection's hold on OsmAnd's open maps ([ObfLibrary.hold]). */
        private const val MAPS_HOLDER = "projection"

        const val ACTION_START = "com.jw6ventures.headlink.action.START_SESSION"
        const val ACTION_STOP = "com.jw6ventures.headlink.action.STOP_SESSION"
        const val EXTRA_GENERATION = "com.jw6ventures.headlink.extra.GENERATION"

        /**
         * P11.5, debug builds only: `files/lab-poi`, "gas,food,shop", lights those POI buttons
         * when a projection starts. The emulator lab writes it (LAB_POI), as it pushes the
         * OBF files beside it, since the buttons are off at every start and never saved.
         */
        const val LAB_POI_FILE = "lab-poi"
        private const val CHANNEL_ID = "session"
        private const val NOTIFICATION_ID = 1

        /** How often the voice toggle's warning mark is brought up to date (P8.2). */
        private const val SPEECH_CHECK_MS = 1_000L

        /** How long a graceful stop may take before the session is released anyway. */
        private const val SHUTDOWN_GRACE_MS = 3_000L
        private val GRACEFUL_STAGES = setOf(Stage.READY, Stage.SETUP, Stage.PROJECTING)

        fun startIntent(context: Context, generation: Long): Intent =
            Intent(context, ProjectionService::class.java).setAction(ACTION_START).putExtra(EXTRA_GENERATION, generation)

        fun stopIntent(context: Context): Intent =
            Intent(context, ProjectionService::class.java).setAction(ACTION_STOP)
    }
}
