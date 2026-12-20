package com.crashreplay.core.sensors

import com.crashreplay.core.model.ImuSample

/**
 * Fixed-capacity ring buffer of IMU samples, oldest evicted first.
 *
 * Values live in pre-allocated primitive arrays rather than a list of [ImuSample]
 * objects: at up to ~500 Hz an object per sample would be ~15 000 allocations every
 * 30 s, and GC pauses on the sampling thread are exactly what corrupts a rate
 * measurement. [write] allocates nothing. [snapshot] does allocate, but it runs once
 * per save, not once per sample.
 *
 * Single writer (the recorder's HandlerThread), multiple readers (UI, exporter).
 * Guarded by a plain monitor: at 500 Hz the write path takes one uncontended lock
 * every 2 ms, which is far cheaper than the correctness cost of a lock-free design
 * that has to survive the writer lapping a reader mid-copy.
 */
class ImuRingBuffer(val capacity: Int) {

    init {
        require(capacity > 0) { "capacity must be positive, was $capacity" }
    }

    private val lock = Any()
    private val timestamps = LongArray(capacity)
    private val values = FloatArray(capacity * STRIDE)

    /** Index of the next slot to write. */
    private var head = 0
    private var count = 0

    val size: Int get() = synchronized(lock) { count }

    val isEmpty: Boolean get() = size == 0

    fun write(
        tNanos: Long,
        ax: Float, ay: Float, az: Float,
        lax: Float, lay: Float, laz: Float,
        gx: Float, gy: Float, gz: Float,
        qw: Float, qx: Float, qy: Float, qz: Float,
    ) = synchronized(lock) {
        val base = head * STRIDE
        timestamps[head] = tNanos
        values[base + 0] = ax
        values[base + 1] = ay
        values[base + 2] = az
        values[base + 3] = lax
        values[base + 4] = lay
        values[base + 5] = laz
        values[base + 6] = gx
        values[base + 7] = gy
        values[base + 8] = gz
        values[base + 9] = qw
        values[base + 10] = qx
        values[base + 11] = qy
        values[base + 12] = qz

        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    /** All buffered samples, oldest first. */
    fun snapshot(): List<ImuSample> = synchronized(lock) {
        buildSnapshot(0, count)
    }

    /**
     * Buffered samples with `fromNanos <= tNanos <= toNanos`, oldest first.
     * Used by Phase 3 to cut the 20 s-before / 10 s-after incident window.
     */
    fun snapshotRange(fromNanos: Long, toNanos: Long): List<ImuSample> = synchronized(lock) {
        if (count == 0 || fromNanos > toNanos) return emptyList()

        // Timestamps are monotonic, so the wanted span is contiguous: binary search
        // both ends rather than scanning 15 000 samples.
        val first = lowerBound(fromNanos)
        val last = upperBound(toNanos)
        if (first >= last) emptyList() else buildSnapshot(first, last - first)
    }

    /**
     * Number of samples with `tNanos >= fromNanos`, without building a snapshot.
     * Status is republished several times a second; materialising 15 000 objects
     * each time just to count them would be absurd.
     */
    fun countSince(fromNanos: Long): Int = synchronized(lock) {
        if (count == 0) 0 else count - lowerBound(fromNanos)
    }

    fun clear() = synchronized(lock) {
        head = 0
        count = 0
    }

    /** Timestamp of the oldest retained sample, or null when empty. */
    fun oldestNanos(): Long? = synchronized(lock) {
        if (count == 0) null else timestamps[startIndex()]
    }

    /** Timestamp of the newest sample, or null when empty. */
    fun newestNanos(): Long? = synchronized(lock) {
        if (count == 0) null else timestamps[(head - 1 + capacity) % capacity]
    }

    // --- internals; all callers already hold the lock ---

    private fun startIndex(): Int = if (count < capacity) 0 else head

    /** Logical index [0, count) -> physical slot. */
    private fun slotOf(logical: Int): Int = (startIndex() + logical) % capacity

    private fun buildSnapshot(fromLogical: Int, length: Int): List<ImuSample> {
        val out = ArrayList<ImuSample>(length)
        for (n in 0 until length) {
            val slot = slotOf(fromLogical + n)
            val base = slot * STRIDE
            out += ImuSample(
                tNanos = timestamps[slot],
                ax = values[base + 0], ay = values[base + 1], az = values[base + 2],
                lax = values[base + 3], lay = values[base + 4], laz = values[base + 5],
                gx = values[base + 6], gy = values[base + 7], gz = values[base + 8],
                qw = values[base + 9], qx = values[base + 10],
                qy = values[base + 11], qz = values[base + 12],
            )
        }
        return out
    }

    /** First logical index whose timestamp is >= [target]. */
    private fun lowerBound(target: Long): Int {
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (timestamps[slotOf(mid)] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** First logical index whose timestamp is > [target]. */
    private fun upperBound(target: Long): Int {
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (timestamps[slotOf(mid)] <= target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        /** Floats per sample: ax ay az lax lay laz gx gy gz qw qx qy qz. */
        const val STRIDE = 13

        /**
         * Capacity for [seconds] of headroom at [maxRateHz].
         * Default 600 Hz covers `SENSOR_DELAY_FASTEST` on current flagships with margin;
         * over-sizing costs ~72 bytes per slot, under-sizing silently drops history.
         */
        fun forDuration(seconds: Int, maxRateHz: Int = 600): ImuRingBuffer =
            ImuRingBuffer(seconds * maxRateHz)
    }
}
