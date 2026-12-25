package com.jw6ventures.headlink

/**
 * Settings → Dawarich: the operator's own Dawarich server, which HeadLink sends the drive's
 * position to every [intervalSeconds] while it projects.
 *
 * Off by default, and nothing is recorded or sent unless [usable]: on, with an address and a
 * key. [repaired] keeps anything else out of the stored form.
 *
 * Pure Kotlin, as [HomeAssistantSettings] is; [DawarichPrefs] stores it with the key sealed.
 * The key is a secret: [toString] hides it, and it never reaches a note, the report or a
 * message [DawarichClient] returns.
 */
data class DawarichSettings(
    val enabled: Boolean = false,
    /** The server's address, `https://dawarich.example.com`, or "" for none ([cleanUrl]). */
    val serverUrl: String = "",
    /** The API key from the operator's Dawarich account page, or "". */
    val apiKey: String = "",
    /** What Dawarich lists the points' tracker as ([cleanDeviceId]). */
    val deviceId: String = DEFAULT_DEVICE_ID,
    val intervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
) {
    /** Everything a request needs is saved. */
    val configured: Boolean get() = serverUrl.isNotEmpty() && apiKey.isNotEmpty()

    /** Points are recorded and sent: on and [configured]. */
    val usable: Boolean get() = enabled && configured

    /** This value with its fields tidied, and off when not [configured]. */
    fun repaired(): DawarichSettings {
        val tidy = copy(
            serverUrl = cleanUrl(serverUrl) ?: "",
            apiKey = ServerText.cleanSecret(apiKey) ?: "",
            deviceId = cleanDeviceId(deviceId) ?: DEFAULT_DEVICE_ID,
            intervalSeconds = intervalSeconds.coerceIn(INTERVAL_RANGE),
        )
        return tidy.copy(enabled = tidy.enabled && tidy.configured)
    }

    /** Whether [other] would send to the same server with the same key. */
    fun sameAccount(other: DawarichSettings): Boolean = serverUrl == other.serverUrl && apiKey == other.apiKey

    /** Whether [before] had an address or a key that this no longer has, which also deletes the waiting points. */
    fun removesAccountOf(before: DawarichSettings): Boolean =
        (before.serverUrl.isNotEmpty() && serverUrl.isEmpty()) || (before.apiKey.isNotEmpty() && apiKey.isEmpty())

    /** Every field under its stored key. Never renamed once shipped. */
    fun toStored(): Map<String, Any> {
        val s = repaired()
        return linkedMapOf(
            ENABLED to s.enabled,
            SERVER_URL to s.serverUrl,
            API_KEY to s.apiKey,
            DEVICE_ID to s.deviceId,
            INTERVAL to s.intervalSeconds,
        )
    }

    /** Hides the key, so a stray log line or exception cannot print it. */
    override fun toString(): String =
        "DawarichSettings(enabled=$enabled, serverUrl=$serverUrl, apiKey=${if (apiKey.isEmpty()) "none" else "set"}, " +
            "deviceId=$deviceId, intervalSeconds=$intervalSeconds)"

    companion object {
        const val DEFAULT_DEVICE_ID = "headlink"
        const val DEFAULT_INTERVAL_SECONDS = 30
        val INTERVAL_RANGE = 5..600
        private const val MAX_DEVICE_ID = 64

        /** [ServerText.cleanHttpsUrl], also dropping a pasted `/api/v1`. */
        fun cleanUrl(text: String): String? = ServerText.cleanHttpsUrl(text, "/api/v1")

        /** A device id as typed, trimmed, or null when it is empty, too long or holds a control character. */
        fun cleanDeviceId(text: String): String? =
            text.trim().takeIf { id -> id.isNotEmpty() && id.length <= MAX_DEVICE_ID && id.none { it.isISOControl() } }

        /** Whole seconds as typed, clamped to [INTERVAL_RANGE], or null when it is not a whole number. */
        fun cleanInterval(text: String): Int? {
            val digits = text.trim()
            if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
            // Too many digits for an Int is still a number above the range.
            return (digits.toIntOrNull() ?: Int.MAX_VALUE).coerceIn(INTERVAL_RANGE)
        }

        /** Reads what [toStored] wrote; a missing or mistyped value reads as its default. */
        fun fromStored(stored: Map<String, *>): DawarichSettings {
            val d = DawarichSettings()
            return DawarichSettings(
                enabled = stored[ENABLED] as? Boolean ?: d.enabled,
                serverUrl = stored[SERVER_URL] as? String ?: d.serverUrl,
                apiKey = stored[API_KEY] as? String ?: d.apiKey,
                deviceId = stored[DEVICE_ID] as? String ?: d.deviceId,
                intervalSeconds = stored[INTERVAL] as? Int ?: d.intervalSeconds,
            ).repaired()
        }

        // Stored keys.
        const val ENABLED = "dawarich_enabled"
        const val SERVER_URL = "dawarich_server_url"
        const val API_KEY = "dawarich_api_key"
        const val DEVICE_ID = "dawarich_device_id"
        const val INTERVAL = "dawarich_interval_seconds"
    }
}
