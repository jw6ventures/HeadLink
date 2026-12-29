package com.jw6ventures.headlink

/**
 * What the Home status card does next to its sentence (docs/phone-app.md, "Status card and the large button"). At most one per
 * state: a status with two buttons is a status the driver has to read twice. The one approved
 * exception is Show details ([Status.rawName]), which a failure has beside its action, if any.
 */
enum class StatusAction(val label: String) {
    NONE(""),
    CONNECT("Connect"),
    STOP("Stop"),
    /** Another attempt, for a refusal the operator can answer differently this time. */
    TRY_AGAIN("Try again"),
    OPEN_DIAGNOSTICS("Open Diagnostics"),
    /** Arms first-use trust for one attempt and connects, after a confirmation. */
    TRUST_AND_CONNECT("Trust and connect"),
    /** Claims an accessory that did not match the filter: still the operator's choice. */
    USE_LISTED("Use it anyway"),
    /** Opens the source identity import, for a head unit that refused the generated one. */
    IMPORT_IDENTITY("Import certificate"),
}

/** How the card is coloured: the sentence says what, the colour says whether to worry. */
enum class StatusTone { QUIET, BUSY, GOOD, PROBLEM }

/**
 * [largeButton] is what Home's large button does while idle; it is Stop otherwise. It
 * follows [action] unless the card offers something else beside a sentence that still
 * names the large button.
 *
 * [rawName] is the final category behind the card's Show details, on a failure told only by
 * its kind; null on every other status, which has no such control.
 */
class Status(
    val sentence: String,
    val action: StatusAction,
    val tone: StatusTone,
    val largeButton: StatusAction = when (action) {
        // No head unit trusted yet, or this one isn't: a plain Connect or a plug-in would
        // only fail the pin check.
        StatusAction.TRY_AGAIN, StatusAction.TRUST_AND_CONNECT -> action
        else -> StatusAction.CONNECT
    },
    val rawName: String? = null,
)

/**
 * The failures Home tells by kind, with the final categories of each (docs/phone-app.md,
 * "Status card and the large button"). The sentences name no cable and no Wi-Fi setting,
 * because most of these categories end wired and wireless attempts alike.
 */
private enum class Failure(val sentence: String, val action: StatusAction, vararg val categories: String) {
    LINK_DROPPED(
        "The connection to the car was lost", StatusAction.TRY_AGAIN,
        "IO_ERROR", "IO_EOF", "KEEPALIVE_TIMEOUT", "FLOW_CONTROL_TIMEOUT",
    ),
    CAR_SILENT(
        "The car didn't answer in time", StatusAction.TRY_AGAIN,
        "VERSION_TIMEOUT", "TLS_TIMEOUT", "AUTH_TIMEOUT", "DISCOVERY_TIMEOUT", "SETUP_TIMEOUT",
    ),
    CAR_REFUSED(
        "The car refused the connection", StatusAction.OPEN_DIAGNOSTICS,
        StatusText.PEER_ALERT, StatusText.AUTH_FAILED, "CHANNEL_REJECTED", "AV_SETUP_FAILED", "INPUT_BINDING_FAILED",
        "VIDEO_FOCUS_DENIED",
    ),
    NOT_COMPATIBLE(
        "The car and HeadLink couldn't agree on how to connect", StatusAction.OPEN_DIAGNOSTICS,
        "VERSION_UNSUPPORTED", "TLS_NO_COMMON_SUITE", "TLS_ERROR", "TLS_ALERT_LOCAL", "CAPABILITIES_INSUFFICIENT",
        "DISCOVERY_INVALID", "FRAME_INVALID", "UNEXPECTED_MESSAGE",
    ),
    USB_NOT_OPENED("The phone couldn't open the USB connection", StatusAction.TRY_AGAIN, "USB_OPEN_FAILED"),
    /** No action: Connect wirelessly is just below the card. */
    WIFI_NOT_UP("Couldn't reach the car over Wi-Fi", StatusAction.NONE, "WIRELESS_NOT_CONNECTED"),
    PHONE_FAULT(
        "HeadLink couldn't start on this phone", StatusAction.OPEN_DIAGNOSTICS,
        "FGS_START_FAILED", "NATIVE_START_FAILED", "ENCODER_FAILED", "INTERNAL_ERROR",
    ),
    /** Every category not listed above, including ones added later. */
    OTHER("The connection ended unexpectedly", StatusAction.NONE),
    ;

