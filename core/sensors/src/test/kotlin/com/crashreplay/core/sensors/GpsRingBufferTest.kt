package com.crashreplay.core.sensors

import com.crashreplay.core.model.GpsSample
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GpsRingBufferTest {

    @Test
    fun `starts empty`() {
        val buffer = GpsRingBuffer(4)

        assertThat(buffer.isEmpty).isTrue()
        assertThat(buffer.snapshot()).isEmpty()
        assertThat(buffer.latest()).isNull()
    }

    @Test
    fun `returns fixes oldest first`() {
        val buffer = GpsRingBuffer(4)
        listOf(10L, 20L, 30L).forEach { buffer.write(fix(it)) }

        assertThat(buffer.snapshot().map { it.tNanos }).containsExactly(10L, 20L, 30L).inOrder()
        assertThat(buffer.latest()?.tNanos).isEqualTo(30L)
    }

    @Test
    fun `evicts oldest once full`() {
        val buffer = GpsRingBuffer(3)
        listOf(10L, 20L, 30L, 40L, 50L).forEach { buffer.write(fix(it)) }

        assertThat(buffer.size).isEqualTo(3)
        assertThat(buffer.snapshot().map { it.tNanos }).containsExactly(30L, 40L, 50L).inOrder()
        assertThat(buffer.latest()?.tNanos).isEqualTo(50L)
    }

    @Test
    fun `snapshotRange selects an inclusive window across a wrap`() {
        val buffer = GpsRingBuffer(5)
        (1..8).forEach { buffer.write(fix(it * 100L)) }
        // Retained: 400..800

        assertThat(buffer.snapshotRange(500L, 700L).map { it.tNanos })
            .containsExactly(500L, 600L, 700L).inOrder()
    }

    @Test
    fun `nullable speed and bearing survive the buffer`() {
        val buffer = GpsRingBuffer(2)
        buffer.write(fix(1L).copy(speedMps = null, bearingDeg = null))

        val stored = buffer.latest()!!
        // A fix without Doppler must stay null. Storing it as 0 would read as
        // "stationary" to the detector and to Phase 4 fusion.
        assertThat(stored.speedMps).isNull()
        assertThat(stored.bearingDeg).isNull()
    }

    @Test
    fun `clear empties the buffer`() {
        val buffer = GpsRingBuffer(4)
        (1..4).forEach { buffer.write(fix(it.toLong())) }

        buffer.clear()

        assertThat(buffer.isEmpty).isTrue()
        assertThat(buffer.latest()).isNull()
    }

    @Test
    fun `rejects a non-positive capacity`() {
        val error = runCatching { GpsRingBuffer(0) }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun fix(tNanos: Long) = GpsSample(
        tNanos = tNanos,
        lat = 12.9716,
        lon = 77.5946,
        speedMps = 10f,
        bearingDeg = 90f,
        accuracyM = 5f,
    )
}
