package com.crashreplay.core.model

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Quaternion helpers shared by the recorder, the synthetic generator and
 * reconstruction. Pure Kotlin so `:core:reconstruction` can use them.
 *
 * Convention throughout the project, matching Android's `TYPE_ROTATION_VECTOR`:
 * the quaternion is stored `(w, x, y, z)` and rotates **device -> world**, where
 * world is ENU (x = East, y = North, z = Up).
 */
object Quaternion {

    /** Identity: device axes aligned with ENU. */
    val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f)

    /**
     * Rotates [v] from the device frame into the world frame: `v_world = R * v`.
     *
     * Uses the standard `v + 2w(u x v) + 2(u x (u x v))` form rather than building a
     * matrix, since callers rotate one vector at a time.
     */
    fun deviceToWorld(q: FloatArray, v: FloatArray): FloatArray {
        val w = q[0]
        val ux = q[1]
        val uy = q[2]
        val uz = q[3]

        // t = 2 * (u x v)
        val tx = 2f * (uy * v[2] - uz * v[1])
        val ty = 2f * (uz * v[0] - ux * v[2])
        val tz = 2f * (ux * v[1] - uy * v[0])

        return floatArrayOf(
            v[0] + w * tx + (uy * tz - uz * ty),
            v[1] + w * ty + (uz * tx - ux * tz),
            v[2] + w * tz + (ux * ty - uy * tx),
        )
    }

    /** Rotates [v] from the world frame into the device frame: `v_device = R^T * v`. */
    fun worldToDevice(q: FloatArray, v: FloatArray): FloatArray =
        deviceToWorld(conjugate(q), v)

    fun conjugate(q: FloatArray): FloatArray = floatArrayOf(q[0], -q[1], -q[2], -q[3])

    fun normalize(q: FloatArray): FloatArray {
        val n = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        return if (n == 0f) IDENTITY.copyOf() else {
            floatArrayOf(q[0] / n, q[1] / n, q[2] / n, q[3] / n)
        }
    }

    /**
     * Gravity as the accelerometer sees it, expressed in the device frame.
     *
     * World gravity in the accelerometer's sign convention is `(0, 0, +g)` -- a phone
     * lying flat and face up reads `+g` on Z, not `-g`. This is `R^T (0,0,g)`, i.e.
     * the third row of the rotation matrix scaled by g.
     */
    fun gravityInDeviceFrame(q: FloatArray): FloatArray {
        val w = q[0]
        val x = q[1]
        val y = q[2]
        val z = q[3]
        return floatArrayOf(
            2f * (x * z - w * y) * GRAVITY_MPS2,
            2f * (y * z + w * x) * GRAVITY_MPS2,
            (1f - 2f * (x * x + y * y)) * GRAVITY_MPS2,
        )
    }

    /**
     * Orientation of a phone lying flat, screen up, with its +Y axis pointing along
     * [bearingDeg] (degrees clockwise from North) -- a phone in a cradle or taped to
     * a tank, which is how the synthetic traces are posed.
     *
     * Device +Y maps to `(sin b, cos b, 0)` in ENU, so this is a rotation of `-b`
     * about the world up axis.
     */
    fun fromHeadingDeg(bearingDeg: Float): FloatArray {
        val half = (-bearingDeg.toDouble() * DEG_TO_RAD / 2.0)
        return floatArrayOf(cos(half).toFloat(), 0f, 0f, sin(half).toFloat())
    }

    /** Rotation of [angleDeg] about an arbitrary unit axis. */
    fun fromAxisAngle(ax: Float, ay: Float, az: Float, angleDeg: Float): FloatArray {
        val n = sqrt(ax * ax + ay * ay + az * az)
        if (n == 0f) return IDENTITY.copyOf()
        val half = angleDeg.toDouble() * DEG_TO_RAD / 2.0
        val s = (sin(half) / n).toFloat()
        return floatArrayOf(cos(half).toFloat(), ax * s, ay * s, az * s)
    }

    /** Hamilton product: the rotation [a] followed by [b] applied in world terms. */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
        a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0],
    )

    /** Smallest angle in degrees between two orientations. */
    fun angleBetweenDeg(a: FloatArray, b: FloatArray): Float {
        val na = normalize(a)
        val nb = normalize(b)
        var dot = na[0] * nb[0] + na[1] * nb[1] + na[2] * nb[2] + na[3] * nb[3]
        // q and -q are the same orientation.
        if (dot < 0f) dot = -dot
        val clamped = dot.coerceIn(-1f, 1f).toDouble()
        return (2.0 * kotlin.math.acos(clamped) * RAD_TO_DEG).toFloat()
    }

    const val DEG_TO_RAD = Math.PI / 180.0
    const val RAD_TO_DEG = 180.0 / Math.PI
}