    companion object {
        fun of(category: String): Failure = entries.firstOrNull { category in it.categories } ?: OTHER
    }
}

/**
 * The phone's status in plain words (docs/phone-app.md, "Status card and the large button"): one sentence and at most one action
 * for the Home card, and the same sentence for the session notification.
 *
 * Pure JVM, so tools/jni-host-test holds every row of the table in docs/phone-app.md to its wording,
 * and so the notification (which [ProjectionService] builds, outside this slice) can call
 * the same builder rather than a second copy of the table.
 *
 * **The raw category stays within reach, but never in the sentence.** Before P7.7 the
 * screen's first line was `Stage: X (last completed: Y)` and the result line named the final
 * category. Diagnostics still carries both word for word. On Home a failure is told by its
 * kind, one this table does not know by a general sentence, and either has its category
 * behind Show details ([Status.rawName]).
 *
 * The destination name may appear in the sentence. It is the operator's own and is shown
 * only on the phone and in its notification, as the connection screen always showed it;
 * nothing here reaches the report.
 */
object StatusText {
    /**
     * Endings that are not failures: Stop pressed, a lab or diagnostic run reaching its
     * planned end, or the head unit closing the session (turning the vehicle off). After
     * one, Home goes back to saying what happens next rather than what just happened.
     */
    val ORDINARY_ENDINGS = setOf("-", "CANCELLED", "PROJECTION_COMPLETE", "PEER_SHUTDOWN", "HOLD_COMPLETE", "STAGE_LIMIT")

    /** The native session's final category for a certificate that failed the pin check. */
    const val CERT_POLICY = "TLS_CERT_POLICY"

    /**
     * `auth_status` for the head unit refusing the source's identity after TLS; the same
     * test [ConnectionActivity] has made since P3 to show `source_auth_rejected`.
     */
    const val AUTH_REJECTED = "-3"

    /** The native session's final category for a TLS alert the head unit sent. */
    const val PEER_ALERT = "TLS_ALERT_PEER"

    /** The native session's final category for authentication the head unit did not accept. */
    const val AUTH_FAILED = "AUTH_FAILED"

    /** The Settings switch's label, for the sentences that send the operator to it. */
    const val ALLOW_EXPIRED = "Allow an expired certificate"

    /** Home and the Phone certificate card, while the identity has expired and may not be used. */
    fun expiredUnusable(date: String): String =
        "This phone's certificate expired on $date. It can't be used unless you import a new one or turn on $ALLOW_EXPIRED"

    /** The Phone certificate card's standing warning, while an expired identity may be used. */
    fun expiredWarning(date: String): String =
        "This phone's certificate expired on $date. The car may refuse it"

    /**
     * Home's line under the status: [expiredWarning] while idle and while connecting, or null.
     * [date] is when an identity that may be used all the same expired, or null for none.
     */
    fun homeWarning(stage: Stage, date: String?): String? =
        date?.takeIf { stage < Stage.PROJECTING }?.let(::expiredWarning)

