package com.jw6ventures.headlink

/*
 * The voice assistant's conversation (spec §2.1 as amended 30 November 2026): pure types
 * and the rule-based dialog over them. No Android classes; host-tested by VoiceDialogTest.
 * Every toString names kinds and counts only, never words, names, numbers or places.
 */

/** One voice part's readiness: its switch, then what it needs. */
enum class PartState { ON, OFF, NO_PERMISSION }

data class VoiceParts(
    val destinations: PartState,
    val text: PartState,
    val call: PartState,
    val reply: PartState,
    val media: PartState,
)

/**
 * A place a voice request may route to; [metres] from the vehicle when known. Unless [match]
 * is direct, [asked] is what it stands in for, and it is never routed to without a yes or a tap.
 */
data class Place @JvmOverloads constructor(
    val label: String,
    val detail: String,
    val latitude: Double,
    val longitude: Double,
    val metres: Double?,
    val match: MatchQuality = MatchQuality.DIRECT,
    val asked: String = "",
) {
    val isDirect: Boolean get() = match == MatchQuality.DIRECT

    override fun toString(): String = "Place"
}

/** What a Navigate request searches for: all in the words the driver used. */
data class PlaceQuery(val what: String, val road: String?, val town: String?) {
    override fun toString(): String = "PlaceQuery(road=${road != null}, town=${town != null})"
}

/**
 * A dashboard notification whose own reply button the assistant may use; [revision] is the
 * offer of that button the driver confirms (NotificationFeed.reply refuses any other).
 */
data class Repliable(val key: String, val sender: String, val revision: Long) {
    override fun toString(): String = "Repliable"
}

/** What a turn of the dialog may consult: contacts, repliable notifications (newest first), favourites. */
data class VoiceWorld(val contacts: List<Contact>, val replies: List<Repliable>, val favorites: List<Place>) {
    override fun toString(): String =
        "VoiceWorld(contacts=${contacts.size}, replies=${replies.size}, favorites=${favorites.size})"
}

/** What the next listen expects, which picks the recognizer's prompt. */
enum class ListenKind { COMMAND, ANSWER, DICTATION }

sealed class VoiceAction {
    data class Route(val place: Place) : VoiceAction() {
        override fun toString(): String = "Route"
    }

    data class SendSms(val number: String, val text: String) : VoiceAction() {
        override fun toString(): String = "SendSms"
    }

    data class Reply(val key: String, val revision: Long, val text: String) : VoiceAction() {
        override fun toString(): String = "Reply"
    }

    data class Call(val number: String) : VoiceAction() {
        override fun toString(): String = "Call"
    }

    /** [action] is one of MediaControl's transport names: play, pause, next, previous. */
    data class Media(val action: String) : VoiceAction()

    data class PlaySearch(val query: String) : VoiceAction() {
        override fun toString(): String = "PlaySearch"
    }
}

enum class ActOutcome { OK, FAILED, UNCONFIRMED }

/** What the glue does after a turn's speech. */
sealed class Next {
    data class Listen(val kind: ListenKind, val extra: List<String>) : Next() {
        override fun toString(): String = "Listen($kind, extra=${extra.size})"
    }

    data class Search(val query: PlaceQuery) : Next()

    data class Act(val action: VoiceAction) : Next()

    object End : Next() {
        override fun toString(): String = "End"
    }
}

data class VoiceRow(val label: String, val detail: String) {
    override fun toString(): String = "VoiceRow"
}

/** A numbered map pin; [label] is "1".."5", matching the row order. */
data class VoicePin(val latitude: Double, val longitude: Double, val label: String) {
    override fun toString(): String = "VoicePin($label)"
}

/** What the dashboard's conversation panel shows. */
data class VoicePanelContent @JvmOverloads constructor(
    val title: String,
    val status: String? = null,
    val body: String? = null,
    val rows: List<VoiceRow> = emptyList(),
    val primary: String? = null,
    val pins: List<VoicePin> = emptyList(),
) {
    override fun toString(): String =
        "VoicePanelContent(status=${status != null}, body=${body != null}, rows=${rows.size}, " +
            "primary=${primary != null}, pins=${pins.size})"
}

/** A tap on the conversation panel or one of its pins. */
sealed class VoicePanelAction {
    data class Row(val index: Int) : VoicePanelAction()

    object Primary : VoicePanelAction() {
        override fun toString(): String = "Primary"
    }

    object Cancel : VoicePanelAction() {
        override fun toString(): String = "Cancel"
    }
}

/**
 * One turn: what to say (null for nothing), the panel (null closes it), and what follows.
 * With [mustHear], what follows may happen only once [say] has been heard to the end: the
 * read-back of a message before it can be sent, "Calling <name>" before the call. The glue
 * reports how the sentence went through [VoiceDialog.said].
 */
data class Turn @JvmOverloads constructor(
    val say: String?,
    val panel: VoicePanelContent?,
    val next: Next,
    val mustHear: Boolean = false,
) {
    override fun toString(): String = "Turn(say=${say != null}, panel=$panel, next=$next, mustHear=$mustHear)"
}

