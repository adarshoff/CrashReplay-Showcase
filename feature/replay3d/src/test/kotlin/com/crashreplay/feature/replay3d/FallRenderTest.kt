package com.crashreplay.feature.replay3d

import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.PathPoint
import com.crashreplay.core.reconstruction.Side
import com.crashreplay.core.reconstruction.SpeedPoint
import com.crashreplay.core.reconstruction.TimelineEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The 3D view used to show a vehicle that fell over driving on upright -- the replay
 * contradicting its own timeline in the most dramatic case it has.
 */
class FallRenderTest {

    private fun scene(side: Side?, type: VehicleType = VehicleType.TWO_WHEELER) = SceneGeometry(
        EventTimeline(
            incidentId = "fall",
            gpsAvailable = true,
            impact = ImpactSummary(5f, 270f, ImpactZone.LEFT, Confidence.HIGH),
            events = listOf(
                TimelineEvent(tMs = 0, type = EventType.IMPACT, peakG = 5f, confidence = Confidence.HIGH),
                TimelineEvent(tMs = 400, type = EventType.FALL_OVER, confidence = Confidence.MEDIUM, side = side),
            ),
            speedSeriesKmh = listOf(SpeedPoint(-5_000, 30f)),
            // North-bound, 20 m, so the scene is life size.
            path = (0..40).map {
                PathPoint(tMs = -4_000L + it * 150, x = 0f, y = it * 0.5f, headingDeg = 0f, speedKmh = 30f)
            },
        ),
        type,
    )

    /** Where the vehicle's own up axis points in the world at [tMs]. */
    private fun upAt(scene: SceneGeometry, tMs: Long): Vec3 {
        val m = scene.vehicleMatrixAt(tMs)!!
        val origin = Mat4.project(m, Vec3(0f, 0f, 0f))
        return Mat4.project(m, Vec3(0f, 1f, 0f)) - origin
    }

    @Test
    fun `before the fall the vehicle is upright`() {
        val up = upAt(scene(Side.RIGHT), tMs = 0)

        assertThat(up.y).isWithin(1e-3f).of(1f)
    }

    @Test
    fun `after a fall to the right it lies on its right side`() {
        // North-bound: the vehicle's right is east, +X. Its roof now points there.
        val up = upAt(scene(Side.RIGHT), tMs = 5_000)

        assertThat(up.x).isGreaterThan(0.9f)
        assertThat(up.y).isLessThan(0.2f)
    }

    @Test
    fun `after a fall to the left it lies on its left side`() {
        val up = upAt(scene(Side.LEFT), tMs = 5_000)

        assertThat(up.x).isLessThan(-0.9f)
    }

    @Test
    fun `an unknown side leaves it upright and says why`() {
        // Tipping it onto either side would draw a guess as a fact.
        val s = scene(side = null)

        assertThat(upAt(s, 5_000).y).isWithin(1e-3f).of(1f)
        assertThat(s.fallCaption).contains("could not be established")
    }

    @Test
    fun `the fall is gradual, not a snap`() {
        val s = scene(Side.RIGHT)

        assertThat(s.rollDegAt(400)).isEqualTo(0f)
        assertThat(s.rollDegAt(700)).isGreaterThan(0f)
        assertThat(s.rollDegAt(700)).isLessThan(SceneGeometry.FALL_ROLL_DEG)
        assertThat(s.rollDegAt(5_000)).isEqualTo(SceneGeometry.FALL_ROLL_DEG)
    }

    @Test
    fun `lying on its side it stays on the road, not sunk into it`() {
        VehicleType.entries.forEach { type ->
            val s = scene(Side.RIGHT, type)
            val m = s.vehicleMatrixAt(5_000)!!
            val lowest = s.vehicle.parts.flatMap { part ->
                (0 until part.mesh.vertexCount).map {
                    Mat4.project(
                        m,
                        Vec3(
                            part.mesh.positions[it * 3],
                            part.mesh.positions[it * 3 + 1],
                            part.mesh.positions[it * 3 + 2],
                        ),
                    ).y
                }
            }.min()

            // A few centimetres below is the tyres' rounded edge; half a car width
            // below would be the pivot in the wrong place.
            assertThat(lowest).isGreaterThan(-0.25f)
        }
    }

    @Test
    fun `the caption names the side`() {
        assertThat(scene(Side.RIGHT).fallCaption).contains("right side")
        assertThat(scene(Side.LEFT).fallCaption).contains("left side")
    }

    @Test
    fun `rotation about Z turns up towards minus X for a positive angle`() {
        val up = Mat4.project(Mat4.rotationZ(90f), Vec3(0f, 1f, 0f))

        assertThat(up.x).isWithin(1e-4f).of(-1f)
        assertThat(up.y).isWithin(1e-4f).of(0f)
    }
}