    /**
     * [stage] and [finalCategory] are [SessionController]'s; [authStatus] is the native
     * report's `auth_status`, or null. [unplugged] says the current or last attempt saw its
     * accessory detached, which is how an unplug mid-session ends (as a stop, so its
     * category alone cannot say so). [mismatch] is an armed attempt holding an accessory
     * that did not match the filter. [destination] is what the route is to, if any.
     * [identityPreparing] is the source identity still loading or passing its self-test,
     * when Connect is off and a plug-in start is held: idle says so rather than "Ready".
     * [trusted] says a head unit is pinned: with none, plugging in starts nothing on its
     * own ([AutoStart.NO_PINS]), so an idle Home says to trust one first. [refused] is
     * [SessionController.headUnitRefused]: a head unit was turned away as unknown and none
     * has connected since, so idle keeps asking whether to trust it whatever the attempts
     * after it ended as (the car re-attaching and failing some other way, mostly).
     * [unusableSince] is the day the source identity expired when the setting that allows it
     * is off: no attempt can start, so idle says that before anything else.
     * [attemptIdentityExpired] is [Attempt.identityExpired]: a refusal by the head unit then
     * also says that may be why.
     */
    @JvmOverloads
    fun of(
        stage: Stage,
        finalCategory: String,
        authStatus: String?,
        autoStart: Boolean,
        destination: String?,
        unplugged: Boolean = false,
        mismatch: Boolean = false,
        identityPreparing: Boolean = false,
        trusted: Boolean = true,
        refused: Boolean = false,
        unusableSince: String? = null,
        attemptIdentityExpired: Boolean = false,
    ): Status = when (stage) {
        Stage.IDLE -> {
            val status = if (unusableSince != null) {
                Status(expiredUnusable(unusableSince), StatusAction.IMPORT_IDENTITY, StatusTone.PROBLEM)
            } else {
                idle(finalCategory, authStatus, autoStart, unplugged, identityPreparing, trusted, refused)
            }
            if (attemptIdentityExpired && identityRefused(finalCategory, authStatus)) {
                Status(
                    "${status.sentence}. $EXPIRY_MAY_BE_WHY",
                    StatusAction.IMPORT_IDENTITY,
                    StatusTone.PROBLEM,
                    status.largeButton,
                )
            } else {
                status
            }
        }
        Stage.ARMED ->
            if (mismatch) {
                Status("A USB device is connected, but it doesn't look like a car", StatusAction.USE_LISTED, StatusTone.PROBLEM)
            } else {
                Status("Waiting for the car — plug in the USB cable", StatusAction.STOP, StatusTone.BUSY)
            }
        Stage.PERMISSION -> Status("Allow USB access on the prompt", StatusAction.NONE, StatusTone.BUSY)
        Stage.VERSION, Stage.TLS, Stage.AUTH, Stage.DISCOVERY, Stage.READY, Stage.SETUP ->
            Status("Connecting to the car…", StatusAction.STOP, StatusTone.BUSY)
        Stage.PROJECTING -> Status(projecting(destination), StatusAction.STOP, StatusTone.GOOD)
        Stage.STOPPING -> Status("Stopping…", StatusAction.NONE, StatusTone.BUSY)
    }

    /**
     * The notification's line while a session runs: the Home sentence, since the two
     * are meant to say the same thing. A session's notification only exists between
     * ARMED and IDLE, so the idle rows never reach it.
     */
    fun notification(stage: Stage, destination: String?): String =
        of(stage, "-", null, autoStart = false, destination = destination).sentence

    /** The event log's and saved reports' words for a wireless session that ended as [category]. */
    fun sessionEnded(category: String): String = "session ended: $category"

    /**
     * How the line under Connect wirelessly says a session ended: a failure by Home's
     * sentence for it, and a category with a row of its own as the log does.
     */
    fun wirelessEnding(category: String, authStatus: String?): String {
        val status = of(Stage.IDLE, category, authStatus, autoStart = false, destination = null)
        return if (status.rawName != null) status.sentence else sessionEnded(category)
    }

    private const val EXPIRY_MAY_BE_WHY = "The certificate has expired, which may be why the car refused it"

    /** The attempt ended because the head unit refused it: after TLS, or by an alert during it. */
    private fun identityRefused(category: String, authStatus: String?): Boolean =
        category == PEER_ALERT || (category == AUTH_FAILED && authStatus == AUTH_REJECTED)

    private fun projecting(destination: String?): String =
        if (destination.isNullOrBlank()) "Connected to the car" else "Connected to the car · routing to $destination"

