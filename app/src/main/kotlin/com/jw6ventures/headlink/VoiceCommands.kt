package com.jw6ventures.headlink

/*
 * The voice assistant's words (spec §2.1 as amended 30 November 2026): what the driver
 * said, read as a command or as an answer to the dialog's question, and the prompt that
 * tells the recognizer which words to expect. Pure Kotlin with no Android classes;
 * host-tested by VoiceCommandsTest. Every toString names kinds and counts only.
 */

/**
 * One utterance split into words. [orig] keeps each whitespace token as heard (case and
 * punctuation); [norm] is the same token folded ([AddressText.fold]), lower case, with
 * everything but letters, digits and `'` removed. A token whose [norm] is empty (a lone
 * dash, say) is dropped from both lists, so an index means the same word in each.
 */
class VoiceWords(text: String) {
    val orig: List<String>
    val norm: List<String>

    init {
        val o = ArrayList<String>()
        val n = ArrayList<String>()
        for (token in text.split(WHITESPACE)) {
            if (token.isEmpty()) continue
            val folded = normalize(token)
            if (folded.isEmpty()) continue
            o.add(token)
            n.add(folded)
        }
        orig = o
        norm = n
    }

    val size: Int
        get() = norm.size

    /**
     * The words from [from] to the end as heard, for a message: a first word "that" or
     * "saying" is dropped and leading `,.:;-` and spaces are trimmed. Trailing punctuation
     * is kept; the dialog decides what to trim before sending.
     */
    fun tail(from: Int): String {
        var start = from.coerceAtLeast(0)
        if (start >= size) return ""
        if (norm[start] == "that" || norm[start] == "saying") start++
        if (start >= size) return ""
        return orig.subList(start, size).joinToString(" ").trimStart { it in LEADING || it.isWhitespace() }
    }

    /** The words in [from, until) as heard, joined, with punctuation trimmed from both ends. */
    fun span(from: Int, until: Int): String {
        val a = from.coerceIn(0, size)
        val b = until.coerceIn(a, size)
        return orig.subList(a, b).joinToString(" ").trim { it in EDGE || it.isWhitespace() }
    }

    /** Whether [phrase] (already normalized words) is at [at]. */
    fun startsWith(phrase: List<String>, at: Int): Boolean =
        at >= 0 && at + phrase.size <= size && norm.subList(at, at + phrase.size) == phrase

    override fun toString(): String = "VoiceWords($size)"

    companion object {
        private val WHITESPACE = Regex("\\s+")
        private const val LEADING = ",.:;-"
        private const val EDGE = ",.:;-!?\"()"

        /** One token as [norm] holds it. */
        fun normalize(token: String): String =
            AddressText.fold(token).lowercase().filter { it.isLetterOrDigit() || it == '\'' }

        /** A phrase written in this file, split and normalized the way an utterance is. */
        fun phrase(text: String): List<String> = VoiceWords(text).norm
    }
}

/** Words that may lead any utterance and carry no meaning. */
object VoiceText {
    private val FILLERS = listOf(
        "hey", "ok", "okay", "please", "headlink", "can you", "could you", "would you",
        "i want to", "i'd like to", "i need to",
    ).map { VoiceWords.phrase(it) }

    /**
     * The index of the first word after the leading fillers ("hey", "okay", "can you"...),
     * stripped repeatedly. A filler is only stripped while words remain after it, so a lone
     * "okay" is still there to be read as a yes.
     */
    fun stripFillers(w: VoiceWords): Int {
        var i = 0
        var filler = FILLERS.firstOrNull { w.startsWith(it, i) && i + it.size < w.size }
        while (filler != null) {
            i += filler.size
            filler = FILLERS.firstOrNull { w.startsWith(it, i) && i + it.size < w.size }
        }
        return i
    }

    /** The end of [w] after one trailing "please", kept when nothing before [from] would remain. */
    internal fun endWithoutPlease(w: VoiceWords, from: Int): Int =
        if (w.size - from >= 2 && w.norm[w.size - 1] == "please") w.size - 1 else w.size

    /** The longest of [phrases] at [at], or null. */
    internal fun longest(w: VoiceWords, at: Int, phrases: List<List<String>>): List<String>? =
        phrases.filter { w.startsWith(it, at) }.maxByOrNull { it.size }
}

