package com.crashreplay.feature.replay3d

import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.PathPoint
import com.crashreplay.core.reconstruction.Side
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** What a mesh's vertices mean to the rasteriser. */
enum class DrawMode { LINES, TRIANGLES, TRIANGLE_STRIP }

/** Linear RGBA, 0..1. */
data class Colour(val r: Float, val g: Float, val b: Float, val a: Float = 1f)

/** Packed vertex positions, ready to upload. Three floats per vertex, metres. */
class Mesh(val positions: FloatArray, val mode: DrawMode, val colour: Colour) {
    val vertexCount: Int get() = positions.size / 3
}

/** Where the vehicle is and which way it faces at one instant. */
data class VehiclePose(val position: Vec3, val bearingDeg: Float)

/**
 * The 3D scene, built once from a finished [EventTimeline].
 *
 * It reads the way the top-down view does: the route is a **road**, the vehicle
 * drives along it, the part already driven is a blue line on the road, and events are
 * rings painted where they happened. The top-down arrow and line, made physical.
 *
 * This class decides nothing about the incident. Every position, heading and event
 * came out of reconstruction; the scene turns those numbers into triangles and stops.
 *
 * **The road is scenery, and says so.** The phone never saw the road -- its width,
 * its lanes, where it went before and after the recording. It is drawn along the
 * recorded path, a standard lane wide, and continued a short way past each end so it
 * reads as a road rather than a patch of tarmac. The view's legend states that plainly.
 * The *blue line* is the only thing on the road that is data.
 *
 * World axes are OpenGL's: **X is east, Y is up, Z is south**, so north is -Z and a
 * compass bearing maps onto the scene the way it maps onto a map.
 */