    private fun idle(
        category: String,
        authStatus: String?,
        autoStart: Boolean,
        unplugged: Boolean,
        identityPreparing: Boolean,
        trusted: Boolean,
        refused: Boolean,
    ): Status = when {
        // An unplug ends a session as a stop, an I/O error, or a missing accessory,
        // depending on when it lands; all of them are the same thing to the driver.
        unplugged || category == "NO_ACCESSORY" -> Status("Unplugged", StatusAction.NONE, StatusTone.QUIET)
        // Connect is off until the identity is ready, so "Ready to connect" would be wrong.
        category in ORDINARY_ENDINGS && identityPreparing -> Status("Getting ready to connect…", StatusAction.NONE, StatusTone.BUSY)
        category == "USB_PERMISSION_DENIED" -> Status("USB access was refused", StatusAction.TRY_AGAIN, StatusTone.PROBLEM)
        category == AUTH_FAILED && authStatus == AUTH_REJECTED ->
            Status("The car didn't accept this phone's certificate. It may need one you import", StatusAction.IMPORT_IDENTITY, StatusTone.PROBLEM)
        // Before the endings below: the car keeps re-attaching after a refusal, and those
        // attempts end as timeouts and I/O errors that say nothing about what to do.
        refused || category == CERT_POLICY ->
            Status("This car is new to HeadLink. Tap Trust and connect to use it", StatusAction.TRUST_AND_CONNECT, StatusTone.PROBLEM)
        category in ORDINARY_ENDINGS ->
            if (!trusted) {
                Status("First time with this car? Tap Trust and connect, then plug in the USB cable", StatusAction.TRUST_AND_CONNECT, StatusTone.QUIET)
            } else if (autoStart) {
                Status("Plug in to connect", StatusAction.NONE, StatusTone.QUIET)
            } else {
                Status("Ready to connect", StatusAction.CONNECT, StatusTone.QUIET)
            }
        else -> Failure.of(category).let { Status(it.sentence, it.action, StatusTone.PROBLEM, rawName = category) }
    }

    /**
     * The route in words, "Routing to Home · 12 mi · 18 min · arrive 6:40", or
     * null with no destination and no route.
     *
     * [metres] and [seconds] are the route's, [arrival] the clock time already formatted
     * in the saved 12- or 24-hour style ([ClockFormat]), or null when
     * it is not known — the phrase is then left out rather than guessed. [waiting] is a
     * destination held for want of a position, [computing] a search in flight, and
     * [failed] a route that did not come back.
     *
     * [trafficSeconds] is live traffic's delay inside [seconds] (P9.4): "+N min traffic"
     * follows the arrival, rounded as the dashboard's trip panel rounds it
     * ([trafficLabel]), and nothing under half a minute. The figures are the dashboard's own,
     * so they are written with its [words].
     */
    @JvmOverloads
    fun routeSummary(
        destination: String?,
        waiting: Boolean,
        computing: Boolean,
        failed: Boolean,
        metres: Double?,
        seconds: Int?,
        arrival: String?,
        unit: SpeedUnit,
        words: DashboardWords,
        trafficSeconds: Int = 0,
    ): String? {
        val head = if (destination.isNullOrBlank()) "Route" else "Routing to $destination"
        return when {
            destination == null && metres == null && !computing && !failed -> null
            waiting -> "$head · waiting for a position to route from"
            computing -> "$head · finding a route…"
            failed -> "$head · no route found"
            metres == null || seconds == null -> head
            else -> buildString {
                append(head).append(" · ").append(unit.distance(metres, words)).append(" · ").append(duration(seconds, words))
                if (arrival != null) append(" · arrive ").append(arrival)
                trafficLabel(trafficSeconds, words)?.let { append(" · ").append(it) }
            }
        }
    }

    /**
     * "+7 min traffic" for [seconds] of traffic delay, or null under half a minute: the trip
     * panel's own label, so the phone and the car say the same.
     */
    fun trafficLabel(seconds: Int, words: DashboardWords): String? = Dashboard.trafficDelayLabel(seconds, words)

