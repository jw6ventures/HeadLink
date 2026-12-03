package com.jw6ventures.headlink

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone

/*
 * Contacts for the voice assistant (spec §2.1 as amended 30 November 2026): the pure
 * types and matching first, host-tested by VoiceCommandsTest; then the Android loader,
 * the only part that touches Android classes. Contacts are read on the phone for one
 * request, held in memory only, and never saved, logged or reported.
 */

/** A phone number's kind as the driver says it. */
enum class NumberKind(val word: String) { MOBILE("mobile"), HOME("home"), WORK("work"), OTHER("other") }

data class ContactNumber(val number: String, val kind: NumberKind, val primary: Boolean) {
    override fun toString(): String = "ContactNumber($kind, primary=$primary)"
}

/** A contact read on the phone for one voice request; never saved or reported. */
data class Contact(val name: String, val numbers: List<ContactNumber>, val starred: Boolean) {
    override fun toString(): String = "Contact(numbers=${numbers.size}, starred=$starred)"
}

/** Finds the contact a spoken name means, and which of its numbers to use. */
object ContactMatch {
    /** A name's words: folded, lower case, split at anything but a letter or digit. */
    fun tokens(name: String): List<String> {
        val out = ArrayList<String>()
        val word = StringBuilder()
        for (c in AddressText.fold(name).lowercase()) {
            if (c.isLetterOrDigit()) {
                word.append(c)
            } else if (word.isNotEmpty()) {
                out.add(word.toString())
                word.setLength(0)
            }
        }
        if (word.isNotEmpty()) out.add(word.toString())
        return out
    }

    /** The contacts a name matched, and how many words of the utterance the name [used]. */
    data class Split(val matches: List<Contact>, val used: Int) {
        override fun toString(): String = "Split(matches=${matches.size}, used=$used)"
    }

    /**
     * The contacts named by the words at [from]: the longest key of up to 4 words that
     * matches anyone wins. A key matches a whole name, a first or last name (one word), or
     * a name's first words. Failing an exact hit, one word matches a first name one letter
     * off ("Jon" for "John") when the longer of the two has at least 4 letters, so "Al"
     * never becomes "Ali". When some names equal the key exactly, only those are kept.
     * Starred contacts first, then by name.
     */
    fun split(words: VoiceWords, from: Int, contacts: List<Contact>): Split {
        val remaining = words.size - from
        if (from < 0 || remaining <= 0) return Split(emptyList(), 0)
        val named = contacts.map { it to tokens(it.name) }
        for (k in minOf(4, remaining) downTo 1) {
            val key = words.norm.subList(from, from + k)
            var matches = named.filter { (_, t) ->
                t == key ||
                    (k == 1 && t.isNotEmpty() && (t.first() == key[0] || t.last() == key[0])) ||
                    (k >= 2 && t.size >= k && t.subList(0, k) == key)
            }
            if (matches.isEmpty() && k == 1) {
                val heard = key[0]
                matches = named.filter { (_, t) ->
                    t.isNotEmpty() && maxOf(heard.length, t[0].length) >= 4 && distance(heard, t[0]) <= 1
                }
            }
            if (matches.isEmpty()) continue
            val full = matches.filter { (_, t) -> t == key }
            if (full.isNotEmpty()) matches = full
            return Split(matches.map { it.first }.sortedWith(ORDER), k)
        }
        return Split(emptyList(), 0)
    }

    /** The one candidate whose name holds every word of [words], else null. */
    fun pick(words: VoiceWords, candidates: List<Contact>): Contact? {
        if (words.size == 0) return null
        return candidates.filter { tokens(it.name).containsAll(words.norm) }.singleOrNull()
    }

    /**
     * The number to use without asking, or null to ask: the one of kind [prefer], else the
     * primary, else the only one, else the only mobile.
     */
    fun number(contact: Contact, prefer: NumberKind?): ContactNumber? {
        if (prefer != null) contact.numbers.filter { it.kind == prefer }.singleOrNull()?.let { return it }
        contact.numbers.firstOrNull { it.primary }?.let { return it }
        contact.numbers.singleOrNull()?.let { return it }
        return contact.numbers.filter { it.kind == NumberKind.MOBILE }.singleOrNull()
    }

    /** Distinct names for the recognizer's prompt, starred first, then alphabetical. */
    fun names(contacts: List<Contact>): List<String> = contacts.sortedWith(ORDER).map { it.name }.distinct()

    private val ORDER: Comparator<Contact> = compareBy<Contact>({ !it.starred }, { it.name.lowercase() }, { it.name })

    /** Levenshtein distance. */
    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}

/** Reads the phone's contacts with a number, for one voice request. Never logs. */
object VoiceContacts {
    /**
     * Every contact with a name and at least one number, numbers deduplicated by their last
     * 10 digits. Empty when READ_CONTACTS is not granted or the provider refuses.
     */
    fun load(context: Context): List<Contact> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val projection = arrayOf(
            Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.TYPE, Phone.IS_SUPER_PRIMARY, Phone.STARRED,
        )
        val names = LinkedHashMap<Long, String>()
        val starred = HashMap<Long, Boolean>()
        val numbers = HashMap<Long, LinkedHashMap<String, ContactNumber>>()
        try {
            context.contentResolver.query(Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1)?.trim().orEmpty()
                    val number = cursor.getString(2)?.trim().orEmpty()
                    if (name.isEmpty() || number.isEmpty()) continue
                    val key = number.filter { it.isDigit() }.takeLast(10)
                    if (key.isEmpty()) continue
                    val kind = when (cursor.getInt(3)) {
                        Phone.TYPE_MOBILE -> NumberKind.MOBILE
                        Phone.TYPE_HOME -> NumberKind.HOME
                        Phone.TYPE_WORK, Phone.TYPE_WORK_MOBILE -> NumberKind.WORK
                        else -> NumberKind.OTHER
                    }
                    val primary = cursor.getInt(4) != 0
                    names.putIfAbsent(id, name)
                    starred[id] = (starred[id] ?: false) || cursor.getInt(5) != 0
                    val byDigits = numbers.getOrPut(id) { LinkedHashMap() }
                    val seen = byDigits[key]
                    if (seen == null) {
                        byDigits[key] = ContactNumber(number, kind, primary)
                    } else if (primary && !seen.primary) {
                        byDigits[key] = seen.copy(primary = true)
                    }
                }
            }
        } catch (e: SecurityException) {
            return emptyList()
        }
        return names.map { (id, name) ->
            Contact(name, numbers[id]?.values?.toList().orEmpty(), starred[id] ?: false)
        }
    }
}