/** A command the driver gave. Every toString names the kind only, never the words. */
sealed class VoiceCommand {
    /** The kind for notes and the tally: navigate, text, call, reply, media, play_search, cancel, unknown. */
    abstract val key: String

    /** Route somewhere: [what] near [road] in [town], all as the driver said them. */
    data class Navigate(val what: String, val road: String?, val town: String?) : VoiceCommand() {
        override val key: String get() = "navigate"

        override fun toString(): String = "Navigate(road=${road != null}, town=${town != null})"
    }

    /** Text someone: the contact's name, then perhaps the message, start at [from]. */
    class Text(val words: VoiceWords, val from: Int) : VoiceCommand() {
        override val key: String get() = "text"

        override fun toString(): String = "Text"
    }

    /** Call someone named from [from] to the end of [words]; a trailing number kind is already removed into [kind]. */
    class Call(val words: VoiceWords, val from: Int, val kind: NumberKind?) : VoiceCommand() {
        override val key: String get() = "call"

        override fun toString(): String = "Call(kind=$kind)"
    }

    /** Reply to a notification; what follows [from] may name the sender and hold the message. */
    class Reply(val words: VoiceWords, val from: Int) : VoiceCommand() {
        override val key: String get() = "reply"

        override fun toString(): String = "Reply"
    }

    /** [action] is one of MediaControl's transport names: play, pause, next, previous. */
    data class Media(val action: String) : VoiceCommand() {
        override val key: String get() = "media"
    }

    /** Ask the playing app to search for [query] and play it. */
    data class PlaySearch(val query: String) : VoiceCommand() {
        override val key: String get() = "play_search"

        override fun toString(): String = "PlaySearch"
    }

    object Cancel : VoiceCommand() {
        override val key: String get() = "cancel"

        override fun toString(): String = "Cancel"
    }

    object Unknown : VoiceCommand() {
        override val key: String get() = "unknown"

        override fun toString(): String = "Unknown"
    }
}

/** Reads one utterance as a [VoiceCommand]; rule-based, English only. */
object VoiceCommands {
    private fun phrases(vararg texts: String): List<List<String>> = texts.map { VoiceWords.phrase(it) }

    private fun table(vararg texts: String): Set<String> = texts.map { VoiceWords.phrase(it).joinToString(" ") }.toSet()

    // Whisper often writes a lone "cancel" as "cancelled".
    private val CANCEL = table("cancel", "cancelled", "canceled", "stop", "never mind", "nevermind", "forget it", "quit", "exit")

    private val MEDIA: Map<String, String> = buildMap {
        table("play", "resume", "play music", "resume music", "unpause", "continue", "start music", "play the music")
            .forEach { put(it, "play") }
        table("pause", "pause music", "pause the music", "stop music", "stop the music", "stop playing")
            .forEach { put(it, "pause") }
        table("next", "next song", "next track", "skip", "skip song", "skip this song", "skip track")
            .forEach { put(it, "next") }
        table("previous", "previous song", "previous track", "go back", "back", "last song")
            .forEach { put(it, "previous") }
    }

    private val NAVIGATE = phrases(
        "navigate to", "navigate", "get directions to", "give me directions to", "directions to", "take me to",
        "take me", "drive to", "go to", "route to", "find me", "find", "where is",
    )
    private val NEAREST = phrases("the nearest", "nearest", "the closest", "closest")
    private val ARTICLES = setOf("the", "a", "an")
    private val TEXT = phrases(
        "send a text message to", "send a text to", "send text to", "send a message to", "send message to",
        "text message", "message", "text", "tell",
    )
    private val CALL = phrases("call", "phone", "dial", "ring")
    private val REPLY = phrases("reply", "respond")
    private val KIND_LEADS = setOf("on", "at", "his", "her", "their")

    /** The number kind each word names, for "call mom on mobile" and the dialog's number question. */
    val KIND_WORDS: Map<String, NumberKind> = mapOf(
        "mobile" to NumberKind.MOBILE, "cell" to NumberKind.MOBILE, "cellphone" to NumberKind.MOBILE,
        "home" to NumberKind.HOME, "work" to NumberKind.WORK, "office" to NumberKind.WORK,
    )

