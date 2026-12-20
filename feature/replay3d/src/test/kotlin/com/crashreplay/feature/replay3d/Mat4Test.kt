package com.crashreplay.feature.replay3d

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The camera maths, tested because it is ours.
 *
 * `android.opengl.Matrix` would have been the obvious choice and is untestable here:
 * it lives in `android.jar`, and with `isReturnDefaultValues = true` every call
 * returns zeros, so these tests would pass against nothing at all.
 */
class Mat4Test {

    private fun assertVec(actual: Vec3, x: Float, y: Float, z: Float, tol: Float = 1e-4f) {
        assertWithMessage("x of %s", actual).that(actual.x).isWithin(tol).of(x)
        assertWithMessage("y of %s", actual).that(actual.y).isWithin(tol).of(y)
        assertWithMessage("z of %s", actual).that(actual.z).isWithin(tol).of(z)
    }

    @Test
    fun `identity leaves a point alone`() {
        assertVec(Mat4.project(Mat4.identity(), Vec3(1f, 2f, 3f)), 1f, 2f, 3f)
    }

    @Test
    fun `multiplying by identity changes nothing`() {
        val m = Mat4.multiply(Mat4.translation(4f, 5f, 6f), Mat4.identity())

        assertVec(Mat4.project(m, Vec3(0f, 0f, 0f)), 4f, 5f, 6f)
    }

    @Test
    fun `multiplication applies the right-hand matrix first`() {
        // The order convention is the whole reason model matrices work: translate
        // then rotate is a different vehicle position from rotate then translate.
        val rotateThenTranslate = Mat4.multiply(Mat4.translation(10f, 0f, 0f), Mat4.rotationY(90f))

        assertVec(Mat4.project(rotateThenTranslate, Vec3(0f, 0f, -1f)), 9f, 0f, 0f)
    }

    @Test
    fun `translation moves a point`() {
        assertVec(Mat4.project(Mat4.translation(1f, -2f, 3f), Vec3(1f, 1f, 1f)), 2f, -1f, 4f)
    }

    @Test
    fun `scale multiplies every axis`() {
        assertVec(Mat4.project(Mat4.scale(3f), Vec3(1f, 2f, -1f)), 3f, 6f, -3f)
    }

    @Test
    fun `rotation about Y leaves the Y axis fixed`() {
        assertVec(Mat4.project(Mat4.rotationY(137f), Vec3(0f, 5f, 0f)), 0f, 5f, 0f)
    }

    @Test
    fun `a full turn is the identity`() {
        assertVec(Mat4.project(Mat4.rotationY(360f), Vec3(1f, 0f, -2f)), 1f, 0f, -2f, tol = 1e-3f)
    }

    @Test
    fun `lookAt puts the target straight ahead`() {
        val view = Mat4.lookAt(eye = Vec3(0f, 0f, 10f), target = Vec3(0f, 0f, 0f))

        // In view space the camera sits at the origin looking down -Z.
        assertVec(Mat4.project(view, Vec3(0f, 0f, 0f)), 0f, 0f, -10f)
        assertVec(Mat4.project(view, Vec3(0f, 0f, 10f)), 0f, 0f, 0f)
    }

    @Test
    fun `lookAt keeps up actually up`() {
        val view = Mat4.lookAt(eye = Vec3(0f, 8f, 8f), target = Vec3(0f, 0f, 0f))

        val above = Mat4.project(view, Vec3(0f, 3f, 0f))
        val below = Mat4.project(view, Vec3(0f, -3f, 0f))

        assertThat(above.y).isGreaterThan(below.y)
    }

    @Test
    fun `perspective puts nearer things further from the far plane`() {
        val p = Mat4.perspective(45f, aspect = 1f, near = 1f, far = 100f)

        val near = Mat4.project(p, Vec3(0f, 0f, -1f))
        val far = Mat4.project(p, Vec3(0f, 0f, -100f))

        // Normalised device depth runs -1 at the near plane to +1 at the far plane.
        assertThat(near.z).isWithin(1e-3f).of(-1f)
        assertThat(far.z).isWithin(1e-3f).of(1f)
    }

    @Test
    fun `perspective makes distant things smaller`() {
        val p = Mat4.perspective(45f, aspect = 1f, near = 1f, far = 100f)

        val close = Mat4.project(p, Vec3(1f, 0f, -5f))
        val distant = Mat4.project(p, Vec3(1f, 0f, -50f))

        assertThat(kotlin.math.abs(distant.x)).isLessThan(kotlin.math.abs(close.x))
    }

    @Test
    fun `aspect ratio stretches x, not y`() {
        val wide = Mat4.perspective(45f, aspect = 2f, near = 1f, far = 100f)
        val square = Mat4.perspective(45f, aspect = 1f, near = 1f, far = 100f)

        val p = Vec3(1f, 1f, -5f)
        assertThat(Mat4.project(wide, p).x).isLessThan(Mat4.project(square, p).x)
        assertThat(Mat4.project(wide, p).y).isWithin(1e-5f).of(Mat4.project(square, p).y)
    }

    @Test
    fun `vector maths behaves`() {
        assertThat(Vec3(3f, 4f, 0f).length).isWithin(1e-5f).of(5f)
        assertThat(Vec3(3f, 4f, 0f).normalised().length).isWithin(1e-5f).of(1f)
        assertThat(Vec3(1f, 0f, 0f).dot(Vec3(0f, 1f, 0f))).isWithin(1e-5f).of(0f)
        assertVec(Vec3(1f, 0f, 0f).cross(Vec3(0f, 1f, 0f)), 0f, 0f, 1f)
    }

    @Test
    fun `normalising a zero vector does not produce NaN`() {
        // A stationary stretch of track has zero direction, and a NaN here would take
        // out the whole frame rather than one segment.
        val n = Vec3(0f, 0f, 0f).normalised()

        assertThat(n.x.isNaN()).isFalse()
        assertVec(n, 0f, 0f, 0f)
    }
}
