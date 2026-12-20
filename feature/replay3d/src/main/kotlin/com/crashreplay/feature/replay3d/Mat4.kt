package com.crashreplay.feature.replay3d

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A 4x4 matrix in the column-major order OpenGL expects.
 *
 * Written by hand rather than using `android.opengl.Matrix`, which would be the
 * obvious choice. That class lives in `android.jar`, and this project's unit tests run
 * with `isReturnDefaultValues = true` -- so every call would silently return zeros and
 * every camera test would pass against a matrix full of nothing. That is exactly how
 * the `org.json` stub wasted an afternoon in Phase 7; once is enough.
 *
 * The maths here is ordinary, and being ordinary it can be tested.
 */
@Suppress("detekt.MagicNumber")
object Mat4 {

    fun identity() = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    /** `out = a * b`, both column-major. */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[k * 4 + row] * b[col * 4 + k]
                }
                out[col * 4 + row] = sum
            }
        }
        return out
    }

    /**
     * Right-handed perspective projection.
     *
     * [fovYDeg] is the vertical field of view; [near] and [far] are positive distances.
     */
    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(Math.toRadians(fovYDeg.toDouble() / 2.0)).toFloat()
        val out = FloatArray(16)
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) / (near - far)
        out[11] = -1f
        out[14] = 2f * far * near / (near - far)
        return out
    }

    /** Right-handed view matrix looking from [eye] at [target], with [up] roughly up. */
    fun lookAt(eye: Vec3, target: Vec3, up: Vec3 = Vec3(0f, 1f, 0f)): FloatArray {
        val forward = (target - eye).normalised()
        val side = forward.cross(up).normalised()
        // Recomputed so the basis stays orthogonal even when `up` is not perpendicular.
        val trueUp = side.cross(forward)

        val out = floatArrayOf(
            side.x, trueUp.x, -forward.x, 0f,
            side.y, trueUp.y, -forward.y, 0f,
            side.z, trueUp.z, -forward.z, 0f,
            0f, 0f, 0f, 1f,
        )
        out[12] = -side.dot(eye)
        out[13] = -trueUp.dot(eye)
        out[14] = forward.dot(eye)
        return out
    }

    fun translation(x: Float, y: Float, z: Float): FloatArray = identity().also {
        it[12] = x
        it[13] = y
        it[14] = z
    }

    /** Rotation about the Y axis, degrees, counter-clockwise seen from above. */
    fun rotationY(degrees: Float): FloatArray {
        val r = Math.toRadians(degrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(
            c, 0f, -s, 0f,
            0f, 1f, 0f, 0f,
            s, 0f, c, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    /** Rotation about the Z axis, degrees; Y turns towards -X for a positive angle. */
    fun rotationZ(degrees: Float): FloatArray {
        val r = Math.toRadians(degrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(
            c, s, 0f, 0f,
            -s, c, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    fun scale(factor: Float): FloatArray = identity().also {
        it[0] = factor
        it[5] = factor
        it[10] = factor
    }

    /** Transforms a point (w = 1), returning it divided through by w. */
    fun project(m: FloatArray, p: Vec3): Vec3 {
        val x = m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12]
        val y = m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13]
        val z = m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]
        val w = m[3] * p.x + m[7] * p.y + m[11] * p.z + m[15]
        return if (w == 0f) Vec3(x, y, z) else Vec3(x / w, y / w, z / w)
    }
}

/** A point or direction in world space. Metres, Y up. */
data class Vec3(val x: Float, val y: Float, val z: Float) {

    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(k: Float) = Vec3(x * k, y * k, z * k)

    fun dot(other: Vec3) = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3) = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    val length: Float get() = sqrt(dot(this))

    fun normalised(): Vec3 {
        val l = length
        return if (l < 1e-6f) Vec3(0f, 0f, 0f) else Vec3(x / l, y / l, z / l)
    }
}
