package com.crashreplay.core.sensors

/** Where gravity-removed acceleration is coming from on this device. */
enum class LinearAccelSource {
    /** `TYPE_LINEAR_ACCELERATION` reported by the platform. Preferred. */
    HARDWARE,

    /** `TYPE_GRAVITY` subtracted from the raw accelerometer. */
    GRAVITY_SENSOR,

    /** Gravity rotated into the device frame from the rotation vector. Last resort. */
    ROTATION_VECTOR,

    /** Nothing usable yet. */
    UNAVAILABLE,
}

/**
 * Measured delivery rates, in Hz, averaged over the last second.
 *
 * These are measured, not requested: `SENSOR_DELAY_FASTEST` is a hint, and what the
 * device actually delivers is the number that matters for the detector. Phase 1's
 * check is to read the real IMU rate off this screen.
 */
data class SensorRates(
    val accelerometerHz: Float = 0f,
    val linearAccelerationHz: Float = 0f,
    val gyroscopeHz: Float = 0f,
    val rotationVectorHz: Float = 0f,
    /** Rate at which fused [com.crashreplay.core.model.ImuSample]s reach the buffer. */
    val fusedImuHz: Float = 0f,
)

/** Whether a sensor is present on this device at all. */
data class SensorAvailability(
    val accelerometer: Boolean = false,
    val linearAcceleration: Boolean = false,
    val gyroscope: Boolean = false,
    val rotationVector: Boolean = false,
    val gravity: Boolean = false,
) {
    /** Without an accelerometer there is nothing to record. */
    val canRecord: Boolean get() = accelerometer
}

data class GpsStatus(
    val providerEnabled: Boolean = false,
    val permissionGranted: Boolean = false,
    val hasFix: Boolean = false,
    val lastFixAgeSeconds: Double? = null,
    val accuracyM: Float? = null,
    val speedMps: Float? = null,
    val bearingDeg: Float? = null,
    val satellitesUsed: Int? = null,
)

data class RecorderStatus(
    val isRecording: Boolean = false,
    val rates: SensorRates = SensorRates(),
    val availability: SensorAvailability = SensorAvailability(),
    val gps: GpsStatus = GpsStatus(),
    val linearAccelSource: LinearAccelSource = LinearAccelSource.UNAVAILABLE,
    /** Samples currently held in the ring buffer. */
    val bufferedImuSamples: Int = 0,
    /** Wall time spanned by the buffer, capped by its capacity. */
    val bufferedSeconds: Double = 0.0,
    val bufferedGpsFixes: Int = 0,
    /** Latest |linear acceleration| in g, for the headline readout. */
    val currentLinearG: Float = 0f,
    /** Set when the sensor clock and the system clock disagree; see SensorRecorder. */
    val clockWarning: String? = null,
    /** Near-misses this ride: counts only, no time or place kept. */
    val harshSpeedChanges: Int = 0,
    val sharpSwerves: Int = 0,
)
