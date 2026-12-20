package com.crashreplay.core.reconstruction

/**
 * What a rider can assert about an incident. Exactly the enum in DESIGN.md.
 *
 * This is a **closed** set on purpose. The LLM's only job in extraction is to map
 * free speech onto one of these, which is a classification it can be checked on --
 * rather than being asked what happened, which it cannot be checked on at all.
 * Anything that does not map lands on [OTHER] and is reported as UNKNOWN.
 */
enum class ClaimType {
    BRAKED_BEFORE_IMPACT,
    WAS_STATIONARY,
    SPEED_BELOW_X,
    SWERVED_LEFT,
    SWERVED_RIGHT,
    HIT_FROM_REAR,
    HIT_FROM_FRONT,
    HIT_FROM_SIDE,
    OTHER,
}

/** The verdict on a claim. */
enum class ClaimStatus {
    /** The sensor record shows this happened. */
    CONFIRMED,

    /** The sensor record shows it did not, or shows the opposite. */
    NOT_SUPPORTED,

    /** The data cannot speak to it either way. Not the same as false. */
    UNKNOWN,
}

/**
 * One claim extracted from the rider's statement.
 *
 * [quote] is the rider's own words, kept so the report can show what was said next to
 * what the sensors recorded, rather than paraphrasing someone's account of their own
 * accident.
 */
data class Claim(
    val type: ClaimType,
    /** For SPEED_BELOW_X: the speed asserted, in km/h. Null for every other type. */
    val speedKmh: Float? = null,
    val quote: String? = null,
)

/**
 * A checked claim.
 *
 * [evidence] names the event and time that decided it. A verdict without its reason is
 * an assertion, and this app exists to avoid those -- the rider, an insurer or a court
 * must be able to see *why* the phone agreed or disagreed.
 */
data class ClaimResult(
    val claim: Claim,
    val status: ClaimStatus,
    val evidence: String,
)