/** The exact English the assistant says and shows. */
object VoiceSay {
    /** Panel status while the microphone opens. */
    const val LISTENING_READY = "Getting ready…"

    /** Panel status once audio is flowing. */
    const val LISTENING = "Listening…"

    /** Panel status while the words are recognised or places searched. */
    const val WORKING = "One moment…"

    const val START_TITLE = "What can I do?"
    const val START_BODY = "Say: navigate to…, text…, call…, reply, or play…"
    const val DONE = "Done"
    const val SEND = "Send"
    const val GO = "Go"
    const val COMMAND_RETRY =
        "Sorry, I didn't catch that. Say navigate to a place, text or call someone, reply, or play music."
    const val COMMAND_GIVE_UP = "Sorry, I still didn't catch that."

    private const val TURN_IT_ON = "Turn it on in HeadLink's Voice input settings."
    const val OFF_DESTINATIONS = "Destinations by voice are off. Turn them on in HeadLink's Voice input settings."
    const val OFF_TEXT = "Texting by voice is off. $TURN_IT_ON"
    const val OFF_CALL = "Calling by voice is off. $TURN_IT_ON"
    const val OFF_REPLY = "Replying by voice is off. $TURN_IT_ON"
    const val OFF_MEDIA = "Media control by voice is off. $TURN_IT_ON"
    const val NEEDS_DESTINATIONS = "Destinations need OsmAnd maps. Choose the maps folder in HeadLink."
    const val NEEDS_TEXT =
        "Texting by voice needs the Contacts and SMS permissions. Allow them in HeadLink on your phone."
    const val NEEDS_CALL =
        "Calling by voice needs the Contacts and Phone permissions. Allow them in HeadLink on your phone."
    const val NEEDS_REPLY = "Replying by voice needs notification access and notifications on the dashboard."

    const val PICK_RETRY_TWO = "Sorry, which one? Say first or second."
    const val PICK_RETRY = "Sorry, which one? Say first, second, or third."
    const val DICTATE_RETRY = "Sorry, what's the message?"
    const val CONFIRM_SEND_RETRY = "Sorry. Should I send it? Say yes, change it, or cancel."
    const val CONFIRM_PLACE_RETRY = "Sorry. Should I go there? Say yes or cancel."
    const val NOT_SENT = "Message not sent."
    const val CANCELLED = "Cancelled."
    const val NOT_NAVIGATING = "OK, not navigating."
    const val ON_MAP = "numbered on the map."
    const val SAY_A_NUMBER = "Say a number, or tap one."
    const val NOT_EXACT = "not an exact match"

    const val SENDING = "Sending…"
    const val SEARCHING = "Searching…"
    const val STARTING_ROUTE = "Starting route…"
    const val SENT = "Sent."
    const val SEND_FAILED = "The message didn't send."
    const val SEND_UNCONFIRMED = "The phone hasn't confirmed the message yet."
    const val CALL_FAILED = "Couldn't place the call."
    const val CALL_NOT_ANNOUNCED = "I couldn't say who I was calling, so I didn't call."
    const val ROUTE_FAILED = "Couldn't start the route."
    const val MEDIA_FAILED = "Media control isn't available right now."
    const val PLAY_FAILED = "No music app can play that by name. Start one, then try again."
    const val NO_REPLY = "There's no message to reply to."

    /** The panel title for each media action. */
    val MEDIA_TITLES: Map<String, String> =
        mapOf("play" to "Playing", "pause" to "Paused", "next" to "Next track", "previous" to "Previous track")
}

/**
 * The assistant's counts for the session report: conversations, listens, retries, each
 * command and outcome kind, and search times. Never words, names, numbers or places.
 * Thread-safe; shaped like [MicTally].
 */
class VoiceTally {
    private val commands = sortedMapOf<String, Int>()
    private val outcomes = sortedMapOf<String, Int>()
    var conversations = 0
        private set
    var listens = 0
        private set
    var retries = 0
        private set
    var searchLastMs = 0L
        private set
    var searchMaxMs = 0L
        private set

    @Synchronized
    fun conversation() {
        conversations++
    }

    @Synchronized
    fun listened() {
        listens++
    }

    @Synchronized
    fun retried() {
        retries++
    }

    /** A command kind: navigate, text, call, reply, media, play_search, cancel or unknown. */
    @Synchronized
    fun command(key: String) {
        commands[key] = (commands[key] ?: 0) + 1
    }

    /** An outcome kind, such as sms_sent, gave_up or cancelled. */
    @Synchronized
    fun outcome(key: String) {
        outcomes[key] = (outcomes[key] ?: 0) + 1
    }

    /** How long one place search took. */
    @Synchronized
    fun searched(ms: Long) {
        searchLastMs = ms
        searchMaxMs = maxOf(searchMaxMs, ms)
    }

    @Synchronized
    fun report(): String = buildString {
        appendLine(
            "voice_conversations=$conversations voice_listens=$listens voice_retries=$retries " +
                "voice_search_last_ms=$searchLastMs voice_search_max_ms=$searchMaxMs",
        )
        appendLine("voice_commands=${joined(commands)}")
        appendLine("voice_outcomes=${joined(outcomes)}")
    }

