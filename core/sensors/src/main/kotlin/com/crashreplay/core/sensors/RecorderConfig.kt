package com.crashreplay.core.sensors

import android.hardware.SensorManager

data class RecorderConfig(
    /** Rolling window kept in memory. DESIGN.md: 30 s. */
    val bufferSeconds: Int = 30,

    /**
     * Ring buffer sizing headroom. Over-sizing costs ~72 bytes per slot;
     * under-sizing silently shortens the window when the device delivers faster.
     */
    val maxImuRateHz: Int = 600,

    /** A hint only. What the device actually delivers is measured and displayed. */
    val requestedDelayUs: Int = SensorManager.SENSOR_DELAY_FASTEST,

    /** Points retained for the live |acceleration| graph. */
    val graphPoints: Int = 300,

    /** Target graph sample rate; fused samples are decimated down to this. */
    val graphHz: Int = 50,

    /** How often the status snapshot is republished to the UI. */
    val statusIntervalMs: Long = 200L,

    /** Minimum interval requested from LocationManager. 0 = as fast as it will give. */
    val gpsMinIntervalMs: Long = 0L,

    val gpsMinDistanceM: Float = 0f,
)
