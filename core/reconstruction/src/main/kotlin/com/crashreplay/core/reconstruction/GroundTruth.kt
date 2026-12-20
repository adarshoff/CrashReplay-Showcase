package com.crashreplay.core.reconstruction

/**
 * What a synthetic trace was built to contain.
 *
 * Every generated scenario carries one of these so Phase 3 and Phase 4 tests assert
 * against declared intent rather than against numbers copied out of a previous run --
 * which would only ever prove the code still does what it did last time.
 */
data class GroundTruth(
    val scenario: String,
    val description: String,
    /** True if a correct detector fires on this trace. */
    val shouldTriggerCrash: Boolean,
    /** Time of the impact peak, ms from trace start; null when there is no impact. */
    val impactAtMs: Long? = null,
    /** Peak horizontal acceleration during the impact, in g. */
    val impactPeakG: Float? = null,
    /** Which part of the vehicle was struck. */
    val impactZone: String? = null,
    val events: List<TruthEvent> = emptyList(),
    val startSpeedKmh: Float = 0f,
    val endSpeedKmh: Float = 0f,
    val hasGps: Boolean = true,
    /** Why a non-crash trace must be rejected -- the trap it is designed to set. */
    val rejectionReason: String? = null,
)

/** One expected event, with the tolerance a test should allow. */
data class TruthEvent(
    val type: String,
    val atMs: Long,
    val toleranceMs: Long = 250,
    val peakG: Float? = null,
)
