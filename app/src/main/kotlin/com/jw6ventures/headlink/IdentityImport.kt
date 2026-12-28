package com.jw6ventures.headlink

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/** Validates a supplied identity before atomically replacing the active one. Caller serializes access. */
object IdentityImport {
    const val PEM_LIMIT = 64 * 1024
    private const val FILE_NAME = "source-identity.pem"

    /** What to do with a candidate that is good in every way but has expired. */
    enum class IfExpired { REFUSE, ASK, INSTALL }

    sealed interface Outcome {
        class Installed(val report: String) : Outcome

        /** [IfExpired.ASK]: nothing was installed, and nothing of the candidate is on disk. */
        class Expired(val identity: SourceIdentity) : Outcome
    }

    /** The candidate file, which holds a private key: the caller clears it when done. */
    @Throws(IOException::class)
    fun read(input: InputStream): ByteArray {
        val bytes = input.readNBytes(PEM_LIMIT + 1)
        if (bytes.isEmpty() || bytes.size > PEM_LIMIT) {
            bytes.fill(0)
            throw IOException("identity must contain 1–65536 bytes")
        }
        return bytes
    }

    /** Installs [pem] into [directory]. On every path but success the active identity is untouched. */
    @Throws(IOException::class)
    fun install(directory: File, pem: ByteArray, ifExpired: IfExpired): Outcome {
        val candidate = File(directory, "import-candidate")
        if (!candidate.isDirectory && !candidate.mkdirs()) throw IOException("cannot create identity staging directory")
        val staged = File(candidate, FILE_NAME)
        try {
            FileOutputStream(staged).use { stream ->
                if (!staged.setReadable(false, false) || !staged.setWritable(false, false) ||
                    !staged.setReadable(true, true) || !staged.setWritable(true, true)
                ) throw IOException("cannot restrict identity file permissions")
                stream.write(pem)
                stream.fd.sync()
            }
            val allowExpired = ifExpired != IfExpired.REFUSE
            val report = NativeBridge.ensureIdentity(candidate.absolutePath, false, allowExpired)
            val identity = SourceIdentity(report, allowExpired)
            val now = System.currentTimeMillis()
            if (identity.state(now) != AutoStart.Identity.READY) throw IOException(refusal(identity, now))
            if (ifExpired == IfExpired.ASK && identity.expired(now)) return Outcome.Expired(identity)
            if (!staged.renameTo(File(directory, FILE_NAME))) throw IOException("cannot install identity")
            return Outcome.Installed(report)
        } finally {
            staged.delete()
            candidate.delete()
        }
    }

    /** Why a candidate that is not ready was refused, as the event log has it; shown through [EverydayText]. */
    fun refusal(identity: SourceIdentity, nowMillis: Long): String = when {
        identity.state(nowMillis) == AutoStart.Identity.EXPIRED ->
            "The identity expired on ${identity.expiryDate()}. To import it anyway, turn on Allow an expired identity"
        // Native names the staged file, which means nothing to whoever picked the original.
        else -> "identity validation failed: " +
            (identity.error?.substringAfter("$FILE_NAME: ") ?: "tls_self_test=${identity.selfTest}")
    }
}
