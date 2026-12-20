package com.crashreplay.feature.replay3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the rider was on.
 *
 * The phone cannot tell, so the rider says. Two-wheeler is the default because
 * DESIGN.md puts riders first; a car is the second case, not the headline.
 */
enum class VehicleType(val label: String) {
    TWO_WHEELER("Two-wheeler"),
    CAR("Car"),
}

/** How a part is shaded. */
enum class Material {
    /** Opaque, e.g. tyres. */
    SOLID,

    /** Translucent shell with a bright rim, so the whole vehicle reads at once. */
    GLASS,
}

class VehiclePart(val mesh: Mesh, val material: Material)

/**
 * A stylised vehicle, built in code, nose along -Z, wheels on the ground at y = 0.
 *
 * Stylised on purpose. The reconstruction knows where the vehicle was, which way it
 * pointed and where it was struck; it knows nothing about the make, the bodywork or
 * what is under the bonnet. A photoreal model would dress guesses up as data. A clean
 * generic shape says "a car, pointing this way" -- which is exactly what is known.
 *
 * Built from code rather than loaded from a file: no licence to track, nothing
 * bundled that a test cannot see, and the geometry is checked like everything else.
 */
class VehicleModel(val type: VehicleType, val parts: List<VehiclePart>) {

    /** Half the footprint in X (width) and Z (length), for mapping impact angles. */
    val halfExtentX: Float = parts.maxOf { part -> maxAbs(part.mesh, 0) }
    val halfExtentZ: Float = parts.maxOf { part -> maxAbs(part.mesh, 2) }

    /**
     * Half the body shell's footprint, which the impact glow is measured against.
     *
     * Not [halfExtentX]: a two-wheeler's handlebar is twice as wide as its body, and
     * measured against it the body's side panel sat less than halfway out, below
     * where the glow fades in. A left-side hit lit only the handlebar tip. Found on
     * the device.
     */
    val glowExtentX: Float = shell().maxOf { part -> maxAbs(part.mesh, 0) }
    val glowExtentZ: Float = shell().maxOf { part -> maxAbs(part.mesh, 2) }

    /** The see-through body: what reads as "the vehicle" and what should light up. */
    internal fun shell(): List<VehiclePart> = parts.filter { it.material == Material.GLASS }

    val height: Float = parts.maxOf { part ->
        (0 until part.mesh.vertexCount).maxOfOrNull { part.mesh.positions[it * 3 + 1] } ?: 0f
    }