    private fun joined(counts: Map<String, Int>): String =
        counts.entries.joinToString(",") { "${it.key}:${it.value}" }.ifEmpty { "-" }
}

/**
 * One voice conversation, from the press to the action or the end. The glue feeds it what
 * happened ([heard], [silence], [found], a panel tap, [acted]) and does what each [Turn]
 * says. Single-threaded, on the main thread.
 *
 * An answer that isn't understood, or silence, is asked again once with a retry line; a
 * second one gives up ([VoiceTally] outcome `gave_up`). Picking a place among several
 * routes at once: the pick is the confirmation, but for a place that is not a direct match,
 * which a spoken pick only asks about; a tap on it is enough. A call is placed after "Calling <name>."
 * is said, with no yes asked.
 *
 * **Messages.** One trailing `.`, `!` or `,` is trimmed from a message before it is read
 * back or sent ("I'm on my way." is sent as "I'm on my way"), since the recognizer adds a
 * full stop to most sentences; any other punctuation, `?` included, is sent as heard.
 *
 * **Numbers.** Texting uses [ContactMatch.number]. Calling asks which number whenever a
 * contact has several and none is primary or the kind asked for, since a call to the
 * wrong one can't be taken back.
 */
class VoiceDialog(
    private val parts: VoiceParts,
    /** The unit of the distances in the next turn; a change leaves what is already said and shown. */
    var unit: SpeedUnit,
    private val tally: VoiceTally,
) {
    private enum class Purpose { TEXT, CALL }

    /** Where a message goes: an SMS to a number, or a notification's own reply. */
    private sealed class Target {
        abstract val name: String

        class Sms(override val name: String, val number: String) : Target()

        class Reply(val key: String, val revision: Long, override val name: String) : Target()
    }

    private sealed class Step(val name: String) {
        open val retried: Boolean
            get() = false

        final override fun toString(): String = name

        class Command(override val retried: Boolean = false) : Step("command")

        class PickContact(
            val purpose: Purpose,
            val candidates: List<Contact>,
            val spokenName: String,
            val message: String?,
            val prefer: NumberKind?,
            val total: Int,
            override val retried: Boolean = false,
        ) : Step("pick_contact")

        class PickNumber(
            val purpose: Purpose,
            val contact: Contact,
            val message: String?,
            override val retried: Boolean = false,
        ) : Step("pick_number")

        class Dictate(val target: Target, override val retried: Boolean = false) : Step("dictate")

        class ConfirmSend(val target: Target, val message: String, override val retried: Boolean = false) :
            Step("confirm_send")

        class Searching(val query: PlaceQuery) : Step("searching")

        class PickPlace(val places: List<Place>, override val retried: Boolean = false) : Step("pick_place")

        /** [picked] from a list that already said what wasn't found. */
        class ConfirmPlace(val place: Place, val picked: Boolean = false, override val retried: Boolean = false) :
            Step("confirm_place")

        class Calling(val contact: Contact, val number: ContactNumber) : Step("calling")

        class Acting(val action: VoiceAction, val panel: VoicePanelContent) : Step("acting")

        object Done : Step("done")
    }

    private var step: Step = Step.Command()

    /** The current step's name, for notes: command, pick_contact, confirm_send, done and so on. */
    val stepName: String
        get() = step.name

    /** The kind of the last command heard ([VoiceCommand.key]), or null before one. */
    var lastCommand: String? = null
        private set

    /** The last outcome kind recorded, or null before one. */
    var lastOutcome: String? = null
        private set

    /** A sentence that must be heard to the end ([Turn.mustHear]) has not been yet. */
    private var awaitingHeard = false

    init {
        tally.conversation()
    }

    /** Opens the panel and listens for a command; says nothing. */
    fun start(): Turn {
        step = Step.Command()
        return turn(null, panelOf(step), listenOf(step))
    }

    /**
     * Opens the conversation at the dictation of a reply to [to], as Reply on a
     * notification's card asks: no "What can I do?", and no other notification considered.
     * Counted as a reply command; from here on it is the conversation "reply" starts.
     */
    fun startReply(to: Repliable): Turn {
        lastCommand = REPLY_KEY
        tally.command(REPLY_KEY)
        return gate(parts.reply, VoiceSay.OFF_REPLY, VoiceSay.NEEDS_REPLY)
            ?: ask(Step.Dictate(Target.Reply(to.key, to.revision, to.sender)))
    }

    /** The driver said [text]; [world] is what it may refer to. */
    fun heard(text: String, world: VoiceWorld): Turn = when (val s = step) {
        is Step.Command -> command(misheardText(VoiceCommands.parse(text), text, world), world)
        is Step.PickContact -> pickContact(s, VoiceAnswers.parse(text))
        is Step.PickNumber -> pickNumber(s, VoiceAnswers.parse(text))
        is Step.Dictate -> dictate(s, text)
        is Step.ConfirmSend -> confirmSend(s, VoiceAnswers.parse(text))
        is Step.PickPlace -> pickPlace(s, VoiceAnswers.parse(text))
        is Step.ConfirmPlace -> confirmPlace(s, VoiceAnswers.parse(text))
        else -> idle()
    }

    /** Nothing was said: asked again once, then given up. */
    fun silence(): Turn = if (asking(step)) unrecognized() else idle()

    /** The places a Navigate search found, best first. */
    fun found(places: List<Place>): Turn {
        val query = (step as? Step.Searching)?.query ?: return idle()
        return when (places.size) {
            0 -> {
                val road = query.road?.let { " on $it" } ?: ""
                val town = query.town?.let { " in $it" } ?: ""
                end("I couldn't find ${query.what}$road$town.", "no_match")
            }
            1 -> ask(Step.ConfirmPlace(places[0]))
            else -> ask(Step.PickPlace(places.take(MAX_PLACES)))
        }
    }

    /** A tap on panel row (or map pin) [index]; null when the step has no such row. */
    fun row(index: Int): Turn? = when (val s = step) {
        is Step.PickContact -> s.candidates.getOrNull(index)?.let { contactChosen(s.purpose, it, s.message, s.prefer) }
        is Step.PickNumber -> s.contact.numbers.getOrNull(index)?.let { numberChosen(s.purpose, s.contact, it, s.message) }
        is Step.PickPlace -> s.places.getOrNull(index)?.let(::route)
        is Step.ConfirmPlace -> if (index == 0) route(s.place) else null
        else -> null
    }

    /**
     * A tap on the panel's primary button: Send or Go; null in any other step, and null
     * for Send until the read-back has been heard to the end.
     */
    fun primary(): Turn? = when (val s = step) {
        is Step.ConfirmSend -> if (awaitingHeard) null else send(s)
        is Step.ConfirmPlace -> route(s.place)
        else -> null
    }

    /**
     * How the last turn's sentence went, for a [Turn.mustHear] turn: heard to the end, null
     * (go on with that turn); otherwise the end, with nothing sent or called. A sentence cut
     * off or never said (no engine, no Bluetooth, a call) is not a read-back.
     */
    fun said(fully: Boolean): Turn? {
        if (!awaitingHeard) return null
        awaitingHeard = false
        if (fully) return null
        return when (step) {
            is Step.ConfirmSend -> end(VoiceSay.NOT_SENT, "not_read_back")
            is Step.Calling -> end(VoiceSay.CALL_NOT_ANNOUNCED, "call_not_announced")
            else -> null
        }
    }

    /** How the action the last turn asked for went. */
    fun acted(outcome: ActOutcome): Turn {
        val ok = outcome == ActOutcome.OK
        return when (val s = step) {
            is Step.Calling -> if (ok) {
                step = Step.Done
                record("called")
                turn(null, null, Next.End)
            } else {
                end(VoiceSay.CALL_FAILED, "call_failed")
            }
            is Step.Acting -> when (val action = s.action) {
                is VoiceAction.Route ->
                    if (ok) end("Starting route to ${action.place.label}.", "routed") else end(VoiceSay.ROUTE_FAILED, "route_failed")
                is VoiceAction.SendSms -> sent(outcome, "sms")
                is VoiceAction.Reply -> when (outcome) {
                    ActOutcome.OK -> end(VoiceSay.SENT, "replied")
                    ActOutcome.FAILED -> end(VoiceSay.SEND_FAILED, "reply_failed")
                    ActOutcome.UNCONFIRMED -> end(VoiceSay.SEND_UNCONFIRMED, "reply_unconfirmed")
                }
                is VoiceAction.Call -> if (ok) end(null, "called", null) else end(VoiceSay.CALL_FAILED, "call_failed")
                is VoiceAction.Media -> if (ok) end(null, "media", s.panel) else end(VoiceSay.MEDIA_FAILED, "media_failed")
                is VoiceAction.PlaySearch ->
                    if (ok) end(null, "play_search", s.panel) else end(VoiceSay.PLAY_FAILED, "play_failed")
            }
            else -> idle()
        }
    }

    /** Something outside the dialog failed: say [say], record [outcome], end. */
    fun failed(say: String, outcome: String): Turn = end(say, outcome)

    /**
     * Ends silently and closes the panel, recording `cancelled` unless the conversation had
     * already ended (a Cancel tap while the last sentence lingers changes nothing).
     */
    fun cancel(): Turn {
        if (step !== Step.Done) record("cancelled")
        step = Step.Done
        return Turn(null, null, Next.End)
    }

    /**
     * "Next John, I'm on my way" read as the text it was: the recognizer often hears "text"
     * as "next". Only an otherwise unknown command whose first word is "next" and whose next
     * words name a contact; "next song" is media and never reaches here. A text is read back
     * before it is sent, so a wrong guess costs one "no".
     */
    private fun misheardText(cmd: VoiceCommand, text: String, world: VoiceWorld): VoiceCommand {
        if (cmd !is VoiceCommand.Unknown || world.contacts.isEmpty()) return cmd
        val w = VoiceWords(text)
        val from = VoiceText.stripFillers(w)
        if (from + 1 >= w.size || w.norm[from] != "next") return cmd
        val name = if (from + 2 < w.size && w.norm[from + 1] == "my") from + 2 else from + 1
        return if (ContactMatch.split(w, name, world.contacts).matches.isNotEmpty()) VoiceCommand.Text(w, name) else cmd
    }

    private fun command(cmd: VoiceCommand, world: VoiceWorld): Turn {
        lastCommand = cmd.key
        tally.command(cmd.key)
        return when (cmd) {
            is VoiceCommand.Cancel -> end(VoiceSay.CANCELLED, "cancelled")
            is VoiceCommand.Unknown -> unrecognized()
            is VoiceCommand.Navigate ->
                gate(parts.destinations, VoiceSay.OFF_DESTINATIONS, VoiceSay.NEEDS_DESTINATIONS) ?: navigate(cmd, world)
            is VoiceCommand.Text ->
                gate(parts.text, VoiceSay.OFF_TEXT, VoiceSay.NEEDS_TEXT)
                    ?: contactCommand(Purpose.TEXT, cmd.words, cmd.from, null, world)
            is VoiceCommand.Call ->
                gate(parts.call, VoiceSay.OFF_CALL, VoiceSay.NEEDS_CALL)
                    ?: contactCommand(Purpose.CALL, cmd.words, cmd.from, cmd.kind, world)
            is VoiceCommand.Reply -> gate(parts.reply, VoiceSay.OFF_REPLY, VoiceSay.NEEDS_REPLY) ?: reply(cmd, world)
            is VoiceCommand.Media -> gate(parts.media, VoiceSay.OFF_MEDIA, VoiceSay.OFF_MEDIA) ?: act(
                VoiceAction.Media(cmd.action),
                VoicePanelContent(VoiceSay.MEDIA_TITLES[cmd.action] ?: cmd.action),
            )
            is VoiceCommand.PlaySearch -> gate(parts.media, VoiceSay.OFF_MEDIA, VoiceSay.OFF_MEDIA)
                ?: act(VoiceAction.PlaySearch(cmd.query), VoicePanelContent("Playing ${cmd.query}"))
        }
    }

    private fun gate(state: PartState, off: String, missing: String): Turn? = when (state) {
        PartState.ON -> null
        PartState.OFF -> end(off, "part_off")
        PartState.NO_PERMISSION -> end(missing, "part_no_permission")
    }

    private fun contactCommand(purpose: Purpose, words: VoiceWords, from: Int, prefer: NumberKind?, world: VoiceWorld): Turn {
        val split = ContactMatch.split(words, from, world.contacts)
        if (split.matches.isEmpty()) return end("I couldn't find ${words.span(from, from + 1)} in your contacts.", "no_contact")
        val message = if (purpose == Purpose.TEXT) messageOf(words.tail(from + split.used)) else null
        if (split.matches.size == 1) return contactChosen(purpose, split.matches[0], message, prefer)
        val spoken = words.span(from, from + split.used)
        return ask(Step.PickContact(purpose, split.matches.take(MAX_CONTACTS), spoken, message, prefer, split.matches.size))
    }

    private fun contactChosen(purpose: Purpose, contact: Contact, message: String?, prefer: NumberKind?): Turn {
        if (contact.numbers.isEmpty()) return end("${contact.name} has no phone number.", "no_contact")
        val number = chooseNumber(purpose, contact, prefer) ?: return ask(Step.PickNumber(purpose, contact, message))
        return numberChosen(purpose, contact, number, message)
    }

    private fun chooseNumber(purpose: Purpose, contact: Contact, prefer: NumberKind?): ContactNumber? {
        val picked = ContactMatch.number(contact, prefer) ?: return null
        if (purpose == Purpose.CALL && contact.numbers.size > 1 && !picked.primary && picked.kind != prefer) return null
        return picked
    }

    private fun numberChosen(purpose: Purpose, contact: Contact, number: ContactNumber, message: String?): Turn =
        when (purpose) {
            Purpose.TEXT -> {
                val target = Target.Sms(contact.name, number.number)
                if (message != null) ask(Step.ConfirmSend(target, message)) else ask(Step.Dictate(target))
            }
            Purpose.CALL -> {
                step = Step.Calling(contact, number)
                val kind = if (contact.numbers.size > 1) ", ${number.kind.word}" else ""
                turn(
                    "Calling ${contact.name}$kind.",
                    VoicePanelContent("Calling ${contact.name}…"),
                    Next.Act(VoiceAction.Call(number.number)),
                    mustHear = true,
                )
            }
        }

    private fun reply(cmd: VoiceCommand.Reply, world: VoiceWorld): Turn {
        val w = cmd.words
        var i = cmd.from
        var target: Repliable? = null
        if (i < w.size && w.norm[i] == "to") {
            val at = i + 1
            val noName = VoiceText.longest(w, at, NO_NAME)
            i = at
            if (noName != null) {
                i = at + noName.size
            } else if (at < w.size) {
                val senders = world.replies.map { it to ContactMatch.tokens(it.sender) }
                for (k in minOf(3, w.size - at) downTo 1) {
                    val key = w.norm.subList(at, at + k)
                    val hit = senders.firstOrNull { (_, t) ->
                        (t.size >= k && t.subList(0, k) == key) || (k == 1 && t.isNotEmpty() && t.last() == key[0])
                    }
                    if (hit != null) {
                        target = hit.first
                        i = at + k
                        break
                    }
                }
                if (target == null) return end("There's no message from ${w.span(at, at + 1)} to reply to.", "no_match")
            }
        }
        val chosen = target ?: world.replies.firstOrNull() ?: return end(VoiceSay.NO_REPLY, "no_match")
        if (i < w.size && w.norm[i] in MESSAGE_LEADS) i++
        val to = Target.Reply(chosen.key, chosen.revision, chosen.sender)
        val message = messageOf(w.tail(i))
        return if (message != null) ask(Step.ConfirmSend(to, message)) else ask(Step.Dictate(to))
    }

    private fun navigate(cmd: VoiceCommand.Navigate, world: VoiceWorld): Turn {
        if (cmd.road == null && cmd.town == null) {
            val wanted = folded(cmd.what)
            world.favorites.firstOrNull { folded(it.label) == wanted }?.let { return ask(Step.ConfirmPlace(it)) }
        }
        val query = PlaceQuery(cmd.what, cmd.road, cmd.town)
        step = Step.Searching(query)
        return turn(null, VoicePanelContent(VoiceSay.SEARCHING), Next.Search(query))
    }

    private fun pickContact(s: Step.PickContact, answer: VoiceAnswer): Turn = when (answer) {
        is VoiceAnswer.Pick -> resolve(answer.index, s.candidates.size)
            ?.let { contactChosen(s.purpose, s.candidates[it], s.message, s.prefer) } ?: unrecognized()
        is VoiceAnswer.Words -> ContactMatch.pick(answer.words, s.candidates)
            ?.let { contactChosen(s.purpose, it, s.message, s.prefer) } ?: unrecognized()
        is VoiceAnswer.Cancel -> end(giveUp(s.purpose), "cancelled")
        else -> unrecognized()
    }

    private fun pickNumber(s: Step.PickNumber, answer: VoiceAnswer): Turn {
        val numbers = s.contact.numbers
        val index = when (answer) {
            is VoiceAnswer.Pick -> resolve(answer.index, numbers.size)
            is VoiceAnswer.Words -> {
                val said = core(answer.words)
                val kind = said.singleOrNull()?.let { word ->
                    VoiceCommands.KIND_WORDS[word] ?: NumberKind.entries.firstOrNull { it.word == word }
                }
                val matching = numbers.indices.filter { numbers[it].kind == kind }
                if (kind != null && matching.size == 1) matching[0] else null
            }
            is VoiceAnswer.Cancel -> return end(giveUp(s.purpose), "cancelled")
            else -> null
        }
        return index?.let { numberChosen(s.purpose, s.contact, numbers[it], s.message) } ?: unrecognized()
    }

    private fun dictate(s: Step.Dictate, text: String): Turn {
        if (VoiceAnswers.parse(text) is VoiceAnswer.Cancel) return end(VoiceSay.NOT_SENT, "cancelled")
        val message = messageOf(text) ?: return unrecognized()
        return ask(Step.ConfirmSend(s.target, message))
    }

    private fun confirmSend(s: Step.ConfirmSend, answer: VoiceAnswer): Turn = when (answer) {
        is VoiceAnswer.Yes -> send(s)
        is VoiceAnswer.Change -> ask(Step.Dictate(s.target))
        is VoiceAnswer.Cancel -> end(VoiceSay.NOT_SENT, "cancelled")
        else -> unrecognized()
    }

    private fun pickPlace(s: Step.PickPlace, answer: VoiceAnswer): Turn = when (answer) {
        is VoiceAnswer.Pick -> resolve(answer.index, s.places.size)?.let { picked(s.places[it]) } ?: unrecognized()
        is VoiceAnswer.Words -> {
            val said = core(answer.words)
            val named = if (said.isEmpty()) null else s.places.filter { ContactMatch.tokens(it.label).containsAll(said) }.singleOrNull()
            named?.let(::picked) ?: unrecognized()
        }
        is VoiceAnswer.Cancel -> end(VoiceSay.NOT_NAVIGATING, "cancelled")
        else -> unrecognized()
    }

    /** A place picked by voice: said to be inexact in passing, so asked about before the route starts. */
    private fun picked(place: Place): Turn = if (place.isDirect) route(place) else ask(Step.ConfirmPlace(place, picked = true))

    private fun confirmPlace(s: Step.ConfirmPlace, answer: VoiceAnswer): Turn = when (answer) {
        is VoiceAnswer.Yes -> route(s.place)
        is VoiceAnswer.Change, is VoiceAnswer.Cancel -> end(VoiceSay.NOT_NAVIGATING, "cancelled")
        else -> unrecognized()
    }

    private fun send(s: Step.ConfirmSend): Turn {
        val action = when (val target = s.target) {
            is Target.Sms -> VoiceAction.SendSms(target.number, s.message)
            is Target.Reply -> VoiceAction.Reply(target.key, target.revision, s.message)
        }
        return act(action, VoicePanelContent(VoiceSay.SENDING))
    }

    private fun route(place: Place): Turn = act(VoiceAction.Route(place), VoicePanelContent(VoiceSay.STARTING_ROUTE))

    private fun act(action: VoiceAction, panel: VoicePanelContent): Turn {
        step = Step.Acting(action, panel)
        return turn(null, panel, Next.Act(action))
    }

    private fun sent(outcome: ActOutcome, kind: String): Turn = when (outcome) {
        ActOutcome.OK -> end(VoiceSay.SENT, "${kind}_sent")
        ActOutcome.FAILED -> end(VoiceSay.SEND_FAILED, "${kind}_failed")
        ActOutcome.UNCONFIRMED -> end(VoiceSay.SEND_UNCONFIRMED, "${kind}_unconfirmed")
    }

    /** Enters [next] and asks its question. A message's read-back must be heard before it can be sent. */
    private fun ask(next: Step): Turn {
        step = next
        return turn(promptOf(next), panelOf(next), listenOf(next), mustHear = next is Step.ConfirmSend)
    }

    /** Not understood: once more with the retry line, then the give-up line. */
    private fun unrecognized(): Turn {
        val s = step
        if (s.retried) return end(giveUpLine(s), "gave_up")
        val again = again(s)
        step = again
        tally.retried()
        return turn(retryLine(again), panelOf(again), listenOf(again))
    }

    private fun end(say: String?, outcome: String, panel: VoicePanelContent? = say?.let { VoicePanelContent(it) }): Turn {
        step = Step.Done
        record(outcome)
        return turn(say, panel, Next.End)
    }

    /** A call that does not fit the step: nothing to do. */
    private fun idle(): Turn = Turn(null, null, Next.End)

    private fun record(outcome: String) {
        lastOutcome = outcome
        tally.outcome(outcome)
    }

    private fun turn(say: String?, panel: VoicePanelContent?, next: Next, mustHear: Boolean = false): Turn {
        if (next is Next.Listen) tally.listened()
        awaitingHeard = mustHear && say != null
        return Turn(say, panel, next, awaitingHeard)
    }

    private fun asking(s: Step): Boolean = s is Step.Command || s is Step.PickContact || s is Step.PickNumber ||
        s is Step.Dictate || s is Step.ConfirmSend || s is Step.PickPlace || s is Step.ConfirmPlace

    private fun again(s: Step): Step = when (s) {
        is Step.Command -> Step.Command(retried = true)
        is Step.PickContact -> Step.PickContact(s.purpose, s.candidates, s.spokenName, s.message, s.prefer, s.total, retried = true)
        is Step.PickNumber -> Step.PickNumber(s.purpose, s.contact, s.message, retried = true)
        is Step.Dictate -> Step.Dictate(s.target, retried = true)
        is Step.ConfirmSend -> Step.ConfirmSend(s.target, s.message, retried = true)
        is Step.PickPlace -> Step.PickPlace(s.places, retried = true)
        is Step.ConfirmPlace -> Step.ConfirmPlace(s.place, s.picked, retried = true)
        else -> s
    }

    private fun promptOf(s: Step): String? = when (s) {
        is Step.PickContact -> {
            val found = if (s.total > MAX_CONTACTS) "I found ${s.total} contacts named ${s.spokenName}. " else ""
            "${found}Which ${s.spokenName}? ${orList(s.candidates.map { it.name })}?"
        }
        is Step.PickNumber -> "Which number for ${s.contact.name}? ${orList(numberWords(s.contact))}?"
        is Step.Dictate -> when (val target = s.target) {
            is Target.Sms -> "What's the message for ${target.name}?"
            is Target.Reply -> "What's your reply to ${target.name}?"
        }
        is Step.ConfirmSend -> "I heard: ${s.message}. Ready to send to ${s.target.name}?"
        is Step.PickPlace -> PlaceWording.pick(s.places, unit)
        is Step.ConfirmPlace -> PlaceWording.confirm(s.place, s.picked, unit)
        else -> null
    }

    private fun panelOf(s: Step): VoicePanelContent? = when (s) {
        is Step.Command -> VoicePanelContent(VoiceSay.START_TITLE, body = VoiceSay.START_BODY, primary = VoiceSay.DONE)
        is Step.PickContact -> VoicePanelContent(
            "Which ${s.spokenName}?",
            rows = s.candidates.map { c -> VoiceRow(c.name, c.numbers.map { it.kind.word }.distinct().joinToString(", ")) },
        )
        is Step.PickNumber -> VoicePanelContent(
            "Which number for ${s.contact.name}?",
            rows = s.contact.numbers.map { VoiceRow(it.kind.word.replaceFirstChar { c -> c.uppercase() }, it.number) },
        )
        is Step.Dictate -> when (val target = s.target) {
            is Target.Sms -> VoicePanelContent("Message for ${target.name}", primary = VoiceSay.DONE)
            is Target.Reply -> VoicePanelContent("Reply to ${target.name}", primary = VoiceSay.DONE)
        }
        is Step.ConfirmSend -> VoicePanelContent("Send to ${s.target.name}?", body = s.message, primary = VoiceSay.SEND)
        is Step.PickPlace -> VoicePanelContent(
            "Which one?",
            rows = s.places.mapIndexed { i, place -> VoiceRow("${i + 1}. ${place.label}", PlaceWording.detail(place, unit)) },
            pins = s.places.mapIndexed { i, place -> VoicePin(place.latitude, place.longitude, "${i + 1}") },
        )
        is Step.ConfirmPlace -> VoicePanelContent(
            "Go to ${s.place.label}?",
            rows = listOf(VoiceRow(s.place.label, PlaceWording.detail(s.place, unit))),
            primary = VoiceSay.GO,
            pins = listOf(VoicePin(s.place.latitude, s.place.longitude, "1")),
        )
        else -> null
    }

    private fun listenOf(s: Step): Next = when (s) {
        is Step.Command -> Next.Listen(ListenKind.COMMAND, emptyList())
        is Step.PickContact -> Next.Listen(ListenKind.ANSWER, s.candidates.map { it.name })
        is Step.PickNumber -> Next.Listen(ListenKind.ANSWER, s.contact.numbers.map { it.kind.word }.distinct())
        is Step.Dictate -> Next.Listen(ListenKind.DICTATION, emptyList())
        is Step.PickPlace -> Next.Listen(ListenKind.ANSWER, s.places.map { it.label })
        is Step.ConfirmSend, is Step.ConfirmPlace -> Next.Listen(ListenKind.ANSWER, emptyList())
        else -> Next.End
    }

    private fun retryLine(s: Step): String = when (s) {
        is Step.PickContact -> pickRetry(s.candidates.size)
        is Step.PickNumber -> pickRetry(s.contact.numbers.size)
        is Step.Dictate -> VoiceSay.DICTATE_RETRY
        is Step.ConfirmSend -> VoiceSay.CONFIRM_SEND_RETRY
        is Step.PickPlace -> "Sorry, which one? Say a number from one to ${NUMBER_WORDS[s.places.size - 1]}."
        is Step.ConfirmPlace -> VoiceSay.CONFIRM_PLACE_RETRY
        else -> VoiceSay.COMMAND_RETRY
    }

    private fun giveUpLine(s: Step): String = when (s) {
        is Step.PickContact -> giveUp(s.purpose)
        is Step.PickNumber -> giveUp(s.purpose)
        is Step.Dictate, is Step.ConfirmSend -> VoiceSay.NOT_SENT
        is Step.PickPlace, is Step.ConfirmPlace -> VoiceSay.NOT_NAVIGATING
        else -> VoiceSay.COMMAND_GIVE_UP
    }

    private fun giveUp(purpose: Purpose): String = if (purpose == Purpose.TEXT) VoiceSay.NOT_SENT else VoiceSay.CANCELLED

    private fun pickRetry(count: Int): String = if (count == 2) VoiceSay.PICK_RETRY_TWO else VoiceSay.PICK_RETRY

    /** Each number's kind as said, with its last four digits when the kind appears twice. */
    private fun numberWords(contact: Contact): List<String> = contact.numbers.map { n ->
        if (contact.numbers.count { it.kind == n.kind } > 1) {
            "${n.kind.word} ending in ${n.number.filter { it.isDigit() }.takeLast(4).toList().joinToString(" ")}"
        } else {
            n.kind.word
        }
    }

    private companion object {
        const val MAX_CONTACTS = 3
        const val MAX_PLACES = 5

        /** [VoiceCommand.Reply]'s key, for a reply that was tapped rather than said. */
        const val REPLY_KEY = "reply"
        val NUMBER_WORDS = listOf("one", "two", "three", "four", "five")
        val NO_NAME = listOf("that", "it", "them", "the message", "the last message").map { VoiceWords.phrase(it) }
        val MESSAGE_LEADS = setOf("saying", "that", "with")

        /** "A", "A or B", or "A, B, or C". */
        fun orList(items: List<String>): String = when (items.size) {
            0 -> ""
            1 -> items[0]
            2 -> "${items[0]} or ${items[1]}"
            else -> items.dropLast(1).joinToString(", ") + ", or " + items.last()
        }

        fun folded(text: String): String = AddressText.fold(text).trim()

        /** A message as sent: trimmed, less one trailing `.`, `!` or `,`; null when no words are left. */
        fun messageOf(text: String): String? {
            var t = text.trim()
            if (t.isNotEmpty() && t.last() in ".!,") t = t.dropLast(1).trimEnd()
            return if (VoiceWords(t).size == 0) null else t
        }

        /** An answer's words less leading fillers and a trailing "please". */
        fun core(words: VoiceWords): List<String> {
            val from = VoiceText.stripFillers(words)
            return words.norm.subList(from, VoiceText.endWithoutPlease(words, from))
        }

        /** A picked index within [size]; -1 is the last. */
        fun resolve(index: Int, size: Int): Int? = (if (index == -1) size - 1 else index).takeIf { it in 0 until size }
    }
}