    /** Minutes, rounded, with hours from an hour up; under a minute says so. */
    fun duration(seconds: Int, words: DashboardWords): String {
        val minutes = (seconds.coerceAtLeast(0) + 30) / 60
        return when {
            minutes < 1 -> words[DashboardWord.DURATION_UNDER_A_MINUTE]
            minutes < 60 -> words.format(DashboardWord.DURATION_MINUTES, minutes)
            minutes % 60 == 0 -> words.format(DashboardWord.DURATION_HOURS, minutes / 60)
            else -> words.format(DashboardWord.DURATION_HOURS_MINUTES, minutes / 60, minutes % 60)
        }
    }
}

/**
 * One thing missing before a drive works (the Setup checklist): the head unit's trust
 * first, since nothing connects without it, then the order docs/phone-app.md lists them.
 * Each has exactly one button that fixes it, which [ConnectionActivity] owns; this only
 * says which are missing.
 *
 * [optional] items are listed under their own heading and do not keep Setup from saying
 * Ready: a drive works without them, and an operator who declines one has decided.
 */
enum class SetupItem(val title: String, val detail: String, val fix: String, val optional: Boolean = false) {
    NO_PINS(
        "No car trusted yet",
        "Plug the phone into the car's USB port, then tap Trust and connect.",
        "Trust and connect",
    ),
    /** The map and routes read only OsmAnd's maps, and no maps folder is chosen. */
    NO_OSMAND_MAPS(
        "No OsmAnd maps folder chosen",
        "The map and routes come from OsmAnd's map files.",
        "Choose folder",
    ),
    NOTIFICATION_ACCESS(
        "Notification access is off",
        "The car can't show what's playing or list players.",
        "Grant access",
    ),
    /**
     * P10 (docs/dashboard.md, "Weather"): Show weather is on, but Breezy Weather has not granted its
     * provider permission. Never listed with Show weather off: weather adds nothing then.
     */
    WEATHER_PERMISSION(
        "Weather permission not granted",
        "Weather is on, but Breezy Weather's data can't be read.",
        "Grant",
    ),
    LOCATION(
        "Location is off",
        "Routes start from the car's position. Allowed, the phone's own position works too.",
        "Allow location",
        optional = true,
    ),
    /** Not in the Setup list: the session's own notification, which holds its Stop. */
    SESSION_NOTIFICATIONS(
        "Notifications are blocked",
        "A session still runs, but its notification may be hidden; use Stop on Home.",
        "Allow notifications",
        optional = true,
    ),
}

object SetupCheck {
    /**
     * Whether anything the operator turned on reads notifications: media info to show
     * what is playing, the dashboard's notifications, or call controls without the adb
     * grant (their fallback is the dialer's call notification).
     */
    fun notificationAccessWanted(mediaInfo: Boolean, dashboardNotifications: Boolean, callControls: Boolean, fullCalls: Boolean): Boolean =
        mediaInfo || dashboardNotifications || (callControls && !fullCalls)

    /**
     * What is missing, required items first in [SetupItem]'s order, then the optional
     * ones; none required means Ready.
     *
     * [osmAndFolder] is whether a maps folder is chosen: the map and routes read nothing
     * else. Routing from the vehicle's own position needs no phone location, so [location]
     * is an item of its own rather than a condition of the maps one.
     *
     * [weatherWanted] is Show weather (P10) and [weatherPermission] whether Breezy
     * Weather's permission is held; the item follows notification access. Both default
     * to asking nothing, so a caller that predates P10 lists what it always did.
     */
    @JvmOverloads
    fun items(
        osmAndFolder: Boolean,
        notificationAccessWanted: Boolean,
        notificationAccess: Boolean,
        location: Boolean,
        pins: Int,
        sessionNotifications: Boolean,
        weatherWanted: Boolean = false,
        weatherPermission: Boolean = true,
    ): List<SetupItem> = buildList {
        if (pins == 0) add(SetupItem.NO_PINS)
        if (!osmAndFolder) add(SetupItem.NO_OSMAND_MAPS)
        if (notificationAccessWanted && !notificationAccess) add(SetupItem.NOTIFICATION_ACCESS)
        if (weatherWanted && !weatherPermission) add(SetupItem.WEATHER_PERMISSION)
        if (!location) add(SetupItem.LOCATION)
        if (!sessionNotifications) add(SetupItem.SESSION_NOTIFICATIONS)
    }
}
