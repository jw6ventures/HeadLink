package com.jw6ventures.headlink

import android.content.Context
import android.content.SharedPreferences

/**
 * [HomeAssistantSettings] in a preferences file of their own, `home_assistant`, which the
 * data extraction rules keep out of every backup and transfer, as they do traffic's.
 *
 * The token is stored encrypted with an AES key that lives in the Android Keystore and
 * never leaves it, so a copy of the preferences file alone does not give the token away.
 * A token that can no longer be decrypted (the key gone with a reset of the lock screen,
 * say) reads as none, and the card asks for it again.
 */
object HomeAssistantPrefs {
    private const val FILE = "home_assistant"
    private val secret = KeystoreSecret("headlink_home_assistant_token")

    /**
     * Told on the main thread after every change the card saves, so a projection under way
     * shows or hides the button at once. Set by [ProjectionService] while it projects.
     */
    @Volatile
    var listener: ((HomeAssistantSettings) -> Unit)? = null

    /**
     * What was last read or saved, kept so the phone's screen, which renders on every
     * session event, does not ask the Keystore each time. Only [update] writes the file.
     */
    @Volatile
    private var cached: HomeAssistantSettings? = null

    fun load(context: Context): HomeAssistantSettings = cached ?: read(context).also { cached = it }

    private fun read(context: Context): HomeAssistantSettings {
        val stored = HashMap<String, Any?>(prefs(context).all)
        stored[HomeAssistantSettings.TOKEN] = (stored[HomeAssistantSettings.TOKEN] as? String)?.let(secret::open) ?: ""
        return HomeAssistantSettings.fromStored(stored)
    }

    /** Reads, changes, stores; the same pattern as [TrafficPrefs.update]. */
    fun update(context: Context, change: (HomeAssistantSettings) -> HomeAssistantSettings): HomeAssistantSettings {
        val stored = synchronized(this) {
            val next = change(load(context)).repaired()
            val editor = prefs(context).edit()
            for ((key, value) in next.toStored()) {
                when {
                    key == HomeAssistantSettings.TOKEN -> {
                        val token = value as String
                        // Not stored at all when the Keystore cannot seal it; the card then says none is saved.
                        val sealed = token.takeIf { it.isNotEmpty() }?.let(secret::seal)
                        if (sealed == null) editor.remove(key) else editor.putString(key, sealed)
                    }
                    value is String -> editor.putString(key, value)
                    value is Boolean -> editor.putBoolean(key, value)
                }
            }
            editor.apply()
            // Read back, so a token that could not be sealed is not reported as saved.
            read(context).also { cached = it }
        }
        listener?.invoke(stored)
        return stored
    }

    /** The client the app uses: settings read afresh for every press. */
    fun client(context: Context): HomeAssistantClient {
        val app = context.applicationContext
        return HomeAssistantClient(settings = { load(app) }, http = UrlConnectionServer())
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
