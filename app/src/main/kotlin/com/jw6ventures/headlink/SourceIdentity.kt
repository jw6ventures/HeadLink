package com.jw6ventures.headlink

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The source identity as [NativeBridge.ensureIdentity] last reported it, and whether it can
 * be used now. Expiry is judged against the clock on every question rather than read from
 * the report, so an identity that expires while the app runs is treated as one that had
 * already expired when the app started.
 *
 * [expiredAllowed] is the saved setting the identity was loaded under. A lab run has its own.
 *
 * Pure JVM, so tools/jni-host-test covers the gates every start goes through.
 */
class SourceIdentity(private val report: String, val expiredAllowed: Boolean) {
    private val fields = parseReport(report.toByteArray())

    val fingerprint: String? get() = fields["source_identity_fingerprint_sha256"]
    val selfTest: String? get() = fields["tls_self_test"]
    val error: String? get() = fields["identity_error"]

    /** Refused for its expiry alone: the native loader checks everything else first. */
    private val refusedAsExpired = fields[ERROR_KIND] == "expired"
    private val loaded = fingerprint != null && selfTest?.startsWith("pass") == true

    /** The earliest `notAfter` in the identity file, in Unix seconds, or null if unknown. */
    val notAfterUnix: Long? = fields["source_identity_not_after_unix"]?.toLongOrNull()

    /** A certificate in the file, leaf or chain, is past its `notAfter`. */
    fun expired(nowMillis: Long): Boolean =
        refusedAsExpired || (notAfterUnix != null && nowMillis / 1000 > notAfterUnix)

    /** Whether an attempt may use this identity now, given whether it may use an expired one. */
    @JvmOverloads
    fun state(nowMillis: Long, allowExpired: Boolean = expiredAllowed): AutoStart.Identity = when {
        report.isEmpty() -> AutoStart.Identity.LOADING
        expired(nowMillis) && !allowExpired -> AutoStart.Identity.EXPIRED
        loaded || refusedAsExpired -> AutoStart.Identity.READY
        else -> AutoStart.Identity.FAILED
    }

    /** The day it expires or expired, for the phone's screen; empty if unknown. */
    @JvmOverloads
    fun expiryDate(zone: ZoneId = ZoneId.systemDefault()): String =
        notAfterUnix?.let { DATE.format(Instant.ofEpochSecond(it).atZone(zone)) }.orEmpty()

    /** The report's identity lines, with whether it is expired as of now rather than as loaded. */
    fun reportLines(nowMillis: Long): String =
        report.ifEmpty { "identity=-" }.trimEnd().lineSequence().joinToString("\n") { line ->
            if (line.startsWith("$EXPIRED=")) "$EXPIRED=${expired(nowMillis)}" else line
        }

    companion object {
        /** In [NativeBridge.ensureIdentity]'s report, a session's and a refused start's. */
        const val EXPIRED = "source_identity_expired"
        private const val ERROR_KIND = "identity_error_kind"
        private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
    }
}
