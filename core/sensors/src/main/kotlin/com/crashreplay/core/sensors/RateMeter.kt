package com.crashreplay.core.sensors

/**
 * Measures event delivery rate over a sliding window.
 *
 * Confined to the sampling thread except for [hz], which is volatile so the UI can
 * read it without a lock.
 */
class RateMeter(private val windowNanos: Long = 1_000_000_000L) {

    private var count = 0
    private var windowStartNanos = 0L

    @Volatile
    var hz: Float = 0f
        private set

    fun tick(nowNanos: Long) {
        if (windowStartNanos == 0L) {
            windowStartNanos = nowNanos
            count = 1
            return
        }
        count++

        val elapsed = nowNanos - windowStartNanos
        if (elapsed >= windowNanos) {
            hz = count * 1_000_000_000f / elapsed
            windowStartNanos = nowNanos
            count = 0
        }
    }

    fun reset() {
        count = 0
        windowStartNanos = 0L
        hz = 0f
    }
}
