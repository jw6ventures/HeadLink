package com.jw6ventures.headlink

/**
 * What a reply from the card needs on the phone, besides the notification's own reply
 * action. The service reads it afresh every second while a dashboard projects, so Reply
 * goes and comes with the settings while a card is open.
 */
data class ReplyConditions(
    /** Voice input is on, and the assistant runs with this projection. */
    val voiceInput: Boolean = false,
    /** A speech model is chosen. */
    val modelChosen: Boolean = false,
    /** Reply to messages by voice: its switch, then notification access and Notifications on the dashboard. */
    val replyPart: PartState = PartState.OFF,
)

/** What a button on the card asks the service to do. Prints its kind only, never whose notification. */
sealed class NotificationCardAction {
    /** Hide the notification from the tile ([NotificationFeed.dismiss]); the phone is not touched. */
    class Dismiss(val key: String) : NotificationCardAction() {
        override fun toString(): String = "Dismiss"
    }

    /** Start a voice reply to exactly this offer ([VoiceDialog.startReply]). */
    class Reply(val to: Repliable) : NotificationCardAction() {
        override fun toString(): String = "Reply"
    }
}

/** The card as one frame draws it. Its words are drawn, never logged. */
data class NotificationCardView(
    val item: DashNotification,
    /** Its buttons, left to right ([FlexRules.cardActions]). */
    val actions: List<String>,
    /** The button a finger is resting on, or null. */
    val pressed: String?,
) {
    override fun toString(): String = "NotificationCardView(actions=$actions)"
}

/**
 * The flex tile's card for one tapped notification: which one, how long it stays, the
 * press on it, and the session's counts.
 *
 * It closes [TIMEOUT_MS] after the read of its notification ends, however that ended, or
 * after the tap when nothing was spoken. An update to the notification changes what the
 * card shows and not how long it stays.
 *
 * Pure JVM and not thread safe: [Dashboard] owns one and calls it under its lock.
 */
class NotificationCard {
    /** The notification shown, as the feed last described it; null while no card is open. */
    var item: DashNotification? = null
        private set

    /** Whether the shown notification is being read aloud now. */
    var beingRead = false
        private set

    /** When the read ended, or the tap while nothing has been read. */
    private var quietSince = 0L

    /** The target a finger came down on: one of [FlexRules.cardActions], [BODY], or null. */
    var pressed: String? = null
        private set

    private var opened = 0L
    private var timeouts = 0L
    private var backs = 0L
    private var dismissals = 0L
    private var replies = 0L

    val isOpen: Boolean
        get() = item != null

    /** A tap chose [row]; [reading] is the key being read aloud at that moment, or null. */
    fun open(row: DashNotification, reading: String?, nowMillis: Long) {
        item = row
        beingRead = row.key == reading
        quietSince = nowMillis
        pressed = null
        opened++
    }

    fun close() {
        item = null
        beingRead = false
        pressed = null
    }

    /** The feed's rows changed: the card follows its notification, and closes when that has gone. */
    fun rows(rows: List<DashNotification>) {
        val shown = item ?: return
        val now = rows.firstOrNull { it.key == shown.key }
        if (now == null) close() else item = now
    }

    /** The notification being read aloud changed to [key], or null. */
    fun reading(key: String?, nowMillis: Long) {
        val shown = item ?: return
        val now = key == shown.key
        if (beingRead && !now) quietSince = nowMillis
        beingRead = now
    }

    /** Closes the card once its time is up. */
    fun tick(nowMillis: Long) {
        if (item == null || beingRead || nowMillis - quietSince < TIMEOUT_MS) return
        close()
        timeouts++
    }

    /** A finger came down on [target], or off the card for null. */
    fun down(target: String?) {
        pressed = if (isOpen) target else null
    }

    /**
     * The finger lifted over [target]. Returns it when the press began there too, the rule
     * every button follows, else null. Back, Dismiss and Reply close the card.
     */
    fun up(target: String?): String? {
        val chosen = target?.takeIf { isOpen && it == pressed }
        pressed = null
        when (chosen) {
            FlexRules.CARD_BACK -> backs++
            FlexRules.CARD_DISMISS -> dismissals++
            FlexRules.CARD_REPLY -> replies++
            else -> return chosen
        }
        close()
        return chosen
    }

    fun cancel() {
        pressed = null
    }

    /** `key=value` counts for the session report: never an app, a sender, a key or a word. */
    fun report(): String =
        "dashboard_notification_cards=$opened dashboard_notification_card_timeouts=$timeouts " +
            "dashboard_notification_card_backs=$backs dashboard_notification_dismissals=$dismissals " +
            "dashboard_notification_card_replies=$replies"

    companion object {
        /** How long the card stays after the read ends, or after a tap that read nothing. */
        const val TIMEOUT_MS = 30_000L

        /** The card outside its buttons. */
        const val BODY = "body"
    }
}