    /**
     * Fillers are stripped first; then the rest, without a trailing "please" (Text and Reply
     * keep it as part of the message), is read in this order: cancel or a media word as the
     * whole utterance, "play <name>", navigate, text, call, reply. Anything else is [VoiceCommand.Unknown].
     */
    fun parse(text: String): VoiceCommand {
        val w = VoiceWords(text)
        val from = VoiceText.stripFillers(w)
        val end = VoiceText.endWithoutPlease(w, from)
        if (from >= end) return VoiceCommand.Unknown
        val whole = w.norm.subList(from, end).joinToString(" ")
        if (whole in CANCEL) return VoiceCommand.Cancel
        MEDIA[whole]?.let { return VoiceCommand.Media(it) }
        if (w.norm[from] == "play" && end - from >= 2) return VoiceCommand.PlaySearch(w.span(from + 1, end))
        VoiceText.longest(w, from, NAVIGATE)?.let { return navigate(w, from + it.size, end) }
        VoiceText.longest(w, from, TEXT)?.let { lead ->
            var i = from + lead.size
            if (i < w.size && w.norm[i] == "to") i++
            // "Text my wife", "message my mom": the name follows "my".
            if (i + 1 < w.size && w.norm[i] == "my") i++
            return if (i >= w.size) VoiceCommand.Unknown else VoiceCommand.Text(w, i)
        }
        VoiceText.longest(w, from, CALL)?.let { return call(w, from + it.size, end) }
        VoiceText.longest(w, from, REPLY)?.let { return VoiceCommand.Reply(w, from + it.size) }
        return VoiceCommand.Unknown
    }

    private fun navigate(w: VoiceWords, start: Int, end: Int): VoiceCommand {
        var i = start
        VoiceText.longest(w, i, NEAREST)?.let { i += it.size }
        if (i < end && w.norm[i] in ARTICLES) i++
        var rest = end
        var town: String? = null
        for (t in end - 1 downTo i + 1) {
            if ((w.norm[t] == "in" || w.norm[t] == "near") && end - t - 1 in 1..3) {
                town = w.span(t + 1, end)
                rest = t
                break
            }
        }
        var road: String? = null
        var whatEnd = rest
        for (j in rest - 1 downTo i + 1) {
            if ((w.norm[j] == "on" || w.norm[j] == "along") && rest - j - 1 in 1..4) {
                road = w.span(j + 1, rest)
                whatEnd = j
                break
            }
        }
        val what = w.span(i, whatEnd)
        if (what.isEmpty()) return VoiceCommand.Unknown
        return VoiceCommand.Navigate(what, road?.ifEmpty { null }, town?.ifEmpty { null })
    }

    private fun call(w: VoiceWords, lead: Int, end: Int): VoiceCommand {
        // "Call my mom": the name follows "my".
        val from = if (lead + 1 < end && w.norm[lead] == "my") lead + 1 else lead
        var nameEnd = end
        var kind: NumberKind? = null
        // A trailing kind counts only when a name is left before it, so "call home" can still be a contact.
        val found = if (end - 1 > from) KIND_WORDS[w.norm[end - 1]] else null
        if (found != null) {
            var cut = end - 1
            if (cut - 1 > from && w.norm[cut - 1] in KIND_LEADS) cut--
            kind = found
            nameEnd = cut
        }
        if (nameEnd <= from) return VoiceCommand.Unknown
        val words = if (nameEnd == w.size) w else VoiceWords(w.orig.subList(0, nameEnd).joinToString(" "))
        return VoiceCommand.Call(words, from, kind)
    }
}

/** An answer to one of the dialog's questions. */
sealed class VoiceAnswer {
    object Yes : VoiceAnswer() {
        override fun toString(): String = "Yes"
    }

    object Change : VoiceAnswer() {
        override fun toString(): String = "Change"
    }

    object Cancel : VoiceAnswer() {
        override fun toString(): String = "Cancel"
    }

    /** The [index]th choice from 0; -1 means the last, which the caller resolves. */
    data class Pick(val index: Int) : VoiceAnswer()

    /** Anything else, for matching against names or labels, or as a message. */
    class Words(val words: VoiceWords) : VoiceAnswer() {
        override fun toString(): String = "Words(${words.size})"
    }
}

/** Reads one utterance as a [VoiceAnswer]. */
object VoiceAnswers {
    private fun table(vararg texts: String): Set<String> = texts.map { VoiceWords.phrase(it).joinToString(" ") }.toSet()

