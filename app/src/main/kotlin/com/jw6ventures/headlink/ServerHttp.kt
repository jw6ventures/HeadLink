package com.jw6ventures.headlink

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL

/**
 * One request to a server the operator runs (Home Assistant, Dawarich), injected so the
 * host tests can stand in for it.
 */
fun interface ServerHttp {
    /** Sends [method] to [url] with [headers] and [body] (null for none); the reply, read whole. */
    @Throws(IOException::class)
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): ServerReply
}

/** A reply: its status and at most [UrlConnectionServer.BODY_LIMIT] bytes of its body as text. */
class ServerReply(val status: Int, val body: String)

/**
 * The platform's `HttpURLConnection`, as [UrlConnectionHttp] is for traffic: no new library,
 * redirects not followed, so the token is never handed on to a host other than the one
 * typed, and nothing cached.
 */
class UrlConnectionServer(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : ServerHttp {
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): ServerReply {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = method
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = (if (status >= 400) connection.errorStream else connection.inputStream)
                ?: ByteArrayInputStream(ByteArray(0))
            return ServerReply(status, stream.use { read(it) })
        } finally {
            connection.disconnect()
        }
    }

    private fun read(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < BODY_LIMIT) {
            val n = input.read(buffer, 0, minOf(buffer.size, BODY_LIMIT - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toString("UTF-8")
    }

    companion object {
        const val BODY_LIMIT = 512 * 1024
    }
}

/** The rules and words every such server shares: its address, its secret, and why it did not answer. */
object ServerText {
    /**
     * An https address as typed, trimmed, without a trailing `/` or [apiPath], or null when it
     * is not one: not https, or with a user, a query or a fragment. https only, because a
     * secret goes with every request and Android refuses plain http to any host in a release
     * build. A typed host with no scheme is taken as https.
     */
    fun cleanHttpsUrl(text: String, apiPath: String): String? {
        var url = text.trim()
        if (url.isEmpty() || url.length > 512 || url.any { it.isWhitespace() || it.isISOControl() }) return null
        if (!url.contains("://")) url = "https://$url"
        url = url.trimEnd('/').removeSuffix(apiPath).trimEnd('/')
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrEmpty() || uri.rawUserInfo != null || url.substringAfter("://").contains('@')) return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        return url
    }

    /**
     * A token or key as typed or pasted, trimmed and without a pasted "Bearer ", or null when
     * it cannot be one: empty, over 2048 characters, or holding a space or control character.
     */
    fun cleanSecret(text: String): String? {
        val secret = text.trim().removePrefix("Bearer ").trim()
        if (secret.isEmpty() || secret.length > 2048) return null
        if (secret.any { it.isWhitespace() || it.isISOControl() }) return null
        return secret
    }

    /** Why the server could not be reached, by kind; the exception's text can carry the URL. */
    fun unreachable(e: IOException): String = when (e) {
        is java.net.UnknownHostException -> "The server's address could not be found"
        is java.net.SocketTimeoutException -> "The server did not answer in time"
        is javax.net.ssl.SSLException -> "The server's https certificate was not accepted"
        is java.net.ConnectException -> "The server could not be reached"
        else -> "The server could not be reached (${e.javaClass.simpleName})"
    }
}
