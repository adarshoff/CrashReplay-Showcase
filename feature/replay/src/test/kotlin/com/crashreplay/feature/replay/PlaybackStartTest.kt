package com.crashreplay.feature.replay

import com.crashreplay.core.reconstruction.SpeedPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackStartTest {

    /** A speed series sampled every 100 ms from [fromMs] to [toMs]. */
    private fun series(fromMs: Long = -20_000, toMs: Long = 10_000, v: (Long) -> Float) =
        (fromMs..toMs step 100).map { SpeedPoint(it, v(it)) }

    @Test
    fun `the recording that prompted this starts just before the vehicle set off`() {
        // Shaped like the incident on the test phone: parked until -6.5 s, a burst of
        // movement to -4 s, a one-second pause, two small nudges, then the impact.
        // It used to replay from -20 s -- thirteen seconds of nothing.
        val speed = series { t ->
            when (t) {
                in -6_500L until -4_000L -> 8f
                in -3_000L until -2_600L -> 2f
                in -1_200L until -800L -> 2f
                else -> 0f
            }
        }

        val start = PlaybackStart.of(speed, impactMs = 0, windowStartMs = -20_000)

        assertThat(start).isEqualTo(-6_500L - PlaybackStart.LEAD_IN_MS)
    }

    @Test
    fun `a short pause after setting off does not move the start later`() {
        // The pause at -4 s to -3 s is part of the manoeuvre, not a stop. Treating it as
        // one would start the replay after the run-up it exists to show.
        val speed = series { t ->
            when (t) {
                in -6_500L until -4_000L -> 8f
                in -3_000L until 0L -> 5f
                else -> 0f
            }
        }

        assertThat(PlaybackStart.setOffBefore(speed, impactMs = 0)).isEqualTo(-6_500L)
    }

    @Test
    fun `a vehicle moving throughout starts a few seconds before impact`() {
        val speed = series { 30f }

        assertThat(PlaybackStart.of(speed, impactMs = 0, windowStartMs = -20_000))
            .isEqualTo(PlaybackStart.DEFAULT_MS)
    }

    @Test
    fun `a vehicle hit while standing still shows the seconds before it was hit`() {
        // No run-up at all -- and the stillness is the evidence (WAS_STATIONARY), so
        // the replay still opens a few seconds before the impact rather than at it.
        val speed = series { 0f }

        assertThat(PlaybackStart.of(speed, impactMs = 0, windowStartMs = -20_000))
            .isEqualTo(PlaybackStart.DEFAULT_MS)
    }

    @Test
    fun `setting off late never starts later than the default`() {
        // Stopped at a signal until -2 s: still start at -6 s, not -3.5 s, so the stop
        // itself is on screen.
        val speed = series { t -> if (t >= -2_000) 10f else 0f }

        assertThat(PlaybackStart.of(speed, impactMs = 0, windowStartMs = -20_000))
            .isEqualTo(PlaybackStart.DEFAULT_MS)
    }

    @Test
    fun `a long approach is capped rather than replayed in full`() {
        // Stopped for 4 s at the start of the window, then a 16 s approach.
        val speed = series { t -> if (t >= -16_000) 25f else 0f }

        assertThat(PlaybackStart.of(speed, impactMs = 0, windowStartMs = -20_000))
            .isEqualTo(PlaybackStart.EARLIEST_MS)
    }

    @Test
    fun `never starts before the first sample`() {
        val speed = series(fromMs = -4_000) { 20f }

        assertThat(PlaybackStart.of(speed, impactMs = 0, windowStartMs = -4_000))
            .isEqualTo(-4_000L)
    }

    @Test
    fun `movement after the impact is ignored`() {
        // Being pushed along after a collision is not a run-up.
        val speed = series { t -> if (t > 1_000) 12f else 0f }

        assertThat(PlaybackStart.setOffBefore(speed, impactMs = 0)).isNull()
    }

    @Test
    fun `an empty series falls back to the default, within the window`() {
        assertThat(PlaybackStart.of(emptyList(), impactMs = 0, windowStartMs = -20_000))
            .isEqualTo(PlaybackStart.DEFAULT_MS)
    }
}
