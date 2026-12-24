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

    /** What was last read or saved: a drive asks every second, and must not ask the Keystore. */
    @Volatile
    private var cached: DawarichSettings? = null

    fun load(context: Context): DawarichSettings = cached ?: synchronized(this) { cached ?: read(context).also { cached = it } }

    private fun read(context: Context): DawarichSettings {
        val stored = HashMap<String, Any?>(prefs(context).all)
        stored[DawarichSettings.API_KEY] = (stored[DawarichSettings.API_KEY] as? String)?.let(secret::open) ?: ""
        return DawarichSettings.fromStored(stored)
    }

    /** Reads, changes, stores; the same pattern as [HomeAssistantPrefs.update]. */
    fun update(context: Context, change: (DawarichSettings) -> DawarichSettings): DawarichSettings = synchronized(this) {
        val editor = prefs(context).edit()
        for ((key, value) in change(load(context)).toStored()) {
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
        editor.apply()
        // Read back, so a key that could not be sealed is not reported as saved.
        read(context).also { cached = it }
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
