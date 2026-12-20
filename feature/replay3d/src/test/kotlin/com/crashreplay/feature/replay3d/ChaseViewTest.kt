package com.crashreplay.feature.replay3d

import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.PathPoint
import com.crashreplay.core.reconstruction.SpeedPoint
import com.crashreplay.core.reconstruction.TimelineEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the chase camera actually puts on screen, through the same matrices the
 * renderer uses.
 *
 * Written after the first trace-driven replay showed the car driving *towards* the
 * camera: the route already driven stretched away up the screen and the glowing nose
 * faced the viewer, while every number in the camera said it sat behind. The camera
 * tests checked where the eye was; nothing checked what the eye could see.
 */
class ChaseViewTest {

    /** A drive north-east at 47 degrees, the bearing of the synthetic frontal impact. */
    private val scene = run {
        val bearing = Math.toRadians(47.0)
        val path = (0..100).map { i ->
            val d = i.toFloat()
            PathPoint(
                tMs = -10_000L + i * 100,
                x = (d * sin(bearing)).toFloat(),
                y = (d * cos(bearing)).toFloat(),
                headingDeg = 47f,
                speedKmh = 36f,
            )
        }
        SceneGeometry(
            EventTimeline(
                incidentId = "chase",
                gpsAvailable = true,
                impact = ImpactSummary(8f, 0f, ImpactZone.FRONT, Confidence.HIGH),
                events = listOf(
                    TimelineEvent(tMs = -1_000, type = EventType.IMPACT, peakG = 8f, confidence = Confidence.HIGH),
                ),
                speedSeriesKmh = listOf(SpeedPoint(-10_000, 36f)),
                path = path,
            ),
            VehicleType.CAR,
        )
    }

    /** Where [p] lands in normalised device coordinates with the chase camera on [at]. */
    private fun screen(p: Vec3, at: Vec3): Vec3 {
        val camera = OrbitCamera.following(scene).copy(target = at)
        val vp = Mat4.multiply(camera.projectionMatrix(aspect = 1f), camera.viewMatrix())
        return Mat4.project(vp, p)
    }

    @Test
    fun `the road already driven is below the vehicle on screen, the road ahead above`() {
        val car = scene.vehiclePoseAt(-5_000)!!.position
        val dir = SceneGeometry.bearingDirection(47f)

        val behind = screen(car - dir * 6f, car)
        val ahead = screen(car + dir * 6f, car)
        val here = screen(car, car)

        // NDC y grows upwards. Behind the car is nearer the camera, so lower down.
        assertThat(behind.y).isLessThan(here.y)
        assertThat(ahead.y).isGreaterThan(here.y)
    }

    @Test
    fun `the vehicle's nose is further from the camera than its tail`() {
        val pose = scene.vehiclePoseAt(-5_000)!!
        val model = Mat4.multiply(
            Mat4.translation(pose.position.x, pose.position.y, pose.position.z),
            SceneGeometry.bearingRotation(pose.bearingDeg),
        )
        val nose = Mat4.project(model, Vec3(0f, 0f, -2f))
        val tail = Mat4.project(model, Vec3(0f, 0f, 2f))

        // Depth in NDC: larger is further away.
        assertThat(screen(nose, pose.position).z).isGreaterThan(screen(tail, pose.position).z)
    }
}
