package com.crashreplay.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.sqrt

class QuaternionTest {

    @Test
    fun `identity rotates nothing`() {
        val v = floatArrayOf(1f, 2f, 3f)

        assertVector(Quaternion.deviceToWorld(Quaternion.IDENTITY, v), 1f, 2f, 3f)
        assertVector(Quaternion.worldToDevice(Quaternion.IDENTITY, v), 1f, 2f, 3f)
    }

    @Test
    fun `worldToDevice undoes deviceToWorld`() {
        val q = Quaternion.normalize(floatArrayOf(0.3f, -0.2f, 0.7f, 0.1f))
        val v = floatArrayOf(1.5f, -2.25f, 0.75f)

        val roundTripped = Quaternion.worldToDevice(q, Quaternion.deviceToWorld(q, v))

        assertVector(roundTripped, v[0], v[1], v[2])
    }

    @Test
    fun `rotation preserves length`() {
        val q = Quaternion.normalize(floatArrayOf(-0.9f, 0.15f, 0.35f, -0.05f))
        val v = floatArrayOf(3f, -4f, 12f) // length 13

        val r = Quaternion.deviceToWorld(q, v)

        assertThat(sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2])).isWithin(TOL).of(13f)
    }

    @Test
    fun `heading zero points device forward axis at North`() {
        // Device +Y is "forward"; at bearing 0 that must be world North = +Y.
        val q = Quaternion.fromHeadingDeg(0f)

        assertVector(Quaternion.deviceToWorld(q, FORWARD), 0f, 1f, 0f)
    }

    @Test
    fun `heading ninety points device forward axis at East`() {
        val q = Quaternion.fromHeadingDeg(90f)

        assertVector(Quaternion.deviceToWorld(q, FORWARD), 1f, 0f, 0f)
    }

    @Test
    fun `heading ninety puts device right axis at South`() {
        // Facing East, the vehicle's right-hand side faces South.
        val q = Quaternion.fromHeadingDeg(90f)

        assertVector(Quaternion.deviceToWorld(q, RIGHT), 0f, -1f, 0f)
    }

    @Test
    fun `a flat phone reads plus one g on Z whatever its heading`() {
        // Yaw must not move gravity. If it does, every synthetic trace is wrong.
        listOf(0f, 47f, 90f, 180f, 271f, 359f).forEach { bearing ->
            val g = Quaternion.gravityInDeviceFrame(Quaternion.fromHeadingDeg(bearing))
            assertVector(g, 0f, 0f, GRAVITY_MPS2, "bearing $bearing")
        }
    }

    @Test
    fun `gravityInDeviceFrame agrees with rotating world gravity by hand`() {
        // Two independent routes to the same vector: the closed form, and rotating
        // (0,0,g) with the general rotation. They must not disagree.
        listOf(
            Quaternion.fromHeadingDeg(33f),
            Quaternion.fromAxisAngle(1f, 0f, 0f, 90f),
            Quaternion.fromAxisAngle(0f, 1f, 0f, 45f),
            Quaternion.normalize(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f)),
        ).forEach { q ->
            val closedForm = Quaternion.gravityInDeviceFrame(q)
            val rotated = Quaternion.worldToDevice(q, floatArrayOf(0f, 0f, GRAVITY_MPS2))
            assertVector(closedForm, rotated[0], rotated[1], rotated[2])
        }
    }

    @Test
    fun `angleBetween treats q and minus q as the same orientation`() {
        val q = Quaternion.fromHeadingDeg(40f)
        val negated = floatArrayOf(-q[0], -q[1], -q[2], -q[3])

        assertThat(Quaternion.angleBetweenDeg(q, negated)).isWithin(1e-2f).of(0f)
    }

    @Test
    fun `angleBetween measures a known yaw change`() {
        val a = Quaternion.fromHeadingDeg(10f)
        val b = Quaternion.fromHeadingDeg(40f)

        assertThat(Quaternion.angleBetweenDeg(a, b)).isWithin(1e-2f).of(30f)
    }

    @Test
    fun `multiply composes rotations`() {
        val yaw30 = Quaternion.fromAxisAngle(0f, 0f, 1f, 30f)
        val yaw60 = Quaternion.fromAxisAngle(0f, 0f, 1f, 60f)

        val composed = Quaternion.multiply(yaw30, yaw60)

        assertThat(Quaternion.angleBetweenDeg(composed, Quaternion.fromAxisAngle(0f, 0f, 1f, 90f)))
            .isWithin(1e-2f).of(0f)
    }

    private fun assertVector(a: FloatArray, x: Float, y: Float, z: Float, why: String = "") {
        assertThat(a[0]).isWithin(TOL).of(x)
        assertThat(a[1]).isWithin(TOL).of(y)
        assertThat(a[2]).isWithin(TOL).of(z)
    }

    private companion object {
        const val TOL = 1e-3f
        val FORWARD = floatArrayOf(0f, 1f, 0f)
        val RIGHT = floatArrayOf(1f, 0f, 0f)
    }
}
