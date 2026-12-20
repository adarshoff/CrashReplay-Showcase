package com.crashreplay.core.model

import kotlin.math.sqrt

/**
 * One IMU reading, device frame. Exactly the shape defined in DESIGN.md.
 *
 * Two acceleration triples are carried because they answer different questions and
 * neither substitutes for the other:
 *  - [ax]/[ay]/[az] are RAW (`TYPE_ACCELEROMETER`, gravity included). Free fall is
 *    `|a| ~ 0`, so drop rejection needs raw -- it is invisible in linear acceleration.
 *  - [lax]/[lay]/[laz] are gravity-removed (`TYPE_LINEAR_ACCELERATION`), used by the
 *    detector and by earth-frame rotation in :core:reconstruction.
 *
 * @param tNanos monotonic timestamp (`SystemClock.elapsedRealtimeNanos()` when live).
 */
data class ImuSample(
    val tNanos: Long,
    val ax: Float, val ay: Float, val az: Float, // m/s², device frame, raw
    val lax: Float, val lay: Float, val laz: Float, // m/s², device frame, gravity removed
    val gx: Float, val gy: Float, val gz: Float, // rad/s, device frame
    val qw: Float, val qx: Float, val qy: Float, val qz: Float, // rotation vector quaternion
) {
    /** Magnitude of raw acceleration in m/s². Near zero during free fall. */
    val rawMagnitude: Float get() = sqrt(ax * ax + ay * ay + az * az)

    /** Magnitude of gravity-removed acceleration in m/s². */
    val linearMagnitude: Float get() = sqrt(lax * lax + lay * lay + laz * laz)
}

/**
 * One GPS fix. [speedMps] and [bearingDeg] are null when the platform does not
 * report them for this fix -- callers must not substitute zero.
 */
data class GpsSample(
    val tNanos: Long,
    val lat: Double,
    val lon: Double,
    val speedMps: Float?,
    val bearingDeg: Float?,
    val accuracyM: Float,
)

/** Standard gravity, m/s². */
const val GRAVITY_MPS2: Float = 9.80665f
