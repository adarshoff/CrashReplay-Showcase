package com.crashreplay.core.sensors

import com.crashreplay.core.model.GpsSample

/**
 * Fixed-capacity ring buffer of GPS fixes, oldest evicted first.
 *
 * Unlike [ImuRingBuffer] this stores objects: fixes arrive at ~1 Hz, so an
 * allocation per sample is irrelevant, and [GpsSample] has nullable fields that
 * primitive arrays cannot represent without a sentinel -- and a sentinel is exactly
 * how "speed unknown" silently becomes "speed 0".
 */
class GpsRingBuffer(val capacity: Int) {

    init {
        require(capacity > 0) { "capacity must be positive, was $capacity" }
    }

    private val lock = Any()
    private val samples = arrayOfNulls<GpsSample>(capacity)
    private var head = 0
    private var count = 0

    val size: Int get() = synchronized(lock) { count }

    val isEmpty: Boolean get() = size == 0

    fun write(sample: GpsSample) = synchronized(lock) {
        samples[head] = sample
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun snapshot(): List<GpsSample> = synchronized(lock) {
        buildSnapshot(0, count)
    }

    fun snapshotRange(fromNanos: Long, toNanos: Long): List<GpsSample> = synchronized(lock) {
        if (count == 0 || fromNanos > toNanos) return emptyList()
        buildSnapshot(0, count).filter { it.tNanos in fromNanos..toNanos }
    }

    /** Most recent fix, or null if none has arrived. */
    fun latest(): GpsSample? = synchronized(lock) {
        if (count == 0) null else samples[(head - 1 + capacity) % capacity]
    }

    fun clear() = synchronized(lock) {
        head = 0
        count = 0
        samples.fill(null)
    }

    private fun buildSnapshot(fromLogical: Int, length: Int): List<GpsSample> {
        val start = if (count < capacity) 0 else head
        val out = ArrayList<GpsSample>(length)
        for (n in 0 until length) {
            out += samples[(start + fromLogical + n) % capacity] ?: continue
        }
        return out
    }

    companion object {
        /** GPS tops out around 5 Hz; the default leaves room for burst deliveries. */
        fun forDuration(seconds: Int, maxRateHz: Int = 10): GpsRingBuffer =
            GpsRingBuffer(seconds * maxRateHz)
    }
}
