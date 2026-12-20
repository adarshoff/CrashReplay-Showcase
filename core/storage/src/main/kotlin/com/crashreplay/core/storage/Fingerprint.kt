package com.crashreplay.core.storage

import java.security.MessageDigest

/**
 * Tamper evidence for a saved record.
 *
 * When an incident is saved, the SHA-256 of its raw sensor record is stored beside it
 * (encrypted, like the record). Every report recomputes it and compares: one changed
 * reading anywhere in the record gives a different fingerprint. The report prints the
 * fingerprint and whether it still matches, so a copy of the report can be checked
 * against the record it came from.
 */
object Fingerprint {
    fun of(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** The fingerprint now, and the one taken at save time (null for older records). */
data class FingerprintCheck(val current: String, val saved: String?) {
    val status: FingerprintStatus
        get() = when {
            saved == null -> FingerprintStatus.NOT_RECORDED
            saved == current -> FingerprintStatus.MATCHES
            else -> FingerprintStatus.CHANGED
        }
}

enum class FingerprintStatus { MATCHES, CHANGED, NOT_RECORDED }
