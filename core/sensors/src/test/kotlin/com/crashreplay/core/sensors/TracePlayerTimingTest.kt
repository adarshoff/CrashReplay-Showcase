package com.crashreplay.core.sensors

import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.ImuSample
import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceSource
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Playback must advance in real time: a 30 s trace takes 30 s at 1x, regardless of
 * how many samples it holds. Driven by virtual time so this is exact and instant,
 * rather than a stopwatch reading off a device.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TracePlayerTimingTest {

    @Test
    fun `at 1x, position tracks wall clock`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 30)))

        player.play(this, speed = 1f)
        advanceTimeBy(10_000)

        assertThat(player.playback.value.positionMs).isWithin(200L).of(10_000L)
        player.stop()
    }

    @Test
    fun `at half speed, ten seconds of wall clock is five seconds of trace`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 30)))

        player.play(this, speed = 0.5f)
        advanceTimeBy(10_000)

        assertThat(player.playback.value.positionMs).isWithin(200L).of(5_000L)
        player.stop()
    }

    @Test
    fun `sample rate does not affect playback duration`() = runTest {
        // A 400 Hz trace has 4x the samples of a 100 Hz one; both must still take
        // 10 s to play. This is the bug a naive one-frame-per-sample loop would have.
        val fast = TracePlayer(nowMs = { testScheduler.currentTime })
        val slow = TracePlayer(nowMs = { testScheduler.currentTime })
        fast.load(source(trace(seconds = 20, rateHz = 400)))
        slow.load(source(trace(seconds = 20, rateHz = 100)))

        fast.play(this, 1f)
        slow.play(this, 1f)
        advanceTimeBy(10_000)

        assertThat(fast.playback.value.positionMs).isWithin(200L).of(10_000L)
        assertThat(slow.playback.value.positionMs).isWithin(200L).of(10_000L)
        fast.stop()
        slow.stop()
    }

    @Test
    fun `pause freezes position and resume continues from it`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 30)))

        player.play(this, 1f)
        advanceTimeBy(5_000)
        player.pause()
        val paused = player.playback.value.positionMs

        advanceTimeBy(5_000)
        assertThat(player.playback.value.positionMs).isEqualTo(paused)
        assertThat(player.playback.value.state).isEqualTo(PlaybackState.PAUSED)

        player.play(this, 1f)
        advanceTimeBy(3_000)
        assertThat(player.playback.value.positionMs).isWithin(200L).of(paused + 3_000)
        player.stop()
    }

    @Test
    fun `playback finishes at the end of the trace and does not run past it`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 5)))

        player.play(this, 1f)
        advanceTimeBy(9_000)

        assertThat(player.playback.value.state).isEqualTo(PlaybackState.FINISHED)
        assertThat(player.playback.value.positionMs).isAtMost(5_100L)
        assertThat(player.playback.value.progress).isWithin(0.02f).of(1f)
        player.stop()
    }

    @Test
    fun `rewind returns to the start`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 20)))

        player.play(this, 1f)
        advanceTimeBy(6_000)
        player.pause()
        player.rewind()

        assertThat(player.playback.value.positionMs).isEqualTo(0L)
        assertThat(player.playback.value.state).isEqualTo(PlaybackState.PAUSED)
        player.stop()
    }

    @Test
    fun `the graph fills as playback advances`() = runTest {
        val player = TracePlayer(nowMs = { testScheduler.currentTime })
        player.load(source(trace(seconds = 30)))
        assertThat(player.recentMagnitudes()).isEmpty()

        player.play(this, 1f)
        advanceTimeBy(3_000)

        // Decimated to the same graph rate the live recorder uses.
        assertThat(player.recentMagnitudes().size).isGreaterThan(50)
        player.stop()
    }

    private fun source(t: Trace) = object : TraceSource {
        override val id = "t"
        override val displayName = "t"
        override val isReproducible = true
        override fun load() = t
    }

    private fun trace(seconds: Int, rateHz: Int = 400): Trace {
        val period = 1_000_000_000L / rateHz
        return Trace(
            imu = (0 until seconds * rateHz).map { i ->
                ImuSample(
                    tNanos = i * period,
                    ax = 0f, ay = 0f, az = GRAVITY_MPS2,
                    lax = 0.2f, lay = 0f, laz = 0f,
                    gx = 0f, gy = 0f, gz = 0f,
                    qw = 1f, qx = 0f, qy = 0f, qz = 0f,
                )
            },
            gps = emptyList(),
        )
    }
}
