package com.jw6ventures.headlink

import android.content.Context
import android.content.SharedPreferences

/**
 * [DawarichSettings] and [DawarichStatus] in a preferences file of their own, `dawarich`, which
 * the data extraction rules keep out of every backup and transfer. The key is sealed as Home
 * Assistant's token is ([KeystoreSecret]); one that can no longer be opened reads as none, and
 * the card asks for it again.
 */
object DawarichPrefs {
    private const val FILE = "dawarich"
    private val secret = KeystoreSecret("headlink_dawarich_key")

    // The status's stored keys, beside the settings' own. Never renamed once shipped.
    private const val LAST_SENT = "dawarich_last_sent"
    private const val LAST_ERROR_AT = "dawarich_last_error_at"
    private const val LAST_ERROR = "dawarich_last_error"
    private const val KEY_REFUSED = "dawarich_key_refused"
    private const val DELETE_WAITING = "dawarich_delete_waiting"

    /** What was last read or saved: a drive asks every second, and must not ask the Keystore. */
    @Volatile
    private var cached: DawarichSettings? = null

    /** Whether the waiting points are to be deleted; null until read. Not cleared until that is on disk. */
    @Volatile
    private var deleteWaiting: Boolean? = null

    fun load(context: Context): DawarichSettings = cached ?: synchronized(this) { cached ?: read(context).also { cached = it } }

    private fun read(context: Context): DawarichSettings {
        val stored = HashMap<String, Any?>(prefs(context).all)
        stored[DawarichSettings.API_KEY] = (stored[DawarichSettings.API_KEY] as? String)?.let(secret::open) ?: ""
        return DawarichSettings.fromStored(stored)
    }

    /** What [update] left stored. [written] is false when a removal is not on disk, so a restart could undo it. */
    class Updated(val settings: DawarichSettings, val written: Boolean)

    /**
     * Reads, changes, stores; the same pattern as [HomeAssistantPrefs.update]. A change that
     * removes the address or the key asks in the same write for the waiting points to be
     * deleted, and is on disk before this returns: no later account can be stored without it.
     */
    fun update(context: Context, change: (DawarichSettings) -> DawarichSettings): Updated = synchronized(this) {
        val before = load(context)
        val after = change(before)
        val editor = prefs(context).edit()
        for ((key, value) in after.toStored()) {
            when {
                key == DawarichSettings.API_KEY -> {
                    // Not stored at all when the Keystore cannot seal it; the card then says none is saved.
                    val sealed = (value as String).takeIf { it.isNotEmpty() }?.let(secret::seal)
                    if (sealed == null) editor.remove(key) else editor.putString(key, sealed)
                }
                value is String -> editor.putString(key, value)
                value is Boolean -> editor.putBoolean(key, value)
                value is Int -> editor.putInt(key, value)
            }
        }
        var written = true
        if (after.removesAccountOf(before)) {
            // Before the new account can be read from the cache.
            deleteWaiting = true
            written = editor.putBoolean(DELETE_WAITING, true).commit()
        } else {
            editor.apply()
        }
        // Read back, so a key that could not be sealed is not reported as saved.
        Updated(read(context).also { cached = it }, written)
    }

    /** [DawarichDeletion] in the same file. Both writes block; a failed one leaves the deletion pending. */
    fun deletion(context: Context): DawarichDeletion = object : DawarichDeletion {
        override val pending: Boolean
            get() = deleteWaiting ?: synchronized(DawarichPrefs) {
                deleteWaiting ?: prefs(context).getBoolean(DELETE_WAITING, false).also { deleteWaiting = it }
            }

        override fun request(): Boolean = synchronized(DawarichPrefs) {
            deleteWaiting = true
            return prefs(context).edit().putBoolean(DELETE_WAITING, true).commit()
        }

        override fun finished() = synchronized(DawarichPrefs) {
            if (prefs(context).edit().remove(DELETE_WAITING).commit()) deleteWaiting = false
        }
    }

    fun loadStatus(context: Context): DawarichStatus = with(prefs(context)) {
        DawarichStatus(
            lastSentMillis = getLong(LAST_SENT, 0),
            lastErrorMillis = getLong(LAST_ERROR_AT, 0),
            lastError = getString(LAST_ERROR, null) ?: "",
            keyRefused = getBoolean(KEY_REFUSED, false),
        )
    }

    fun saveStatus(context: Context, status: DawarichStatus) {
        prefs(context).edit()
            .putLong(LAST_SENT, status.lastSentMillis)
            .putLong(LAST_ERROR_AT, status.lastErrorMillis)
            .putString(LAST_ERROR, status.lastError)
            .putBoolean(KEY_REFUSED, status.keyRefused)
            .apply()
    }

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