    private val YES = table(
        "yes", "yeah", "yep", "yup", "sure", "ok", "okay", "send", "send it", "yes send it", "yes send", "yes please",
        "correct", "that's right", "go", "go ahead", "do it", "right", "sounds good",
    )
    private val CHANGE = table(
        "no", "nope", "change", "change it", "no change it", "change the message", "no change", "edit", "redo", "try again",
    )
    private val CANCEL = table(
        "cancel", "cancelled", "canceled", "cancel it", "stop", "never mind", "nevermind", "forget it", "don't send",
        "do not send", "no cancel", "quit",
    )

    /** A first word that is a yes, so "Yes, and this" (whisper's "Yes, send it") still counts. */
    private val YES_LEADS = setOf("yes", "yeah", "yep", "yup")

    /**
     * The only words that may follow a leading yes for it to stay a yes: "send it" and what
     * whisper writes for it ("and this", "and it"), "go ahead", "please", "do it". Anything
     * else ("yes, hold off", "yes, but wait") is not understood and asked again, since a yes
     * here sends a message or starts a route.
     */
    private val AFTER_YES = setOf(
        "send", "it", "and", "this", "that", "go", "ahead", "do", "please", "sure", "ok", "okay", "right", "now",
    )
    private val PICKS: Map<String, Int> = buildMap {
        val forms = listOf(
            Triple("first", "one", "1"), Triple("second", "two", "2"), Triple("third", "three", "3"),
            Triple("fourth", "four", "4"), Triple("fifth", "five", "5"),
        )
        forms.forEachIndexed { index, (ordinal, cardinal, digit) ->
            for (form in listOf(
                ordinal, cardinal, digit, "the $ordinal", "the $ordinal one", "$ordinal one", "number $cardinal", "number $digit",
            )) {
                put(form, index)
            }
        }
        for (form in listOf("last", "the last", "the last one", "last one")) put(form, -1)
    }

    /**
     * Fillers and a trailing "please" are stripped, then the whole utterance is compared. An
     * utterance that starts with a yes followed only by [AFTER_YES] words is a yes too: the
     * recognizer often mishears what follows ("Yes, send it" as "Yes, and this").
     */
    fun parse(text: String): VoiceAnswer {
        val w = VoiceWords(text)
        val from = VoiceText.stripFillers(w)
        val end = VoiceText.endWithoutPlease(w, from)
        val words = w.norm.subList(from, end)
        val whole = words.joinToString(" ")
        return when {
            whole in YES -> VoiceAnswer.Yes
            whole in CHANGE -> VoiceAnswer.Change
            whole in CANCEL -> VoiceAnswer.Cancel
            whole in PICKS -> VoiceAnswer.Pick(PICKS.getValue(whole))
            words.firstOrNull() in YES_LEADS && words.drop(1).all { it in AFTER_YES || it in YES_LEADS } -> VoiceAnswer.Yes
            else -> VoiceAnswer.Words(w)
        }
    }
}

/**
 * The recognizer's prompt for the next listen: the words it should expect. (Named apart
 * from [VoicePrompt], the turn-prompt sentence.)
 */
object VoiceListenPrompt {
    private const val COMMAND = "Navigate to, text, call, reply, play, pause, next song."
    private const val ANSWER = "Yes. No, change it. Cancel. First, second, third."

    /**
     * The prompt for [kind]: [contactNames] then the commands, or [extra] (the names or
     * places being chosen between) then the answers; null for dictation, which should not be
     * steered. The names go first: a prompt ending in names made whisper drop the first
     * words heard ("Text John, I'm on my way" as "I'm on my way"). Names are cut at a name
     * boundary so the whole is at most [WhisperEngine.MAX_PROMPT] characters.
     */
    fun build(kind: ListenKind, extra: List<String>, contactNames: List<String>): String? {
        val (names, fixed) = when (kind) {
            ListenKind.COMMAND -> contactNames to COMMAND
            ListenKind.ANSWER -> extra to ANSWER
            ListenKind.DICTATION -> return null
        }
        val room = WhisperEngine.MAX_PROMPT - fixed.length - 2
        val kept = StringBuilder()
        for (name in names) {
            val add = if (kept.isEmpty()) name else ", $name"
            if (kept.length + add.length > room) break
            kept.append(add)
        }
        return if (kept.isEmpty()) fixed else "$kept. $fixed"
    }
}
