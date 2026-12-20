package com.crashreplay.feature.replay3d

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The camera the viewer drags around the track.
 *
 * Deliberately constrained. The pitch is clamped so the camera can never go under the
 * ground plane or directly overhead, and the distance is clamped to the extent of the
 * track, because a 3D view whose main achievement is letting a judge lose the vehicle
 * during a demo is worse than the 2D one it replaces.
 */
data class OrbitCamera(
    /** Degrees, counter-clockwise from north, about the vertical axis. */
    val yawDeg: Float = 35f,
    /** Degrees above the horizon. */
    val pitchDeg: Float = 34f,
    /** Metres from the target. */
    val distance: Float = 30f,
    val target: Vec3 = Vec3(0f, 0f, 0f),
    /** Closest zoom allowed. Smaller for a scene drawn smaller than life. */
    val minDistance: Float = MIN_DISTANCE,
) {

    fun orbitedBy(deltaYawDeg: Float, deltaPitchDeg: Float) = copy(
        yawDeg = yawDeg + deltaYawDeg,
        pitchDeg = (pitchDeg + deltaPitchDeg).coerceIn(MIN_PITCH, MAX_PITCH),
    )

    fun zoomedBy(factor: Float) = copy(
        distance = (distance * factor).coerceIn(minDistance, MAX_DISTANCE),
    )

    val eye: Vec3
        get() {
            val pitch = Math.toRadians(pitchDeg.toDouble())
            val yaw = Math.toRadians(yawDeg.toDouble())
            val horizontal = distance * cos(pitch)
            return target + Vec3(
                (horizontal * sin(yaw)).toFloat(),
                (distance * sin(pitch)).toFloat(),
                (horizontal * cos(yaw)).toFloat(),
            )
        }

    fun viewMatrix(): FloatArray = Mat4.lookAt(eye, target)

    fun projectionMatrix(aspect: Float): FloatArray =
        Mat4.perspective(FOV_Y_DEG, aspect, NEAR, far = max(distance * 4f, 200f))

    companion object {
        const val MIN_PITCH = 8f
        const val MAX_PITCH = 82f
        const val MIN_DISTANCE = 6f
        const val MAX_DISTANCE = 400f
        const val FOV_Y_DEG = 45f
        const val NEAR = 0.5f

        /**
         * A chase camera: behind the vehicle, a little to one side, looking down at it.
         *
         * Behind is taken from the road's overall direction, not the vehicle's heading
         * at each instant. Following the heading would swing the camera round every time
         * the phone was turned in a hand after the impact -- the same reason the road
         * itself ignores those turns.
         *
         * Only the *target* follows the vehicle; the angle stays where the viewer left
         * it, so dragging to look at the struck side does not snap back.
         */
        fun following(scene: SceneGeometry): OrbitCamera = OrbitCamera(
            // yaw = -bearing puts the eye directly behind; the offset gives a
            // three-quarter view, which shows the side of the vehicle as well as its tail.
            yawDeg = -scene.roadBearingDeg + CHASE_OFFSET_DEG,
            pitchDeg = CHASE_PITCH_DEG,
            // Scaled with the scenery, so a short route drawn small is framed the
            // same way a long one drawn life size is.
            distance = chaseDistance(scene.vehicle.type) * scene.scale,
            target = scene.vehiclePoseAt(Long.MIN_VALUE)?.position ?: scene.centre,
            minDistance = MIN_DISTANCE * scene.scale,
        )

        fun chaseDistance(type: VehicleType): Float = when (type) {
            VehicleType.CAR -> 14f
            VehicleType.TWO_WHEELER -> 9.5f
        }

        const val CHASE_OFFSET_DEG = 32f
        const val CHASE_PITCH_DEG = 24f

        /** Aim a little above the ground so the vehicle, not its tyres, is centred. */
        const val TARGET_HEIGHT_M = 0.6f
    }
}
