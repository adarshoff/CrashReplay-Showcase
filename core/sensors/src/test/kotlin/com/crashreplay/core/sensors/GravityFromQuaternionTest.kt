package com.crashreplay.core.sensors

import com.crashreplay.core.model.GRAVITY_MPS2
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.sqrt

/**
 * Guards the last-resort path for gravity removal (DESIGN.md: `raw - rotate(q,[0,0,g])`),
 * used when a device reports neither TYPE_LINEAR_ACCELERATION nor TYPE_GRAVITY.
 *
 * A sign or axis error here would not crash anything -- it would quietly bias every
 * horizontal magnitude the detector sees, so each orientation is pinned to the
 * accelerometer reading a real phone gives in that pose.
 */
class GravityFromQuaternionTest {

    @Test
    fun `flat and face up reads plus g on Z`() {
        val g = gravityFromQuaternion(floatArrayOf(1f, 0f, 0f, 0f))

        assertVector(g, 0f, 0f, GRAVITY_MPS2)
    }

    @Test
    fun `face down reads minus g on Z`() {
        // 180 degrees about X.
        val g = gravityFromQuaternion(floatArrayOf(0f, 1f, 0f, 0f))

        assertVector(g, 0f, 0f, -GRAVITY_MPS2)
    }

    @Test
    fun `upright portrait reads plus g on Y`() {
        // 90 degrees about X.
        val g = gravityFromQuaternion(floatArrayOf(HALF_SQRT2, HALF_SQRT2, 0f, 0f))

        assertVector(g, 0f, GRAVITY_MPS2, 0f)
    }

    @Test
    fun `rolled onto its side reads minus g on X`() {
        // 90 degrees about Y.
        val g = gravityFromQuaternion(floatArrayOf(HALF_SQRT2, 0f, HALF_SQRT2, 0f))

        assertVector(g, -GRAVITY_MPS2, 0f, 0f)
    }

    @Test
    fun `yaw alone does not move gravity`() {
        // Rotating about the vertical axis must not change what gravity looks like.
        val g = gravityFromQuaternion(floatArrayOf(HALF_SQRT2, 0f, 0f, HALF_SQRT2))

        assertVector(g, 0f, 0f, GRAVITY_MPS2)
    }

    @Test
    fun `magnitude is always one g whatever the orientation`() {
        // Rotation preserves length; if it does not, the fallback is scaling as well
        // as rotating and every derived acceleration is wrong.
        val orientations = listOf(
            floatArrayOf(1f, 0f, 0f, 0f),
            floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f),
            normalise(0.3f, -0.2f, 0.7f, 0.1f),
            normalise(-0.9f, 0.15f, 0.35f, -0.05f),
            normalise(0.1f, 0.1f, 0.1f, 0.98f),
        )

        orientations.forEach { q ->
            val g = gravityFromQuaternion(q)
            val magnitude = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
            assertThat(magnitude).isWithin(TOL).of(GRAVITY_MPS2)
        }
    }

    private fun assertVector(actual: FloatArray, x: Float, y: Float, z: Float) {
        assertThat(actual[0]).isWithin(TOL).of(x)
        assertThat(actual[1]).isWithin(TOL).of(y)
        assertThat(actual[2]).isWithin(TOL).of(z)
    }

    private fun normalise(w: Float, x: Float, y: Float, z: Float): FloatArray {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return floatArrayOf(w / n, x / n, y / n, z / n)
    }

    private companion object {
        const val TOL = 1e-3f
        val HALF_SQRT2 = sqrt(0.5f)
    }
}
