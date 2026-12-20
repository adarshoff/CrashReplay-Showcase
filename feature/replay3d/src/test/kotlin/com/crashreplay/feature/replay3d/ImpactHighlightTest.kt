package com.crashreplay.feature.replay3d

import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.ImpactZone
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The glowing panel is the most persuasive thing on the 3D screen, so it gets held to
 * the same standard as the report's wording.
 */
class ImpactHighlightTest {

    private fun impact(
        directionDeg: Float,
        zone: ImpactZone,
        confidence: Confidence = Confidence.HIGH,
    ) = ImpactSummary(peakG = 4f, directionDeg = directionDeg, zone = zone, confidence = confidence)

    // ------------------------------------------------------------ direction

    @Test
    fun `a head-on impact lights the nose, which is minus Z`() {
        val h = ImpactHighlight.from(impact(0f, ImpactZone.FRONT))

        assertThat(h.directionX).isWithin(1e-4f).of(0f)
        assertThat(h.directionZ).isWithin(1e-4f).of(-1f)
    }

    @Test
    fun `an impact on the right lights the right, not the left`() {
        // directionDeg is where the force came FROM, clockwise from the nose. Lighting
        // the opposite side would be the 180-degree error EventTimeline warns about,
        // drawn in red on the screen a rider shows an insurer.
        val h = ImpactHighlight.from(impact(90f, ImpactZone.RIGHT))

        assertThat(h.directionX).isWithin(1e-4f).of(1f)
        assertThat(h.directionZ).isWithin(1e-4f).of(0f)
    }

    @Test
    fun `a rear impact lights the tail`() {
        val h = ImpactHighlight.from(impact(180f, ImpactZone.REAR))

        assertThat(h.directionZ).isWithin(1e-4f).of(1f)
    }

    @Test
    fun `a left impact lights the left`() {
        val h = ImpactHighlight.from(impact(270f, ImpactZone.LEFT))

        assertThat(h.directionX).isWithin(1e-4f).of(-1f)
    }

    @Test
    fun `the highlight direction agrees with the vehicle's own frame`() {
        // The vehicle mesh is nose along -Z with its right at +X; the glow is computed
        // in that frame. If the two ever disagreed, the right glow would land on the
        // left panel of an otherwise correct model.
        val right = ImpactHighlight.from(impact(90f, ImpactZone.RIGHT))
        val car = VehicleModel.of(VehicleType.CAR)

        val rightmostX = car.parts.maxOf { part ->
            (0 until part.mesh.vertexCount).maxOf { part.mesh.positions[it * 3] }
        }
        assertThat(rightmostX * right.directionX).isGreaterThan(0f)
    }

    // -------------------------------------------------------------- honesty

    @Test
    fun `an unknown direction lights nothing at all`() {
        // The one rule that matters most. Painting a side when reconstruction could not
        // establish one is the app inventing evidence in its most persuasive form.
        val h = ImpactHighlight.from(impact(12f, ImpactZone.UNKNOWN, Confidence.LOW))

        assertThat(h.isVisible).isFalse()
        assertThat(h.strengthAt(5_000)).isEqualTo(0f)
        assertThat(h.caption).contains("could not be established")
    }

    @Test
    fun `no impact lights nothing`() {
        val h = ImpactHighlight.from(null)

        assertThat(h.isVisible).isFalse()
        assertThat(h.strengthAt(5_000)).isEqualTo(0f)
    }

    @Test
    fun `less confidence means dimmer and wider, never the reverse`() {
        val high = ImpactHighlight.from(impact(0f, ImpactZone.FRONT, Confidence.HIGH))
        val medium = ImpactHighlight.from(impact(0f, ImpactZone.FRONT, Confidence.MEDIUM))
        val low = ImpactHighlight.from(impact(0f, ImpactZone.FRONT, Confidence.LOW))

        assertThat(high.strength).isGreaterThan(medium.strength)
        assertThat(medium.strength).isGreaterThan(low.strength)

        // Uncertainty drawn as spread, so it shows in the picture, not only in a label.
        assertThat(high.spreadDeg).isLessThan(medium.spreadDeg)
        assertThat(medium.spreadDeg).isLessThan(low.spreadDeg)
    }

    @Test
    fun `a low-confidence impact still never glows as hard as a certain one`() {
        val low = ImpactHighlight.from(impact(0f, ImpactZone.FRONT, Confidence.LOW))

        assertThat(low.strengthAt(10_000)).isLessThan(0.5f)
    }

    @Test
    fun `the caption states the confidence in words`() {
        val h = ImpactHighlight.from(impact(180f, ImpactZone.REAR, Confidence.MEDIUM))

        assertThat(h.caption).contains("rear")
        assertThat(h.caption).contains("medium confidence")
        assertThat(h.caption).contains("consistent with")
    }

    @Test
    fun `the caption assigns no blame`() {
        // Same wording rules as the report: "consistent with", never "caused by".
        val blame = listOf("fault", "caused", "blame", "responsible", "guilty")
        ImpactZone.entries.forEach { zone ->
            Confidence.entries.forEach { confidence ->
                val caption = ImpactHighlight.from(impact(45f, zone, confidence)).caption.lowercase()
                blame.forEach { word ->
                    assertWithMessage("%s / %s", zone, confidence).that(caption).doesNotContain(word)
                }
            }
        }
    }

    // ----------------------------------------------------------------- time

    @Test
    fun `nothing glows before the impact happens`() {
        // At -5 s the vehicle has not been struck, and the replay should not say it has.
        val h = ImpactHighlight.from(impact(0f, ImpactZone.FRONT))

        assertThat(h.strengthAt(-5_000)).isEqualTo(0f)
        assertThat(h.strengthAt(-1)).isEqualTo(0f)
    }

    @Test
    fun `the glow ramps in at the moment of impact and then holds`() {
        val h = ImpactHighlight.from(impact(0f, ImpactZone.FRONT))

        val start = h.strengthAt(0)
        val mid = h.strengthAt(ImpactHighlight.RAMP_MS.toLong() / 2)
        val full = h.strengthAt(5_000)

        assertThat(start).isEqualTo(0f)
        assertThat(mid).isGreaterThan(0f)
        assertThat(mid).isLessThan(full)
        assertThat(full).isWithin(1e-5f).of(h.strength)
    }

    @Test
    fun `the ramp respects an impact that is not at zero`() {
        val h = ImpactHighlight.from(impact(0f, ImpactZone.FRONT))

        assertThat(h.strengthAt(tMs = 900, impactTimeMs = 1_000)).isEqualTo(0f)
        assertThat(h.strengthAt(tMs = 5_000, impactTimeMs = 1_000)).isGreaterThan(0f)
    }
}
