package com.jw6ventures.headlink

import java.io.IOException
import java.time.Instant

/** One position from the car or the phone. A null field is one the source did not supply. */
data class DawarichFix(
    val latitude: Double,
    val longitude: Double,
    val timeMillis: Long,
    val accuracyMetres: Double? = null,
    val speedMetresPerSecond: Double? = null,
    val bearingDegrees: Double? = null,
    val altitudeMetres: Double? = null,
) {
    /** Hides the place, so a stray log line or exception cannot print it. */
    override fun toString(): String = "DawarichFix(hidden)"
}

/** A [fix] recorded for sending, under the device id set at the time. */
data class DawarichPoint(val fix: DawarichFix, val deviceId: String) {
    override fun toString(): String = "DawarichPoint(hidden)"
}

/** What the server's answer to a batch means for the batch. */
enum class DawarichVerdict {
    /** Taken: it leaves the queue. */
    SENT,

    /** Not taken now, but may be later: it stays, and is tried again after a pause. */
    RETRY,

    /** The key was refused: it stays, and nothing more is sent until the account is saved again. */
    KEY_REFUSED,

    /** Never going to be taken: dropped, so it cannot block what is behind it. */
    REJECTED,
}

/** How one upload ended; [message] is the card's words for a failure, "" when [DawarichVerdict.SENT]. */
class DawarichUpload(val verdict: DawarichVerdict, val message: String)

/** What the card's Check came to: [ok], and the card's words for it. */
class DawarichCheck(val ok: Boolean, val message: String)

/**
 * The HTTP side of Dawarich: [upload] posts points and [check] proves the address and the key
 * without writing one.
 *
 * **Threading:** both block on the network, so they must be called off the main thread.
 *
 * Every request goes to the saved server with the key only in its `Authorization` header, and
 * neither the key nor the address is in a message this returns (DawarichTest).
 */
class DawarichClient(private val http: ServerHttp) {
    fun upload(settings: DawarichSettings, points: List<DawarichPoint>): DawarichUpload {
        val headers = headers(settings) + ("Content-Type" to "application/json")
        val reply = try {
            http.send("POST", "${settings.serverUrl}/api/v1/points", headers, payload(points))
        } catch (e: IOException) {
            return DawarichUpload(DawarichVerdict.RETRY, ServerText.unreachable(e))
        }
        val verdict = verdict(reply.status)
        val message = when (verdict) {
            DawarichVerdict.SENT -> ""
            DawarichVerdict.KEY_REFUSED -> REFUSED
            DawarichVerdict.RETRY -> answered(reply.status)
            DawarichVerdict.REJECTED -> "${answered(reply.status)} and ${points.size} points were dropped"
        }
        return DawarichUpload(verdict, message)
    }

    /**
     * `GET /api/v1/users/me`, which Dawarich answers only for a valid key, where its health
     * call answers anyone. One GET; what it says about the account is not kept or shown.
     */
    fun check(settings: DawarichSettings): DawarichCheck {
        if (!settings.configured) return DawarichCheck(false, "Save the address and the key first")
        val reply = try {
            http.send("GET", "${settings.serverUrl}/api/v1/users/me", headers(settings), null)
        } catch (e: IOException) {
            return DawarichCheck(false, ServerText.unreachable(e))
        }
        return when {
            reply.status == 401 -> DawarichCheck(false, "The server answers, but $REFUSED_KEY")
            reply.status !in 200..299 -> DawarichCheck(false, "${answered(reply.status)}. Check the address.")
            // A login page or another service at the address can answer 200 too.
            !isAccount(reply.body) -> DawarichCheck(false, "Something answers at that address, but it is not Dawarich")
            else -> DawarichCheck(true, "Works: the server answers and the key is accepted. No point was sent.")
        }
    }

    companion object {
        private const val REFUSED_KEY = "it refused the key. Copy the API key from your Dawarich account page and save it."
        private const val REFUSED =
            "Dawarich refused the key, or the account may not add points. Waiting points are kept; save the key again to retry."

        /**
         * Every 4xx but 401 drops the batch, 408 and 429 too, so that none can block the queue.
         * A redirect is not followed, and is retried since the address may be mended.
         */
        fun verdict(status: Int): DawarichVerdict = when (status) {
            in 200..299 -> DawarichVerdict.SENT
            401 -> DawarichVerdict.KEY_REFUSED
            in 400..499 -> DawarichVerdict.REJECTED
            else -> DawarichVerdict.RETRY
        }

        /** `{"locations":[...]}`, a GeoJSON Feature per point; a value the source did not supply is left out. */
        fun payload(points: List<DawarichPoint>): ByteArray =
            points.joinToString(",", "{\"locations\":[", "]}", transform = ::feature).toByteArray(Charsets.UTF_8)

        private fun feature(point: DawarichPoint): String {
            val fix = point.fix
            val properties = buildList {
                add("\"timestamp\":\"${Instant.ofEpochMilli(fix.timeMillis)}\"")
                add("\"device_id\":${quoted(point.deviceId)}")
                fix.accuracyMetres?.let { add("\"horizontal_accuracy\":$it") }
                fix.altitudeMetres?.let { add("\"altitude\":$it") }
                fix.speedMetresPerSecond?.let { add("\"speed\":$it") }
                fix.bearingDegrees?.let { add("\"course\":$it") }
            }
            return "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[${fix.longitude},${fix.latitude}]}," +
                "\"properties\":${properties.joinToString(",", "{", "}")}}"
        }

        /** A JSON string. The id holds no control character ([DawarichSettings.cleanDeviceId]). */
        private fun quoted(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        private fun headers(settings: DawarichSettings): Map<String, String> =
            mapOf("Authorization" to "Bearer ${settings.apiKey}", "Accept" to "application/json")

        private fun answered(status: Int): String =
            if (status in 300..399) "The server redirected to another address ($status)" else "Dawarich answered $status"

        /** Whether [body] is the `{"user": {"email": "...", ...}}` that Dawarich describes an account with. */
        private fun isAccount(body: String): Boolean = try {
            var found = false
            val json = JsonStream(body.reader(), "Dawarich's JSON")
            json.forEachField { name ->
                if (name == "user") found = hasEmail(json) else json.skipValue()
            }
            found
        } catch (e: IOException) {
            false
        }

        /** Whether the next value is an object with an e-mail address, which every account has; skipped either way. */
        private fun hasEmail(json: JsonStream): Boolean {
            var found = false
            json.forEachField { name ->
                if (name == "email" && json.peek() == JsonStream.Token.STRING) {
                    found = json.nextString().contains('@')
                } else {
                    json.skipValue()
                }
            }
            return found
        }
    }
}
