package com.crashreplay.feature.replay3d

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.abs

class VehicleModelTest {

    private fun allPositions(model: VehicleModel): List<Vec3> = model.parts.flatMap { part ->
        (0 until part.mesh.vertexCount).map {
            Vec3(
                part.mesh.positions[it * 3],
                part.mesh.positions[it * 3 + 1],
                part.mesh.positions[it * 3 + 2],
            )
        }
    }

    @Test
    fun `every side profile is convex, so fan-capping it is valid`() {
        // A concave profile capped with a fan draws triangles outside the shape --
        // a phantom panel sticking out of the bodywork.
        VehicleModel.PROFILES.forEachIndexed { i, profile ->
            assertWithMessage("profile %s", i).that(VehicleModel.isConvex(profile)).isTrue()
        }
    }

    @Test
    fun `the convexity check actually rejects a concave profile`() {
        // Keeps the test above honest.
        val concave = listOf(0f to 0f, 2f to 0f, 1f to 0.3f, 2f to 2f, 0f to 2f)

        assertThat(VehicleModel.isConvex(concave)).isFalse()
    }

    @Test
    fun `both vehicles sit on the ground, not in it`() {
        VehicleType.entries.forEach { type ->
            val minY = allPositions(VehicleModel.of(type)).minOf { it.y }
            assertWithMessage("%s", type).that(minY).isWithin(0.02f).of(0f)
        }
    }

    @Test
    fun `both vehicles face minus Z, so a bearing rotation points them the right way`() {
        // The front wheel is further forward (more negative Z) than the rear one.
        VehicleType.entries.forEach { type ->
            val z = allPositions(VehicleModel.of(type)).map { it.z }
            assertWithMessage("%s", type).that(abs(z.min())).isGreaterThan(0.5f)
            assertWithMessage("%s", type).that(z.max()).isGreaterThan(0.5f)
        }
    }

    @Test
    fun `both vehicles are left-right symmetric`() {
        // An asymmetric model would make a left impact and a right impact look
        // different for reasons that have nothing to do with the data.
        VehicleType.entries.forEach { type ->
            val xs = allPositions(VehicleModel.of(type)).map { it.x }
            assertWithMessage("%s", type).that(xs.max()).isWithin(1e-3f).of(-xs.min())
        }
    }

    @Test
    fun `a car is car-sized`() {
        val car = VehicleModel.of(VehicleType.CAR)

        assertThat(car.halfExtentZ * 2).isWithin(0.4f).of(4.3f)
        assertThat(car.halfExtentX * 2).isWithin(0.3f).of(1.8f)
        assertThat(car.height).isWithin(0.2f).of(1.45f)
    }

    @Test
    fun `a two-wheeler is two-wheeler-sized, and narrower than it is long`() {
        val bike = VehicleModel.of(VehicleType.TWO_WHEELER)

        assertThat(bike.halfExtentZ * 2).isWithin(0.3f).of(2.0f)
        assertThat(bike.halfExtentX).isLessThan(bike.halfExtentZ)
        assertThat(bike.height).isWithin(0.2f).of(1.05f)
    }

    @Test
    fun `each body's side panel reaches full impact glow`() {
        // The shader fades the glow in between 0.45 and 0.95 of the distance out,
        // measured against the glow extent. Measured against the bike's handlebar,
        // its side panel sat at 0.44 and a side hit lit nothing but the bar's tip.
        VehicleType.entries.forEach { type ->
            val model = VehicleModel.of(type)
            val side = model.shell().maxOf { part ->
                val m = part.mesh
                (0 until m.vertexCount).maxOfOrNull { abs(m.positions[it * 3]) } ?: 0f
            }
            assertWithMessage("%s side panel, as a share of the glow extent", type)
                .that(side / model.glowExtentX).isAtLeast(0.95f)
        }
    }

    @Test
    fun `the glow is measured against the body, not the handlebar`() {
        val bike = VehicleModel.of(VehicleType.TWO_WHEELER)

        assertThat(bike.glowExtentX).isLessThan(bike.halfExtentX)
    }

    @Test
    fun `each vehicle has an opaque part and a glass part`() {
        VehicleType.entries.forEach { type ->
            val materials = VehicleModel.of(type).parts.map { it.material }.toSet()
            assertWithMessage("%s", type).that(materials)
                .containsExactly(Material.SOLID, Material.GLASS)
        }
    }

    @Test
    fun `every mesh is whole triangles with no degenerate NaN vertices`() {
        VehicleType.entries.forEach { type ->
            VehicleModel.of(type).parts.forEach { part ->
                assertWithMessage("%s", type).that(part.mesh.vertexCount % 3).isEqualTo(0)
                assertWithMessage("%s", type)
                    .that(part.mesh.positions.none { it.isNaN() || it.isInfinite() })
                    .isTrue()
            }
        }
    }

    @Test
    fun `the car has four wheels and the two-wheeler has two`() {
        // Counted as tyre-coloured geometry touching the ground in separate places.
        fun wheelsOf(type: VehicleType): Int {
            val solid = VehicleModel.of(type).parts.first { it.material == Material.SOLID }
            val grounded = (0 until solid.mesh.vertexCount)
                .map { Vec3(solid.mesh.positions[it * 3], solid.mesh.positions[it * 3 + 1], solid.mesh.positions[it * 3 + 2]) }
                .filter { it.y < 0.02f }
            // Distinct contact patches, bucketed to half a metre.
            return grounded.map { (it.x * 2).toInt() to (it.z * 2).toInt() }.toSet().size
        }

        assertThat(wheelsOf(VehicleType.CAR)).isEqualTo(4)
        assertThat(wheelsOf(VehicleType.TWO_WHEELER)).isEqualTo(2)
    }

    @Test
    fun `a beam runs between its endpoints`() {
        val beam = VehicleModel.beam(Vec3(0f, 0f, 0f), Vec3(0f, 2f, 0f), thickness = 0.1f)
        val ys = (0 until beam.vertexCount).map { beam.positions[it * 3 + 1] }

        assertThat(ys.min()).isWithin(1e-4f).of(0f)
        assertThat(ys.max()).isWithin(1e-4f).of(2f)
    }
}
