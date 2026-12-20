package com.crashreplay.core.sensors

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ImuRingBufferTest {

    @Test
    fun `starts empty`() {
        val buffer = ImuRingBuffer(4)

        assertThat(buffer.isEmpty).isTrue()
        assertThat(buffer.size).isEqualTo(0)
        assertThat(buffer.snapshot()).isEmpty()
        assertThat(buffer.oldestNanos()).isNull()
        assertThat(buffer.newestNanos()).isNull()
    }

    @Test
    fun `returns samples oldest first before wrapping`() {
        val buffer = ImuRingBuffer(4)
        buffer.push(10L)
        buffer.push(20L)
        buffer.push(30L)

        assertThat(buffer.size).isEqualTo(3)
        assertThat(buffer.snapshot().map { it.tNanos }).containsExactly(10L, 20L, 30L).inOrder()
        assertThat(buffer.oldestNanos()).isEqualTo(10L)
        assertThat(buffer.newestNanos()).isEqualTo(30L)
    }

    @Test
    fun `evicts oldest once full`() {
        val buffer = ImuRingBuffer(3)
        listOf(10L, 20L, 30L, 40L, 50L).forEach { buffer.push(it) }

        assertThat(buffer.size).isEqualTo(3)
        assertThat(buffer.snapshot().map { it.tNanos }).containsExactly(30L, 40L, 50L).inOrder()
        assertThat(buffer.oldestNanos()).isEqualTo(30L)
        assertThat(buffer.newestNanos()).isEqualTo(50L)
    }

    @Test
    fun `survives many wraps`() {
        val buffer = ImuRingBuffer(8)
        repeat(1000) { buffer.push(it.toLong()) }

        assertThat(buffer.size).isEqualTo(8)
        assertThat(buffer.snapshot().map { it.tNanos })
            .containsExactly(992L, 993L, 994L, 995L, 996L, 997L, 998L, 999L).inOrder()
    }

    @Test
    fun `values are not mixed between samples across a wrap`() {
        val buffer = ImuRingBuffer(3)
        // ax encodes the sample index so any stride/offset error shows up.
        repeat(10) { i -> buffer.push(tNanos = i.toLong(), ax = i.toFloat()) }

        val snapshot = buffer.snapshot()
        snapshot.forEach { sample ->
            assertThat(sample.ax).isEqualTo(sample.tNanos.toFloat())
        }
    }

    @Test
    fun `all thirteen components round trip`() {
        val buffer = ImuRingBuffer(2)
        buffer.write(
            tNanos = 7L,
            ax = 1f, ay = 2f, az = 3f,
            lax = 4f, lay = 5f, laz = 6f,
            gx = 7f, gy = 8f, gz = 9f,
            qw = 10f, qx = 11f, qy = 12f, qz = 13f,
        )

        val s = buffer.snapshot().single()
        assertThat(listOf(s.ax, s.ay, s.az)).containsExactly(1f, 2f, 3f).inOrder()
        assertThat(listOf(s.lax, s.lay, s.laz)).containsExactly(4f, 5f, 6f).inOrder()
        assertThat(listOf(s.gx, s.gy, s.gz)).containsExactly(7f, 8f, 9f).inOrder()
        assertThat(listOf(s.qw, s.qx, s.qy, s.qz)).containsExactly(10f, 11f, 12f, 13f).inOrder()
    }

    @Test
    fun `snapshotRange selects an inclusive window`() {
        val buffer = ImuRingBuffer(16)
        (1..10).forEach { buffer.push(it * 100L) }

        val window = buffer.snapshotRange(300L, 600L)

        assertThat(window.map { it.tNanos }).containsExactly(300L, 400L, 500L, 600L).inOrder()
    }

    @Test
    fun `snapshotRange works across a wrap`() {
        val buffer = ImuRingBuffer(5)
        (1..8).forEach { buffer.push(it * 100L) }
        // Retained: 400..800

        val window = buffer.snapshotRange(500L, 700L)

        assertThat(window.map { it.tNanos }).containsExactly(500L, 600L, 700L).inOrder()
    }

    @Test
    fun `snapshotRange clamps to what is still retained`() {
        val buffer = ImuRingBuffer(3)
        (1..6).forEach { buffer.push(it * 100L) }
        // Retained: 400, 500, 600

        assertThat(buffer.snapshotRange(0L, 10_000L).map { it.tNanos })
            .containsExactly(400L, 500L, 600L).inOrder()
    }

    @Test
    fun `snapshotRange returns empty when the window misses the data`() {
        val buffer = ImuRingBuffer(4)
        (1..4).forEach { buffer.push(it * 100L) }

        assertThat(buffer.snapshotRange(1000L, 2000L)).isEmpty()
        assertThat(buffer.snapshotRange(1L, 50L)).isEmpty()
        assertThat(buffer.snapshotRange(600L, 100L)).isEmpty()
    }

    @Test
    fun `countSince matches snapshotRange without allocating`() {
        val buffer = ImuRingBuffer(16)
        (1..10).forEach { buffer.push(it * 100L) }

        listOf(0L, 100L, 550L, 1000L, 2000L).forEach { from ->
            assertThat(buffer.countSince(from))
                .isEqualTo(buffer.snapshotRange(from, Long.MAX_VALUE).size)
        }
    }

    @Test
    fun `countSince across a wrap counts only what is retained`() {
        val buffer = ImuRingBuffer(3)
        (1..6).forEach { buffer.push(it * 100L) }
        // Retained: 400, 500, 600

        assertThat(buffer.countSince(0L)).isEqualTo(3)
        assertThat(buffer.countSince(500L)).isEqualTo(2)
        assertThat(buffer.countSince(700L)).isEqualTo(0)
    }

    @Test
    fun `a device slower than the sizing rate over-retains, so callers must trim by time`() {
        // Regression guard for a defect found on hardware: capacity is sized with rate
        // headroom (30 s x 600 Hz), but a device delivering 500 Hz fills those 18 000
        // slots with 36 s of data. Anything promising "the last 30 s" must cut by
        // timestamp, not trust the ring to be the right length.
        val buffer = ImuRingBuffer.forDuration(seconds = 30, maxRateHz = 600)
        val periodNanos = 1_000_000_000L / 500 // the device's real 500 Hz
        repeat(buffer.capacity) { i -> buffer.push(i * periodNanos) }

        val spanSeconds = (buffer.newestNanos()!! - buffer.oldestNanos()!!) / 1e9
        assertThat(spanSeconds).isGreaterThan(35.0)

        val newest = buffer.newestNanos()!!
        val trimmed = buffer.snapshotRange(newest - 30_000_000_000L, newest)
        val trimmedSpan = (trimmed.last().tNanos - trimmed.first().tNanos) / 1e9
        assertThat(trimmedSpan).isWithin(0.01).of(30.0)
    }

    @Test
    fun `clear empties the buffer`() {
        val buffer = ImuRingBuffer(4)
        (1..4).forEach { buffer.push(it.toLong()) }

        buffer.clear()

        assertThat(buffer.isEmpty).isTrue()
        assertThat(buffer.snapshot()).isEmpty()
    }

    @Test
    fun `forDuration sizes for the stated rate`() {
        val buffer = ImuRingBuffer.forDuration(seconds = 30, maxRateHz = 500)

        assertThat(buffer.capacity).isEqualTo(15_000)
    }

    @Test
    fun `rejects a non-positive capacity`() {
        val error = runCatching { ImuRingBuffer(0) }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun ImuRingBuffer.push(tNanos: Long, ax: Float = 0f) = write(
        tNanos = tNanos,
        ax = ax, ay = 0f, az = 0f,
        lax = 0f, lay = 0f, laz = 0f,
        gx = 0f, gy = 0f, gz = 0f,
        qw = 1f, qx = 0f, qy = 0f, qz = 0f,
    )
}
