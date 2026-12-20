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
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class SceneGeometryTest {

    /** Straight run north, then the impact. 1 m per point. */
    private fun straightNorth(points: Int = 21) = timelineOf(
        (0 until points).map { i ->
            PathPoint(
                tMs = -2000L + i * 100,
                x = 0f,
                y = i.toFloat(),
                headingDeg = 0f,
                speedKmh = 18f,
            )
        },
    )

    private fun timelineOf(
        path: List<PathPoint>,
        events: List<TimelineEvent> = listOf(
            TimelineEvent(tMs = -1500, type = EventType.HARD_BRAKE, peakG = 0.5f, confidence = Confidence.HIGH),
            TimelineEvent(tMs = 0, type = EventType.IMPACT, peakG = 4f, confidence = Confidence.HIGH),
        ),
    ) = EventTimeline(
        incidentId = "scene-test",
        gpsAvailable = true,
        impact = ImpactSummary(4f, 178f, ImpactZone.REAR, Confidence.HIGH),
        events = events,
        speedSeriesKmh = listOf(SpeedPoint(-2000, 18f)),
        path = path,
    )

    // ------------------------------------------------------- the sign convention

    @Test
    fun `bearing zero points north, which is minus Z`() {
        val north = SceneGeometry.bearingDirection(0f)

        assertThat(north.x).isWithin(1e-5f).of(0f)
        assertThat(north.z).isWithin(1e-5f).of(-1f)
    }

    @Test
    fun `bearing ninety points east, not west`() {
        // The Phase 4 earth-frame bug was exactly this sign, and it reported every
        // swerve backwards. A mirrored 3D replay would be the same lie in a prettier
        // form, so the convention is pinned rather than assumed.
        val east = SceneGeometry.bearingDirection(90f)

        assertThat(east.x).isWithin(1e-5f).of(1f)
        assertThat(east.z).isWithin(1e-5f).of(0f)
    }

    @Test
    fun `the vehicle rotation agrees with the bearing direction`() {
        // The mesh is modelled nose-first along -Z, so rotating it must produce the
        // same direction the path maths uses. Two conventions that disagree would
        // point the vehicle one way and move it another.
        listOf(0f, 45f, 90f, 180f, 270f, 315f).forEach { bearing ->
            val rotated = Mat4.project(
                SceneGeometry.bearingRotation(bearing),
                Vec3(0f, 0f, -1f),
            )
            val expected = SceneGeometry.bearingDirection(bearing)

            assertWithMessage("bearing %s", bearing).that(rotated.x).isWithin(1e-4f).of(expected.x)
            assertWithMessage("bearing %s", bearing).that(rotated.z).isWithin(1e-4f).of(expected.z)
        }
    }

    @Test
    fun `a path point going north maps to decreasing Z`() {
        val scene = SceneGeometry(straightNorth())

        val start = scene.vehiclePoseAt(-2000)!!
        val end = scene.vehiclePoseAt(0)!!

        assertThat(end.position.z).isLessThan(start.position.z)
        assertThat(end.position.x).isWithin(1e-4f).of(start.position.x)
    }

    // ------------------------------------------------------------- the geometry

    @Test
    fun `the trail has two vertices per path point`() {
        val scene = SceneGeometry(straightNorth(points = 21))

        assertThat(scene.trail.vertexCount).isEqualTo(42)
        assertThat(scene.trail.mode).isEqualTo(DrawMode.TRIANGLE_STRIP)
    }

    @Test
    fun `the trail is as wide as it claims to be`() {
        val scene = SceneGeometry(straightNorth())

        // Travelling north, the two edges of a point differ only in X.
        val leftX = scene.trail.positions[0]
        val rightX = scene.trail.positions[3]

        assertThat(rightX - leftX).isWithin(1e-3f).of(SceneGeometry.TRAIL_WIDTH_M)
    }

    @Test
    fun `the travelled prefix grows with time and never exceeds the trail`() {
        val scene = SceneGeometry(straightNorth())

        assertThat(scene.trailVerticesAt(-9_000)).isEqualTo(0)
        assertThat(scene.trailVerticesAt(-1_000)).isGreaterThan(0)
        assertThat(scene.trailVerticesAt(-1_000)).isLessThan(scene.trail.vertexCount)
        assertThat(scene.trailVerticesAt(9_000)).isEqualTo(scene.trail.vertexCount)
    }

    @Test
    fun `the travelled prefix is always an even number of vertices`() {
        // An odd count would split a triangle-strip pair and draw a stray sliver.
        val scene = SceneGeometry(straightNorth())

        (-2500..500 step 37).forEach { t ->
            assertWithMessage("t=%s", t).that(scene.trailVerticesAt(t.toLong()) % 2).isEqualTo(0)
        }
    }

    @Test
    fun `the impact is a larger ring than other events, painted where it happened`() {
        val scene = SceneGeometry(straightNorth())

        assertThat(scene.impactMarker.vertexCount).isGreaterThan(0)
        assertThat(scene.eventMarkers.vertexCount).isGreaterThan(0)
        assertThat(scene.impactMarker.colour).isEqualTo(SceneGeometry.IMPACT_COLOUR)

        fun reach(mesh: Mesh, centre: Vec3) = (0 until mesh.vertexCount).maxOf {
            Vec3(mesh.positions[it * 3] - centre.x, 0f, mesh.positions[it * 3 + 2] - centre.z).length
        }
        // Impact at t = 0 is the last point, 20 m north; braking at -1.5 s is 5 m north.
        assertThat(reach(scene.impactMarker, Vec3(0f, 0f, -20f)))
            .isWithin(1e-3f).of(SceneGeometry.IMPACT_RING_M.second)
        assertThat(reach(scene.eventMarkers, Vec3(0f, 0f, -5f)))
            .isWithin(1e-3f).of(SceneGeometry.EVENT_RING_M.second)
    }

    @Test
    fun `at the moment of impact the vehicle sits on the impact ring`() {
        // The ring and the vehicle are placed from the same path point, so they cannot
        // disagree about where the impact happened. Pinned because a marker a few
        // metres from the vehicle that it supposedly marks would be worse than none.
        val scene = SceneGeometry(straightNorth())
        val at = scene.vehiclePoseAt(0)!!.position

        val ringCentreX = (0 until scene.impactMarker.vertexCount)
            .map { scene.impactMarker.positions[it * 3] }.average().toFloat()
        val ringCentreZ = (0 until scene.impactMarker.vertexCount)
            .map { scene.impactMarker.positions[it * 3 + 2] }.average().toFloat()

        assertThat(ringCentreX).isWithin(1e-3f).of(at.x)
        assertThat(ringCentreZ).isWithin(1e-3f).of(at.z)
    }

    @Test
    fun `before the impact the ring is still ahead of the vehicle`() {
        val scene = SceneGeometry(straightNorth())
        val before = scene.vehiclePoseAt(-1_000)!!.position
        val impact = scene.vehiclePoseAt(0)!!.position

        // Travelling north: ahead is more negative Z.
        assertThat(impact.z).isLessThan(before.z)
    }

    @Test
    fun `markers lie flat on the road, not as poles in the air`() {
        // The first 3D version used vertical lines, which read as nothing in particular.
        val scene = SceneGeometry(straightNorth())

        listOf(scene.impactMarker, scene.eventMarkers).forEach { mesh ->
            (0 until mesh.vertexCount).forEach {
                assertThat(mesh.positions[it * 3 + 1]).isWithin(1e-5f).of(SceneGeometry.RING_Y)
            }
        }
    }

    @Test
    fun `an empty path produces an empty scene rather than throwing`() {
        // Reconstruction can legitimately produce no path -- no motion data, or a
        // trace too short to integrate. The view has to survive it.
        val scene = SceneGeometry(timelineOf(emptyList(), events = emptyList()))

        assertThat(scene.isEmpty).isTrue()
        assertThat(scene.trail.vertexCount).isEqualTo(0)
        assertThat(scene.vehiclePoseAt(0)).isNull()
        assertThat(scene.ground.vertexCount).isGreaterThan(0)
    }

    @Test
    fun `a stationary recording is still framed at a usable size`() {
        // Every point identical: without a floor the camera would zoom until sensor
        // noise looked like a journey.
        val still = (0 until 10).map {
            PathPoint(tMs = it * 100L, x = 0f, y = 0f, headingDeg = 0f, speedKmh = 0f)
        }

        val scene = SceneGeometry(timelineOf(still))

        assertThat(scene.extentMetres).isAtLeast(SceneGeometry.MIN_EXTENT_M)
    }

    @Test
    fun `a stationary stretch falls back to the heading instead of collapsing`() {
        // Zero-length segments have no direction. Without the fallback the trail
        // would pinch to nothing wherever the vehicle stopped.
        val stopped = (0 until 8).map {
            PathPoint(tMs = it * 100L, x = 3f, y = 3f, headingDeg = 90f, speedKmh = 0f)
        }

        val scene = SceneGeometry(timelineOf(stopped))

        val leftZ = scene.trail.positions[2]
        val rightZ = scene.trail.positions[5]
        // Facing east, the trail's edges separate along Z.
        assertThat(kotlin.math.abs(rightZ - leftZ))
            .isWithin(1e-3f).of(SceneGeometry.TRAIL_WIDTH_M * scene.scale)
    }

    @Test
    fun `the scene is centred on the track`() {
        val offset = (0 until 11).map { i ->
            PathPoint(tMs = i * 100L, x = 100f + i, y = 50f, headingDeg = 90f, speedKmh = 10f)
        }

        val scene = SceneGeometry(timelineOf(offset))

        assertThat(scene.centre.x).isWithin(0.01f).of(105f)
        assertThat(scene.centre.z).isWithin(0.01f).of(-50f)
    }

    @Test
    fun `the ground covers the whole road`() {
        val scene = SceneGeometry(straightNorth(points = 41))

        val gz = (0 until scene.ground.vertexCount).map { scene.ground.positions[it * 3 + 2] }
        val rz = (0 until scene.road.vertexCount).map { scene.road.positions[it * 3 + 2] }
        assertThat(gz.min()).isAtMost(rz.min())
        assertThat(gz.max()).isAtLeast(rz.max())
    }

    // ------------------------------------------------------------------ the road

    @Test
    fun `the road is one lane wide`() {
        val scene = SceneGeometry(straightNorth())

        // Travelling north, the road's edges differ only in X.
        val xs = (0 until scene.road.vertexCount).map { scene.road.positions[it * 3] }
        assertThat(xs.max() - xs.min()).isWithin(1e-3f).of(SceneGeometry.ROAD_WIDTH_M)
    }

    @Test
    fun `the road continues past both ends of the recording`() {
        // 20 m of travel north, from z = 0 to z = -20.
        val zs = SceneGeometry(straightNorth()).roadLine.map { it.z }

        assertThat(zs.max()).isWithin(1e-3f).of(SceneGeometry.ROAD_EXTENSION_M)
        assertThat(zs.min()).isWithin(1e-3f).of(-20f - SceneGeometry.ROAD_EXTENSION_M)
    }

    @Test
    fun `the road follows where the vehicle moved, not where the phone was turned`() {
        // Drives north 10 m, then stops -- and the heading swings to east while
        // stationary, as it does when a phone is picked up after an impact. The road
        // must carry on north, not bend 90 degrees to follow the rider's hand.
        val moving = (0..10).map {
            PathPoint(tMs = it * 100L, x = 0f, y = it.toFloat(), headingDeg = 0f, speedKmh = 20f)
        }
        val turnedInHand = (11..20).map {
            PathPoint(tMs = it * 100L, x = 0f, y = 10f, headingDeg = 90f, speedKmh = 0f)
        }

        val scene = SceneGeometry(timelineOf(moving + turnedInHand))
        val end = scene.roadLine.last()

        assertThat(end.x).isWithin(1e-3f).of(0f)
        assertThat(end.z).isWithin(1e-3f).of(-10f - SceneGeometry.ROAD_EXTENSION_M * scene.scale)
    }

    @Test
    fun `jitter in a stationary stretch does not crinkle the road`() {
        // Sensor noise of a few centimetres around one spot must not become road.
        val jitter = (0 until 50).map {
            PathPoint(
                tMs = it * 20L,
                x = if (it % 2 == 0) 0.03f else -0.03f,
                y = 0f,
                headingDeg = 0f,
                speedKmh = 0f,
            )
        }

        assertThat(SceneGeometry(timelineOf(jitter)).roadLine).hasSize(3)
    }

    @Test
    fun `a stationary recording still sits on a road along its heading`() {
        val still = (0 until 10).map {
            PathPoint(tMs = it * 100L, x = 5f, y = 5f, headingDeg = 90f, speedKmh = 0f)
        }
        val scene = SceneGeometry(timelineOf(still))
        val line = scene.roadLine

        // Facing east, the road runs east-west through the vehicle.
        val xs = line.map { it.x }
        assertThat(xs.max() - xs.min())
            .isWithin(1e-3f).of(2 * SceneGeometry.ROAD_EXTENSION_M * scene.scale)
        line.forEach { assertThat(it.z).isWithin(1e-3f).of(-5f) }
    }

    @Test
    fun `the centre dashes are on the centre line and are actually dashed`() {
        val dashes = SceneGeometry(straightNorth()).roadDashes

        (0 until dashes.vertexCount).forEach {
            assertThat(kotlin.math.abs(dashes.positions[it * 3]))
                .isAtMost(SceneGeometry.DASH_WIDTH_M / 2f + 1e-4f)
        }

        // Dashed, not solid: the painted length is well short of the road's length.
        val painted = dashes.vertexCount / 6 * SceneGeometry.DASH_STEP_M
        val roadLength = 20f + 2 * SceneGeometry.ROAD_EXTENSION_M
        assertThat(painted).isLessThan(roadLength * 0.7f)
        assertThat(painted).isGreaterThan(roadLength * 0.25f)
    }

    @Test
    fun `painted layers stack in the order paint goes on a road`() {
        // Equal heights fight for the same pixels and flicker as the camera moves.
        assertThat(SceneGeometry.ROAD_Y).isGreaterThan(0f)
        assertThat(SceneGeometry.MARKING_Y).isGreaterThan(SceneGeometry.ROAD_Y)
        assertThat(SceneGeometry.TRAIL_Y).isGreaterThan(SceneGeometry.MARKING_Y)
        assertThat(SceneGeometry.RING_Y).isGreaterThan(SceneGeometry.TRAIL_Y)
    }

    @Test
    fun `the travelled trail stays inside the road`() {
        val scene = SceneGeometry(straightNorth())

        (0 until scene.trail.vertexCount).forEach {
            assertThat(kotlin.math.abs(scene.trail.positions[it * 3]))
                .isLessThan(SceneGeometry.ROAD_WIDTH_M / 2f)
        }
    }

    @Test
    fun `the road bearing points along the route`() {
        assertThat(SceneGeometry(straightNorth()).roadBearingDeg).isWithin(0.5f).of(0f)
    }

    // ------------------------------------------------------------------- scale

    /** A route of [metres] straight north, one point every 10 cm. */
    private fun northFor(metres: Float) = timelineOf(
        (0..(metres * 10).toInt()).map {
            PathPoint(tMs = it * 20L, x = 0f, y = it / 10f, headingDeg = 0f, speedKmh = 10f)
        },
    )

    @Test
    fun `a long route is drawn life size`() {
        val scene = SceneGeometry(straightNorth())

        assertThat(scene.scale).isEqualTo(1f)
        assertThat(scene.isToScale).isTrue()
    }

    @Test
    fun `a short route is not hidden under the vehicle`() {
        // The first real incident replayed in 3D moved about five metres; a life-size
        // 4.3 m car covered the whole route and nothing before the impact was visible.
        // The finale demo -- a chair pushed across a room -- is the same size.
        val scene = SceneGeometry(northFor(5f), VehicleType.CAR)
        val drawnLength = scene.vehicle.halfExtentZ * 2 * scene.scale

        assertThat(scene.isToScale).isFalse()
        assertThat(drawnLength).isLessThan(scene.routeLengthMetres * 0.35f)
    }

    @Test
    fun `scaling changes the scenery, never the route`() {
        // Positions and times are the evidence; only what is drawn around them shrinks.
        val scene = SceneGeometry(northFor(5f))

        assertThat(scene.vehiclePoseAt(0)!!.position.z).isWithin(1e-4f).of(0f)
        assertThat(scene.vehiclePoseAt(Long.MAX_VALUE)!!.position.z).isWithin(1e-3f).of(-5f)
        assertThat(scene.routeLengthMetres).isWithin(0.01f).of(5f)
    }

    @Test
    fun `the road, rings and trail shrink together, so the scene stays in proportion`() {
        val scene = SceneGeometry(northFor(5f))

        val xs = (0 until scene.road.vertexCount).map { scene.road.positions[it * 3] }
        assertThat(xs.max() - xs.min()).isWithin(1e-3f).of(SceneGeometry.ROAD_WIDTH_M * scene.scale)
    }

    @Test
    fun `a route that barely moves is drawn at the smallest scale, not smaller`() {
        val still = (0 until 10).map {
            PathPoint(tMs = it * 100L, x = 0f, y = 0f, headingDeg = 0f, speedKmh = 0f)
        }

        assertThat(SceneGeometry(timelineOf(still)).scale).isEqualTo(SceneGeometry.MIN_SCALE)
    }

    @Test
    fun `the camera closes in on a scene drawn small`() {
        val small = OrbitCamera.following(SceneGeometry(northFor(5f), VehicleType.CAR))
        val full = OrbitCamera.following(SceneGeometry(straightNorth(), VehicleType.CAR))

        assertThat(small.distance).isLessThan(full.distance)
        // And can still zoom as close, proportionally, as a life-size scene.
        assertThat(small.zoomedBy(0.01f).distance).isLessThan(OrbitCamera.MIN_DISTANCE)
    }

    // ---------------------------------------------------------------- the camera

    @Test
    fun `the chase camera starts behind the vehicle`() {
        // Going north (towards -Z), behind is to the south: larger Z.
        val camera = OrbitCamera.following(SceneGeometry(straightNorth()))

        assertThat(camera.eye.z).isGreaterThan(camera.target.z)
        assertThat(camera.eye.y).isGreaterThan(camera.target.y)
    }

    @Test
    fun `the chase camera starts behind whichever way the vehicle drove`() {
        val east = (0 until 21).map {
            PathPoint(tMs = it * 100L, x = it.toFloat(), y = 0f, headingDeg = 90f, speedKmh = 18f)
        }
        val camera = OrbitCamera.following(SceneGeometry(timelineOf(east)))

        // Going east (+X), behind is to the west: smaller X.
        assertThat(camera.eye.x).isLessThan(camera.target.x)
    }

    @Test
    fun `a car is followed from further back than a two-wheeler`() {
        assertThat(OrbitCamera.chaseDistance(VehicleType.CAR))
            .isGreaterThan(OrbitCamera.chaseDistance(VehicleType.TWO_WHEELER))
    }

    @Test
    fun `the scene carries the vehicle the rider chose`() {
        val bike = SceneGeometry(straightNorth(), VehicleType.TWO_WHEELER)
        val car = SceneGeometry(straightNorth(), VehicleType.CAR)

        assertThat(bike.vehicle.type).isEqualTo(VehicleType.TWO_WHEELER)
        assertThat(car.vehicle.type).isEqualTo(VehicleType.CAR)
    }

    @Test
    fun `two-wheeler is the default, because riders come first`() {
        assertThat(SceneGeometry(straightNorth()).vehicle.type).isEqualTo(VehicleType.TWO_WHEELER)
    }

    @Test
    fun `the scene highlights the impact the timeline reported`() {
        val scene = SceneGeometry(straightNorth())

        // The fixture reports REAR at 178 degrees, HIGH confidence.
        assertThat(scene.impactHighlight.isVisible).isTrue()
        assertThat(scene.impactHighlight.directionZ).isGreaterThan(0.9f)
    }

    @Test
    fun `the pose before the window starts clamps to the first point`() {
        val scene = SceneGeometry(straightNorth())

        val early = scene.vehiclePoseAt(-99_000)!!
        val first = scene.vehiclePoseAt(-2000)!!

        assertThat(early.position).isEqualTo(first.position)
    }
}
