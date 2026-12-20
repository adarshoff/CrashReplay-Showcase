package com.crashreplay.core.reconstruction

/**
 * A rider's statement and what the sensor record made of it.
 *
 * Stored encrypted, unlike a number plate. A plate is on public display; a spoken
 * account of an accident is the rider's own words about a bad day, and it is the piece
 * of this app most capable of being used against them. It gets the same protection as
 * the sensor trace.
 */
data class StatementRecord(
    val transcript: String,
    val results: List<ClaimResult>,
    val recordedUtcMs: Long,
    /** Set when extraction could not break the statement into checkable claims. */
    val extractionWarning: String? = null,
    val latencyMs: Long = 0,
    /** Which accelerator produced it, for the privacy screen's honesty. */
    val accelerator: String? = null,
) {
    val confirmed: Int get() = results.count { it.status == ClaimStatus.CONFIRMED }
    val notSupported: Int get() = results.count { it.status == ClaimStatus.NOT_SUPPORTED }
    val unknown: Int get() = results.count { it.status == ClaimStatus.UNKNOWN }
}
