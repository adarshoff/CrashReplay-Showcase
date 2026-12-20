package com.crashreplay.ai.llm

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimType
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The two misses measured on the iQOO 15, and the labels that must survive. */
class ClaimWordingTest {

    private fun label(type: ClaimType, clause: String) =
        ClaimWording.check(Claim(type, quote = clause), clause).type

    @Test
    fun `labels the model got wrong on the phone become OTHER`() {
        // Both came back BRAKED_BEFORE_IMPACT from Gemma 3 1B on the NPU.
        assertWithMessage("blame").that(label(ClaimType.BRAKED_BEFORE_IMPACT, "it was his fault"))
            .isEqualTo(ClaimType.OTHER)
        // Whisper spelled it "break"; the negation is what matters.
        assertWithMessage("negated").that(label(ClaimType.BRAKED_BEFORE_IMPACT, "I did not break"))
            .isEqualTo(ClaimType.OTHER)
        assertWithMessage("no time").that(label(ClaimType.BRAKED_BEFORE_IMPACT, "there was no time to brake"))
            .isEqualTo(ClaimType.OTHER)
        // The model inferred "from behind"; the rider never said where it came from.
        assertWithMessage("inferred").that(label(ClaimType.HIT_FROM_REAR, "a bus hit me"))
            .isEqualTo(ClaimType.OTHER)
        assertWithMessage("hindi negated").that(label(ClaimType.BRAKED_BEFORE_IMPACT, "मैंने ब्रेक नहीं लगाया"))
            .isEqualTo(ClaimType.OTHER)
    }

    @Test
    fun `labels the model got right on the phone are kept`() {
        val kept = mapOf(
            "I was going about 30" to ClaimType.SPEED_BELOW_X,
            "the car hit me from behind" to ClaimType.HIT_FROM_REAR,
            "I had stopped at the signal" to ClaimType.WAS_STATIONARY,
            "I swerved to the left" to ClaimType.SWERVED_LEFT,
            "then it hit my front" to ClaimType.HIT_FROM_FRONT,
            "A scooter came at me from the right" to ClaimType.HIT_FROM_SIDE,
            "I was doing maybe 50" to ClaimType.SPEED_BELOW_X,
            "I hit the car in front" to ClaimType.HIT_FROM_FRONT,
            "I braked hard before the impact" to ClaimType.BRAKED_BEFORE_IMPACT,
            "I was not moving" to ClaimType.WAS_STATIONARY,
            "मैंने ब्रेक लगाया" to ClaimType.BRAKED_BEFORE_IMPACT,
            "पीछे से टक्कर लगी" to ClaimType.HIT_FROM_REAR,
        )
        kept.forEach { (clause, type) ->
            assertWithMessage(clause).that(label(type, clause)).isEqualTo(type)
        }
    }
}