    companion object {

        fun of(type: VehicleType): VehicleModel = when (type) {
            VehicleType.CAR -> car()
            VehicleType.TWO_WHEELER -> twoWheeler()
        }

        private fun maxAbs(mesh: Mesh, axis: Int): Float =
            (0 until mesh.vertexCount).maxOfOrNull { abs(mesh.positions[it * 3 + axis]) } ?: 0f

        // ------------------------------------------------------------------ car

        /** About 4.3 m long and 1.8 m wide: an ordinary hatchback or saloon. */
        private fun car(): VehicleModel {
            val body = extrude(CAR_LOWER_BODY) { 0.90f }
            // The cabin narrows towards the roof, which is most of what makes a box
            // read as a car.
            val glasshouse = extrude(CAR_CABIN) { y -> lerp(0.84f, 0.66f, (y - 0.88f) / 0.56f) }

            val wheels = listOf(-1.35f, 1.38f).flatMap { z ->
                listOf(-0.80f, 0.80f).map { x ->
                    cylinderAlongX(centre = Vec3(x, 0.33f, z), radius = 0.33f, width = 0.24f)
                }
            }

            return VehicleModel(
                VehicleType.CAR,
                listOf(
                    VehiclePart(merge(wheels), Material.SOLID),
                    VehiclePart(merge(listOf(body, glasshouse)), Material.GLASS),
                ),
            )
        }

        // ---------------------------------------------------------- two-wheeler

        /** About 2 m long: a commuter motorcycle or scooter, not a sports bike. */
        private fun twoWheeler(): VehicleModel {
            val body = extrude(TWO_WHEELER_BODY) { 0.17f }

            val front = Vec3(0f, 0.31f, -0.74f)
            val rear = Vec3(0f, 0.31f, 0.72f)
            val wheels = listOf(front, rear).map {
                cylinderAlongX(centre = it, radius = 0.31f, width = 0.11f)
            }

            val fork = beam(from = front, to = Vec3(0f, 1.02f, -0.50f), thickness = 0.07f)
            val handlebar = beam(
                from = Vec3(-0.36f, 1.04f, -0.50f),
                to = Vec3(0.36f, 1.04f, -0.50f),
                thickness = 0.05f,
            )

            return VehicleModel(
                VehicleType.TWO_WHEELER,
                listOf(
                    VehiclePart(merge(wheels + listOf(fork, handlebar)), Material.SOLID),
                    VehiclePart(body, Material.GLASS),
                ),
            )
        }

        // --------------------------------------------------------- primitives

        /**
         * Extrudes a convex side profile across X.
         *
         * [halfWidth] may vary with height, which lets a cabin taper towards the roof
         * without needing a second profile.
         */
        internal fun extrude(profile: List<Pair<Float, Float>>, halfWidth: (Float) -> Float): Mesh {
            val tris = mutableListOf<Vec3>()
            val left = profile.map { (z, y) -> Vec3(-halfWidth(y), y, z) }
            val right = profile.map { (z, y) -> Vec3(halfWidth(y), y, z) }

            // Caps: a fan is valid because every profile is convex.
            for (i in 1 until profile.size - 1) {
                tris += listOf(left[0], left[i], left[i + 1])
                tris += listOf(right[0], right[i + 1], right[i])
            }
            // Sides: one quad per profile edge.
            for (i in profile.indices) {
                val j = (i + 1) % profile.size
                tris += listOf(left[i], right[i], right[j])
                tris += listOf(left[i], right[j], left[j])
            }
            return Mesh(pack(tris), DrawMode.TRIANGLES, BODY_COLOUR)
        }

        internal fun cylinderAlongX(
            centre: Vec3,
            radius: Float,
            width: Float,
            segments: Int = 18,
        ): Mesh {
            val tris = mutableListOf<Vec3>()
            val hx = width / 2f
            fun rim(i: Int, x: Float): Vec3 {
                val a = 2.0 * PI * i / segments
                return Vec3(
                    centre.x + x,
                    centre.y + (radius * sin(a)).toFloat(),
                    centre.z + (radius * cos(a)).toFloat(),
                )
            }
            val l = Vec3(centre.x - hx, centre.y, centre.z)
            val r = Vec3(centre.x + hx, centre.y, centre.z)
            for (i in 0 until segments) {
                val a0 = rim(i, -hx)
                val a1 = rim(i + 1, -hx)
                val b0 = rim(i, hx)
                val b1 = rim(i + 1, hx)
                tris += listOf(a0, b0, b1, a0, b1, a1) // tread
                tris += listOf(l, a1, a0) // left face
                tris += listOf(r, b0, b1) // right face
            }
            return Mesh(pack(tris), DrawMode.TRIANGLES, TYRE_COLOUR)
        }

        /** A square-section bar between two points. */
        internal fun beam(from: Vec3, to: Vec3, thickness: Float): Mesh {
            val axis = (to - from).normalised()
            val helper = if (abs(axis.y) > 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 1f, 0f)
            val u = axis.cross(helper).normalised() * (thickness / 2f)
            val v = axis.cross(u).normalised() * (thickness / 2f)

            val corners = listOf(u + v, u - v, Vec3(0f, 0f, 0f) - u - v, v - u)
            val a = corners.map { from + it }
            val b = corners.map { to + it }

            val tris = mutableListOf<Vec3>()
            for (i in 0 until 4) {
                val j = (i + 1) % 4
                tris += listOf(a[i], b[i], b[j], a[i], b[j], a[j])
            }
            tris += listOf(a[0], a[1], a[2], a[0], a[2], a[3])
            tris += listOf(b[0], b[2], b[1], b[0], b[3], b[2])
            return Mesh(pack(tris), DrawMode.TRIANGLES, TYRE_COLOUR)
        }

        private fun merge(meshes: List<Mesh>): Mesh = Mesh(
            meshes.flatMap { it.positions.asList() }.toFloatArray(),
            DrawMode.TRIANGLES,
            meshes.first().colour,
        )

        private fun pack(points: List<Vec3>): FloatArray {
            val out = FloatArray(points.size * 3)
            points.forEachIndexed { i, p ->
                out[i * 3] = p.x
                out[i * 3 + 1] = p.y
                out[i * 3 + 2] = p.z
            }
            return out
        }

        private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)

        /** Pale blue glass; the rim shader does most of the work. */
        val BODY_COLOUR = Colour(0.55f, 0.72f, 0.95f, 1f)
        val TYRE_COLOUR = Colour(0.16f, 0.17f, 0.20f, 1f)

        /** Signed area test used by the tests to keep every profile convex. */
        internal fun isConvex(profile: List<Pair<Float, Float>>): Boolean {
            var sign = 0
            for (i in profile.indices) {
                val (z0, y0) = profile[i]
                val (z1, y1) = profile[(i + 1) % profile.size]
                val (z2, y2) = profile[(i + 2) % profile.size]
                val cross = (z1 - z0) * (y2 - y1) - (y1 - y0) * (z2 - z1)
                if (abs(cross) < 1e-6f) continue
                val s = if (cross > 0) 1 else -1
                if (sign == 0) sign = s else if (s != sign) return false
            }
            return true
        }

        // Side profiles as (z, y) points, front at -Z. Each must be convex so its caps
        // can be a simple triangle fan; VehicleModelTest holds every one to that.

        internal val CAR_LOWER_BODY = listOf(
            -2.00f to 0.26f, -2.18f to 0.40f, -2.18f to 0.62f, -1.85f to 0.86f,
            1.90f to 0.92f, 2.16f to 0.70f, 2.16f to 0.42f, 2.00f to 0.26f,
        )

        internal val CAR_CABIN = listOf(
            -0.75f to 0.88f, 0.05f to 1.42f, 1.10f to 1.44f, 1.80f to 0.94f,
        )

        internal val TWO_WHEELER_BODY = listOf(
            -0.55f to 0.46f, -0.46f to 0.86f, 0.02f to 0.97f,
            0.66f to 0.90f, 0.78f to 0.70f, 0.46f to 0.42f,
        )

        internal val PROFILES = listOf(CAR_LOWER_BODY, CAR_CABIN, TWO_WHEELER_BODY)
    }
}
