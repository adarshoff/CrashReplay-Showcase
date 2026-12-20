package com.crashreplay.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SamplesTest {

    @Test
    fun `phone at rest reads about 1g raw and about 0 linear`() {
        val atRest = imuSample(az = GRAVITY_MPS2)

        assertThat(atRest.rawMagnitude).isWithin(TOLERANCE).of(GRAVITY_MPS2)
        assertThat(atRest.linearMagnitude).isWithin(TOLERANCE).of(0f)
    }

    @Test
    fun `free fall reads about 0 raw -- the signature drop rejection relies on`() {
        val falling = imuSample(az = 0f)

        assertThat(falling.rawMagnitude).isWithin(TOLERANCE).of(0f)
    }

    @Test
    fun `linear magnitude is independent of orientation`() {
        // Same 3 m/s² horizontal push, phone held flat vs on its side.
        val flat = imuSample(az = GRAVITY_MPS2, lax = 3f)
        val onSide = imuSample(ay = GRAVITY_MPS2, laz = 3f)

        assertThat(flat.linearMagnitude).isWithin(TOLERANCE).of(onSide.linearMagnitude)
    }

    @Test
    fun `gps sample keeps missing speed and bearing null rather than zero`() {
        val noDoppler = GpsSample(
            tNanos = 0L,
            lat = 12.9716,
            lon = 77.5946,
            speedMps = null,
            bearingDeg = null,
            accuracyM = 12f,
        )

        assertThat(noDoppler.speedMps).isNull()
        assertThat(noDoppler.bearingDeg).isNull()
    }

    private fun imuSample(
        ax: Float = 0f, ay: Float = 0f, az: Float = 0f,
        lax: Float = 0f, lay: Float = 0f, laz: Float = 0f,
    ) = ImuSample(
        tNanos = 0L,
        ax = ax, ay = ay, az = az,
        lax = lax, lay = lay, laz = laz,
        gx = 0f, gy = 0f, gz = 0f,
        qw = 1f, qx = 0f, qy = 0f, qz = 0f,
    )

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
