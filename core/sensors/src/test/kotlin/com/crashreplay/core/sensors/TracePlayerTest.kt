package com.crashreplay.core.sensors

import com.crashreplay.core.model.CsvTraceSource
import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.GpsSample
import com.crashreplay.core.model.ImuSample
import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceCsv
import com.crashreplay.core.model.TraceSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TracePlayerTest {

    @Test
    fun `starts idle with nothing loaded`() {
        val player = TracePlayer()

        assertThat(player.playback.value.state).isEqualTo(PlaybackState.IDLE)
        assertThat(player.playback.value.isActive).isFalse()
        assertThat(player.recentMagnitudes()).isEmpty()
    }

    @Test
    fun `loading reports duration and pauses at the start`() {
        val player = TracePlayer()

        val result = player.load(source(buildTrace(seconds = 5)))

        assertThat(result.isSuccess).isTrue()
        val pb = player.playback.value
        assertThat(pb.state).isEqualTo(PlaybackState.PAUSED)
        assertThat(pb.durationMs).isWithin(50L).of(5_000L)
        assertThat(pb.positionMs).isEqualTo(0L)
        assertThat(pb.progress).isEqualTo(0f)
    }

    @Test
    fun `an empty trace fails to load rather than playing silence`() {
        val player = TracePlayer()

        val result = player.load(source(Trace.EMPTY))

        assertThat(result.isFailure).isTrue()
        assertThat(player.playback.value.state).isEqualTo(PlaybackState.IDLE)
    }

    @Test
    fun `a malformed csv fails to load`() {
        val player = TracePlayer()
        val broken = object : TraceSource {
            override val id = "broken"
            override val displayName = "broken"
            override val isReproducible = true
            override fun load() = TraceCsv.readFromString("not,a,trace\n")
        }

        assertThat(player.load(broken).isFailure).isTrue()
    }

    @Test
    fun `publishes a recorder status so the live screen renders it unchanged`() {
        // The whole point of playback: same status shape, so the UI cannot tell the
        // difference between a file and live sensors.
        val player = TracePlayer()
        player.load(source(buildTrace(seconds = 4)))

        val status = player.status.value
        assertThat(status.isRecording).isTrue()
        assertThat(status.rates.fusedImuHz).isWithin(5f).of(400f)
        assertThat(status.availability.accelerometer).isTrue()
        assertThat(status.gps.hasFix).isTrue()
    }

    @Test
    fun `speed shown is the fix at the playback position, not the file's last fix`() {
        // Regression: city_ride ends stopped, and the Live screen read 0 km/h
        // throughout its playback because the last fix in the file was shown.
        val moving = buildTrace(seconds = 3)
        val trace = moving.copy(
            gps = moving.gps.mapIndexed { i, fix ->
                fix.copy(speedMps = if (i == moving.gps.lastIndex) 0f else 11f)
            },
        )
        val player = TracePlayer()
        player.load(source(trace))

        assertThat(player.status.value.gps.speedMps).isEqualTo(11f)
    }

    @Test
    fun `snapshotTrace returns the loaded trace so Save works during playback`() {
        val player = TracePlayer()
        val trace = buildTrace(seconds = 3)
        player.load(source(trace))

        assertThat(player.snapshotTrace().imu).hasSize(trace.imu.size)
    }

    @Test
    fun `stop clears everything`() {
        val player = TracePlayer()
        player.load(source(buildTrace(seconds = 3)))

        player.stop()

        assertThat(player.playback.value.state).isEqualTo(PlaybackState.IDLE)
        assertThat(player.snapshotTrace().isEmpty).isTrue()
        assertThat(player.recentMagnitudes()).isEmpty()
    }

    @Test
    fun `loads through CsvTraceSource, the path the debug menu uses`() {
        val csv = TraceCsv.writeToString(buildTrace(seconds = 2))
        val player = TracePlayer()

        val result = player.load(CsvTraceSource.of("bundled.csv", csv))

        assertThat(result.isSuccess).isTrue()
        assertThat(player.playback.value.sourceName).isEqualTo("bundled.csv")
    }

    @Test
    fun `progress is clamped to the unit interval`() {
        val player = TracePlayer()
        player.load(source(buildTrace(seconds = 2)))

        assertThat(player.playback.value.progress).isAtLeast(0f)
        assertThat(player.playback.value.progress).isAtMost(1f)
    }

    private fun source(trace: Trace) = object : TraceSource {
        override val id = "test"
        override val displayName = "test"
        override val isReproducible = true
        override fun load() = trace
    }

    private fun buildTrace(seconds: Int, rateHz: Int = 400): Trace {
        val period = 1_000_000_000L / rateHz
        val imu = (0 until seconds * rateHz).map { i ->
            ImuSample(
                tNanos = i * period,
                ax = 0f, ay = 0f, az = GRAVITY_MPS2,
                lax = 0.1f, lay = 0f, laz = 0f,
                gx = 0f, gy = 0f, gz = 0f,
                qw = 1f, qx = 0f, qy = 0f, qz = 0f,
            )
        }
        val gps = (0 until seconds).map { s ->
            GpsSample(
                tNanos = s * 1_000_000_000L,
                lat = 12.9716, lon = 77.5946,
                speedMps = 11f, bearingDeg = 47f, accuracyM = 5f,
            )
        }
        return Trace(imu, gps)
    }
}
