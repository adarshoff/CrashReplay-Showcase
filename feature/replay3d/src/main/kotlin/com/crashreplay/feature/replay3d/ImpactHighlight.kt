package com.crashreplay.feature.replay3d

import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.ImpactZone
import kotlin.math.cos
import kotlin.math.sin

/**
 * How the struck side of the vehicle is lit.
 *
 * This is the most assertive thing on the 3D screen -- a glowing panel reads as
 * "it was hit here" faster than any sentence -- so it obeys the same rules as the
 * report's wording:
 *
 *  - **UNKNOWN lights nothing.** When reconstruction could not establish a direction,
 *    painting one would be the app inventing evidence in the most persuasive form it
 *    has.
 *  - **Confidence is shown as spread, not only brightness.** A LOW-confidence impact
 *    glows dimmer *and* wider, so the uncertainty is visible in the picture itself
 *    rather than only in a label a viewer may not read.
 *  - **It lights at the moment of impact, not before.** At -5 s nothing has hit the
 *    vehicle yet, and the replay should not show that it has.
 */
data class ImpactHighlight(
    /** Model-space unit direction towards the struck side: nose is -Z, right is +X. */
    val directionX: Float,
    val directionZ: Float,
    /** Peak glow, 0..1. Zero means draw no highlight at all. */
    val strength: Float,
    /** Half-angle of the lit region, degrees. Wider when less certain. */
    val spreadDeg: Float,
    /** Said beside the view, so the colour is never the only statement. */
    val caption: String,
) {
    val isVisible: Boolean get() = strength > 0f

    /** Glow at replay time [tMs], ramping in over [RAMP_MS] from the impact. */
    fun strengthAt(tMs: Long, impactTimeMs: Long = 0): Float = when {
        !isVisible -> 0f
        tMs < impactTimeMs -> 0f
        else -> strength * ((tMs - impactTimeMs).toFloat() / RAMP_MS).coerceIn(0f, 1f)
    }

    companion object {
        const val RAMP_MS = 250f

        val NONE = ImpactHighlight(0f, -1f, 0f, 0f, "No impact was detected.")

        fun from(impact: ImpactSummary?): ImpactHighlight {
            if (impact == null) return NONE

            if (impact.zone == ImpactZone.UNKNOWN) {
                return NONE.copy(
                    caption = "Impact direction could not be established, so no side " +
                        "is highlighted.",
                )
            }

            val (strength, spread) = when (impact.confidence) {
                Confidence.HIGH -> 1.0f to 40f
                Confidence.MEDIUM -> 0.75f to 55f
                Confidence.LOW -> 0.45f to 75f
            }

            // directionDeg is where the force came from, clockwise from the nose.
            val r = Math.toRadians(impact.directionDeg.toDouble())
            return ImpactHighlight(
                directionX = sin(r).toFloat(),
                directionZ = -cos(r).toFloat(),
                strength = strength,
                spreadDeg = spread,
                caption = "Highlighted: contact consistent with the " +
                    "${zoneWords(impact.zone)} " +
                    "(${impact.confidence.name.lowercase()} confidence).",
            )
        }

        private fun zoneWords(zone: ImpactZone) = when (zone) {
            ImpactZone.FRONT -> "front"
            ImpactZone.REAR -> "rear"
            ImpactZone.LEFT -> "left side"
            ImpactZone.RIGHT -> "right side"
            ImpactZone.UNKNOWN -> "an unknown side"
        }
    }
}