class SceneGeometry(
    timeline: EventTimeline,
    vehicleType: VehicleType = VehicleType.TWO_WHEELER,
) {

    private val path: List<PathPoint> = timeline.path
    private val timelineEvents = timeline.events

    private val minX = path.minOfOrNull { it.x } ?: 0f
    private val maxX = path.maxOfOrNull { it.x } ?: 0f
    private val minY = path.minOfOrNull { it.y } ?: 0f
    private val maxY = path.maxOfOrNull { it.y } ?: 0f

    /** Square extent in metres, floored so a stationary recording is still framed. */
    val extentMetres: Float = max(max(maxX - minX, maxY - minY), MIN_EXTENT_M)

    val centre: Vec3 = Vec3((minX + maxX) / 2f, 0f, -(minY + maxY) / 2f)

    /** Distance along the recorded path, metres. */
    val routeLengthMetres: Float = path.zipWithNext { a, b -> (worldOf(b) - worldOf(a)).length }.sum()

    /**
     * How large the scenery is drawn: vehicle, road, markings, rings and camera.
     *
     * Life size (1.0) for a route of [FULL_SCALE_ROUTE_M] or more. Shorter routes are
     * drawn smaller, down to [MIN_SCALE]. Without this a 4.3 m car sits on top of a
     * five-metre route and hides all of it -- the first real incident replayed in 3D
     * showed no movement and no position before the impact, because the whole journey
     * was under the bonnet. The finale demo is a chair pushed a few metres, so it
     * would have done the same on stage.
     *
     * Only scenery scales. The route -- every position and time -- is the data and is
     * never touched, and the view says when it is not to scale.
     */
    val scale: Float = (routeLengthMetres / FULL_SCALE_ROUTE_M).coerceIn(MIN_SCALE, 1f)

    val isToScale: Boolean get() = scale >= 1f

    val isEmpty: Boolean get() = path.size < 2

    /**
     * The road's centre line: the recorded path, thinned to one point per metre so
     * sensor jitter does not crinkle the tarmac, and continued past both ends.
     */
    val roadLine: List<Vec3> = buildRoadLine()

    /** Compass bearing from the start of the road to its end, for the camera. */
    val roadBearingDeg: Float = roadLine.let { line ->
        val d = line.last() - line.first()
        Math.toDegrees(atan2(d.x.toDouble(), (-d.z).toDouble())).toFloat()
    }

    /** A plain ground plane under everything, so the road has something to sit on. */
    val ground: Mesh = buildGround()

    val road: Mesh = strip(roadLine, halfWidth = ROAD_WIDTH_M * scale / 2f, y = ROAD_Y, colour = ROAD_COLOUR)

    /** The white lines along both edges of the road. */
    val roadEdges: Mesh = buildEdges()

    /** The dashed centre line. */
    val roadDashes: Mesh = buildDashes()

    /** The route actually travelled, as a line on the road, ordered by time. */
    val trail: Mesh = buildTrail()

    /** A ring painted on the road at each non-impact event. */
    val eventMarkers: Mesh = buildRings(impact = false)

    /** A larger ring where the impact happened. */
    val impactMarker: Mesh = buildRings(impact = true)

    /** The vehicle, modelled nose-first along -Z so a bearing rotation orients it. */
    val vehicle: VehicleModel = VehicleModel.of(vehicleType)

    /** How the struck side is lit -- or, when the direction is unknown, that it is not. */
    val impactHighlight: ImpactHighlight = ImpactHighlight.from(timeline.impact)

    /** When the impact happened on the replay clock. */
    val impactTimeMs: Long = timeline.impactTimeMs

    private val fall = timeline.events.firstOrNull { it.type == EventType.FALL_OVER }

    /**
     * The fall, said in words beside the view -- including, when it is so, that the
     * side could not be established and the vehicle is therefore left upright.
     */
    val fallCaption: String? = fall?.let { f ->
        val at = "%+.1f s".format(java.util.Locale.ROOT, f.tMs / 1000f)
        when (f.side) {
            Side.LEFT -> "Went onto its left side at $at."
            Side.RIGHT -> "Went onto its right side at $at."
            null -> "Went over at $at; which side could not be established, so the " +
                "vehicle is shown upright."
        }
    }

    /**
     * How far the vehicle is rolled at [tMs], degrees. Positive is onto its right side.
     *
     * Zero before the fall, and zero throughout when the side is unknown: laying the
     * vehicle down on a side the data cannot name would be drawing a guess as fact.
     */
    fun rollDegAt(tMs: Long): Float {
        val f = fall ?: return 0f
        val side = f.side ?: return 0f
        if (tMs < f.tMs) return 0f
        val progress = ((tMs - f.tMs).toFloat() / FALL_RAMP_MS).coerceIn(0f, 1f)
        val angle = FALL_ROLL_DEG * progress
        return if (side == Side.RIGHT) angle else -angle
    }

    /**
     * The vehicle's model matrix at [tMs]: where it is, which way it faces, how large
     * it is drawn, and -- after a fall -- which side it is lying on.
     *
     * Built here rather than in the renderer so it can be tested: a vehicle drawn on
     * the wrong side is the same kind of error as an impact glowing on the wrong panel.
     */
    fun vehicleMatrixAt(tMs: Long): FloatArray? {
        val pose = vehiclePoseAt(tMs) ?: return null
        val roll = rollDegAt(tMs)

        // Pivot on the lower edge it falls towards, so it tips over rather than
        // sinking half its width into the road.
        val pivotX = if (roll >= 0f) vehicle.halfExtentX else -vehicle.halfExtentX
        val tipped = Mat4.multiply(
            Mat4.multiply(Mat4.translation(pivotX, 0f, 0f), Mat4.rotationZ(-roll)),
            Mat4.translation(-pivotX, 0f, 0f),
        )

        // Scaled in model space, so the impact glow -- computed from model-space
        // positions -- lands on the same panel whatever size the vehicle is drawn.
        return Mat4.multiply(
            Mat4.multiply(
                Mat4.multiply(
                    Mat4.translation(pose.position.x, pose.position.y, pose.position.z),
                    bearingRotation(pose.bearingDeg),
                ),
                Mat4.scale(scale),
            ),
            tipped,
        )
    }

    /**
     * How many trail vertices have been travelled by [tMs].
     *
     * The trail is ordered by time, so the travelled part is a prefix and the renderer
     * draws it by vertex count -- one draw call, nothing allocated per frame.
     */
    fun trailVerticesAt(tMs: Long): Int {
        if (path.isEmpty()) return 0
        val travelled = path.count { it.tMs <= tMs }
        return (travelled * 2).coerceIn(0, trail.vertexCount)
    }

    fun vehiclePoseAt(tMs: Long): VehiclePose? {
        val point = path.lastOrNull { it.tMs <= tMs } ?: path.firstOrNull() ?: return null
        return VehiclePose(worldOf(point), point.headingDeg)
    }

    // ------------------------------------------------------------------ the road

    private fun buildRoadLine(): List<Vec3> {
        val world = path.map { worldOf(it) }

        val thinned = mutableListOf<Vec3>()
        world.forEach { p ->
            if (thinned.isEmpty() || (p - thinned.last()).length >= ROAD_STEP_M * scale) thinned += p
        }

        if (thinned.size < 2) {
            // No real movement: lay a straight road through the vehicle along its
            // heading, so a stationary incident still sits on something recognisable.
            val at = world.firstOrNull() ?: Vec3(0f, 0f, 0f)
            val dir = bearingDirection(path.firstOrNull()?.headingDeg ?: 0f)
            val ext = ROAD_EXTENSION_M * scale
            return listOf(at - dir * ext, at, at + dir * ext)
        }

        // Continue along the direction the path was actually *moving* at each end.
        // Not the heading: after an impact the phone is often picked up and turned,
        // and a road that swings 90 degrees at the end to follow that would be drawing
        // the rider's hand, not the road.
        val startDir = (thinned[1] - thinned[0]).normalised()
        val endDir = (thinned.last() - thinned[thinned.size - 2]).normalised()

        val ext = ROAD_EXTENSION_M * scale
        return buildList {
            add(thinned.first() - startDir * ext)
            addAll(thinned)
            add(thinned.last() + endDir * ext)
        }
    }

    private fun buildGround(): Mesh {
        val xs = roadLine.map { it.x }
        val zs = roadLine.map { it.z }
        val margin = GROUND_MARGIN_M
        val x0 = xs.min() - margin
        val x1 = xs.max() + margin
        val z0 = zs.min() - margin
        val z1 = zs.max() + margin
        return Mesh(
            floatArrayOf(
                x0, 0f, z0, x1, 0f, z0, x1, 0f, z1,
                x0, 0f, z0, x1, 0f, z1, x0, 0f, z1,
            ),
            DrawMode.TRIANGLES,
            GROUND_COLOUR,
        )
    }

    private fun buildEdges(): Mesh {
        val inner = (ROAD_WIDTH_M / 2f - EDGE_INSET_M) * scale
        val left = offsetLine(roadLine, -inner)
        val right = offsetLine(roadLine, inner)
        val out = mutableListOf<Float>()
        out += quadsAlong(left, EDGE_WIDTH_M * scale / 2f, MARKING_Y)
        out += quadsAlong(right, EDGE_WIDTH_M * scale / 2f, MARKING_Y)
        return Mesh(out.toFloatArray(), DrawMode.TRIANGLES, MARKING_COLOUR)
    }

    /** Dashes by distance along the road, so their rhythm does not depend on sampling. */
    private fun buildDashes(): Mesh {
        val out = mutableListOf<Float>()
        var travelled = 0f
        val dash = DASH_M * scale
        val gap = GAP_M * scale
        val stepLength = DASH_STEP_M * scale

        for (i in 0 until roadLine.size - 1) {
            val a = roadLine[i]
            val b = roadLine[i + 1]
            val length = (b - a).length
            if (length < 1e-4f) continue
            val dir = (b - a) * (1f / length)

            var s = 0f
            while (s < length) {
                val step = minOf(stepLength, length - s)
                val phase = (travelled + s) % (dash + gap)
                if (phase < dash) {
                    val p0 = a + dir * s
                    val p1 = a + dir * (s + step)
                    out += quadsAlong(listOf(p0, p1), DASH_WIDTH_M * scale / 2f, MARKING_Y)
                }
                s += step
            }
            travelled += length
        }
        return Mesh(out.toFloatArray(), DrawMode.TRIANGLES, MARKING_COLOUR)
    }

    // ----------------------------------------------------------------- the trail

    private fun buildTrail(): Mesh {
        if (path.size < 2) return Mesh(FloatArray(0), DrawMode.TRIANGLE_STRIP, TRAIL_COLOUR)

        val verts = FloatArray(path.size * 6)
        path.forEachIndexed { i, point ->
            val right = rightOf(segmentDirection(i)) * (TRAIL_WIDTH_M * scale / 2f)
            val here = worldOf(point)
            val l = here - right
            val r = here + right
            verts[i * 6 + 0] = l.x
            verts[i * 6 + 1] = TRAIL_Y
            verts[i * 6 + 2] = l.z
            verts[i * 6 + 3] = r.x
            verts[i * 6 + 4] = TRAIL_Y
            verts[i * 6 + 5] = r.z
        }
        return Mesh(verts, DrawMode.TRIANGLE_STRIP, TRAIL_COLOUR)
    }

    /** Direction of travel at [i], taken from the polyline rather than the heading. */
    private fun segmentDirection(i: Int): Vec3 {
        val a = path[if (i == 0) 0 else i - 1]
        val b = path[if (i == path.size - 1) i else i + 1]
        val d = worldOf(b) - worldOf(a)
        // A stationary stretch has no direction of its own; fall back to the heading.
        return if (d.length < 1e-4f) bearingDirection(path[i].headingDeg) else d.normalised()
    }

    // --------------------------------------------------------------- the markers

    private fun buildRings(impact: Boolean): Mesh {
        val events = timelineEvents.filter {
            // STOPPED is a state, not a place anything happened; the 2D view skips it too.
            it.type != EventType.STOPPED && (it.type == EventType.IMPACT) == impact
        }
        val (inner, outer) = if (impact) IMPACT_RING_M else EVENT_RING_M
        val out = mutableListOf<Float>()

        events.forEach { event ->
            val at = path.lastOrNull { it.tMs <= event.tMs } ?: return@forEach
            out += ring(worldOf(at), inner * scale, outer * scale, RING_Y)
        }
        return Mesh(
            out.toFloatArray(),
            DrawMode.TRIANGLES,
            if (impact) IMPACT_COLOUR else EVENT_COLOUR,
        )
    }

    // ---------------------------------------------------------------- utilities

    /** A flat ribbon of [halfWidth] along [line], as triangles. */
    private fun strip(line: List<Vec3>, halfWidth: Float, y: Float, colour: Colour): Mesh =
        Mesh(quadsAlong(line, halfWidth, y).toFloatArray(), DrawMode.TRIANGLES, colour)

    companion object {
        const val MIN_EXTENT_M = 6f

        /** A vehicle on its side, not quite flat: it rests on its wheels' edge. */
        const val FALL_ROLL_DEG = 84f
        const val FALL_RAMP_MS = 600f

        /** Routes at least this long are drawn life size. */
        const val FULL_SCALE_ROUTE_M = 15f

        /** The smallest the scenery is drawn, for a route that barely moves. */
        const val MIN_SCALE = 0.25f

        /** A single traffic lane, which suits a two-wheeler and a car alike. */
        const val ROAD_WIDTH_M = 3.6f
        const val ROAD_STEP_M = 1.0f

        /** How far the road continues past the recording at each end. Scenery only. */
        const val ROAD_EXTENSION_M = 14f
        const val GROUND_MARGIN_M = 30f

        const val EDGE_WIDTH_M = 0.14f
        const val EDGE_INSET_M = 0.20f
        const val DASH_WIDTH_M = 0.12f
        const val DASH_M = 2.0f
        const val GAP_M = 2.5f
        const val DASH_STEP_M = 0.5f
        const val TRAIL_WIDTH_M = 0.45f

        /** Inner and outer radius, metres. */
        val EVENT_RING_M = 0.45f to 0.70f
        val IMPACT_RING_M = 1.20f to 1.60f

        // Painted layers, each a little above the last so none fights another for the
        // same pixels. Order matters more than size: ground, road, paint, trail, rings.
        const val ROAD_Y = 0.010f
        const val MARKING_Y = 0.020f
        const val TRAIL_Y = 0.030f
        const val RING_Y = 0.040f

        val GROUND_COLOUR = Colour(0.105f, 0.115f, 0.125f, 1f)
        val ROAD_COLOUR = Colour(0.235f, 0.245f, 0.270f, 1f)
        val MARKING_COLOUR = Colour(0.86f, 0.87f, 0.88f, 1f)
        val TRAIL_COLOUR = Colour(0.36f, 0.58f, 0.98f, 1f)
        val EVENT_COLOUR = Colour(0.97f, 0.70f, 0.24f, 1f)
        val IMPACT_COLOUR = Colour(0.92f, 0.24f, 0.30f, 1f)

        /** Path metres east/north to world metres, with north at -Z. */
        fun worldOf(p: PathPoint) = Vec3(p.x, 0f, -p.y)

        /**
         * Unit direction for a compass bearing: 0 is north, 90 is east.
         *
         * Pinned by a test. A sign error here would mirror every manoeuvre in the
         * replay, which is precisely the bug that shipped in the earth frame in
         * Phase 4 and reported every swerve backwards.
         */
        fun bearingDirection(deg: Float): Vec3 {
            val r = Math.toRadians(deg.toDouble())
            return Vec3(sin(r).toFloat(), 0f, -cos(r).toFloat())
        }

        /** Model rotation that turns a nose-at--Z mesh onto [bearingDeg]. */
        fun bearingRotation(bearingDeg: Float): FloatArray = Mat4.rotationY(-bearingDeg)

        /** right = forward x up, which for forward = north gives east. */
        internal fun rightOf(forward: Vec3): Vec3 = forward.cross(Vec3(0f, 1f, 0f)).normalised()

        /** Per-point direction along a polyline, from its neighbours. */
        private fun directions(line: List<Vec3>): List<Vec3> = line.indices.map { i ->
            val a = line[if (i == 0) 0 else i - 1]
            val b = line[if (i == line.size - 1) i else i + 1]
            (b - a).normalised()
        }

        internal fun offsetLine(line: List<Vec3>, offset: Float): List<Vec3> {
            val dirs = directions(line)
            return line.mapIndexed { i, p -> p + rightOf(dirs[i]) * offset }
        }

        /** Two triangles per segment of [line], [halfWidth] either side, at height [y]. */
        internal fun quadsAlong(line: List<Vec3>, halfWidth: Float, y: Float): List<Float> {
            if (line.size < 2) return emptyList()
            val dirs = directions(line)
            val out = ArrayList<Float>((line.size - 1) * 18)
            for (i in 0 until line.size - 1) {
                val r0 = rightOf(dirs[i]) * halfWidth
                val r1 = rightOf(dirs[i + 1]) * halfWidth
                val a = line[i] - r0
                val b = line[i] + r0
                val c = line[i + 1] + r1
                val d = line[i + 1] - r1
                out += listOf(a.x, y, a.z, b.x, y, b.z, c.x, y, c.z)
                out += listOf(a.x, y, a.z, c.x, y, c.z, d.x, y, d.z)
            }
            return out
        }

        internal fun ring(centre: Vec3, inner: Float, outer: Float, y: Float, segments: Int = 36): List<Float> {
            val out = ArrayList<Float>(segments * 18)
            for (i in 0 until segments) {
                val a0 = 2.0 * PI * i / segments
                val a1 = 2.0 * PI * (i + 1) / segments
                fun at(r: Float, a: Double) = Vec3(
                    centre.x + (r * cos(a)).toFloat(),
                    y,
                    centre.z + (r * sin(a)).toFloat(),
                )
                val i0 = at(inner, a0)
                val i1 = at(inner, a1)
                val o0 = at(outer, a0)
                val o1 = at(outer, a1)
                out += listOf(i0.x, y, i0.z, o0.x, y, o0.z, o1.x, y, o1.z)
                out += listOf(i0.x, y, i0.z, o1.x, y, o1.z, i1.x, y, i1.z)
            }
            return out
        }
    }
}
