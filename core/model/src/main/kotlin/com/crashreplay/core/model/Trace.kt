package com.crashreplay.core.model

/**
 * A recorded or synthetic stretch of sensor data.
 *
 * Both streams keep their own timestamps rather than being resampled onto a common
 * clock: IMU arrives at ~200-500 Hz and GPS at ~1 Hz, and every downstream stage
 * (detector, fusion) wants the real arrival times.
 */
data class Trace(
    val imu: List<ImuSample>,
    val gps: List<GpsSample>,
    /**
     * `# key=value` lines from the file's header, e.g. `impact_utc_ms`: the wall-clock
     * time of the impact, which Crash Match compares between two phones.
     */
    val meta: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean get() = imu.isEmpty() && gps.isEmpty()

    /** Monotonic timestamp of the earliest sample in either stream, or null if empty. */
    val startNanos: Long?
        get() = listOfNotNull(imu.firstOrNull()?.tNanos, gps.firstOrNull()?.tNanos).minOrNull()

    /** Monotonic timestamp of the latest sample in either stream, or null if empty. */
    val endNanos: Long?
        get() = listOfNotNull(imu.lastOrNull()?.tNanos, gps.lastOrNull()?.tNanos).maxOrNull()

    val durationNanos: Long
        get() {
            val start = startNanos ?: return 0L
            val end = endNanos ?: return 0L
            return end - start
        }

    val durationSeconds: Double get() = durationNanos / 1_000_000_000.0

    /**
     * The samples from [startNanos] to [endNanos], inclusive, in both streams.
     *
     * Used to cut an incident window out of a longer trace the same way the ring
     * buffer cuts one out of live data, so a trace-driven incident and a live one are
     * the same shape all the way down.
     */
    fun between(startNanos: Long, endNanos: Long): Trace = Trace(
        imu = imu.filter { it.tNanos in startNanos..endNanos },
        gps = gps.filter { it.tNanos in startNanos..endNanos },
    )

    /** Mean IMU rate over the trace, or 0 when there is too little data to tell. */
    val imuRateHz: Double
        get() {
            if (imu.size < 2) return 0.0
            val span = (imu.last().tNanos - imu.first().tNanos) / 1_000_000_000.0
            return if (span <= 0.0) 0.0 else (imu.size - 1) / span
        }

    companion object {
        val EMPTY = Trace(emptyList(), emptyList())
    }
}
