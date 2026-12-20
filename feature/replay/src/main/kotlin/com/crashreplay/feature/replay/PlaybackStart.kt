package com.crashreplay.feature.replay

import com.crashreplay.core.reconstruction.SpeedPoint

/**
 * Where the replay starts when you open an incident or press play again.
 *
 * The saved window is 30 s, but in most incidents the vehicle does little for most of
 * it. Starting at the first sample made the replay sit still for 13 seconds on a real
 * recording before anything moved -- which, the first time someone watched it, read as
 * "the replay is broken". A fixed start of -6 s is no better: on that same recording
 * the vehicle set off at -6.5 s, so the beginning of the run-up was cut.
 *
 * So it starts where the vehicle **set off towards the impact**, a moment before, and
 * never hides anything: the scrubber still reaches the first sample.
 */
object PlaybackStart {

    /** Used when the vehicle was moving throughout, or never moved. */
    const val DEFAULT_MS = -6_000L

    /** Shown before the vehicle sets off, so the start of the movement is visible. */
    const val LEAD_IN_MS = 1_500L

    /** Never start further back than this; a long approach is not the incident. */
    const val EARLIEST_MS = -15_000L

    /** Below this the vehicle counts as still. */
    const val MOVING_KMH = 1.5f

    /**
     * A still stretch must last this long to count as "stopped".
     *
     * Shorter pauses are part of the manoeuvre -- on the recording that prompted this,
     * the vehicle paused for a second between two small movements after the main one,
     * and treating that as the set-off point started the replay after the run-up.
     */
    const val STOP_MS = 3_000L

    fun of(speed: List<SpeedPoint>, impactMs: Long, windowStartMs: Long): Long {
        val setOff = setOffBefore(speed, impactMs)

        val start = setOff?.let { minOf(DEFAULT_MS, it - LEAD_IN_MS) } ?: DEFAULT_MS
        // A window shorter than that starts at its first sample.
        return start.coerceAtLeast(maxOf(windowStartMs, EARLIEST_MS))
    }

    /** When the vehicle last moved off after a real stop, before [impactMs]. */
    internal fun setOffBefore(speed: List<SpeedPoint>, impactMs: Long): Long? {
        var stillSince: Long? = null
        var setOff: Long? = null

        speed.asSequence().filter { it.tMs < impactMs }.forEach { point ->
            if (point.v < MOVING_KMH) {
                if (stillSince == null) stillSince = point.tMs
            } else {
                val since = stillSince
                if (since != null && point.tMs - since >= STOP_MS) setOff = point.tMs
                stillSince = null
            }
        }
        return setOff
    }
}
