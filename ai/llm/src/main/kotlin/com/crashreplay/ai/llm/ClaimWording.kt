package com.crashreplay.ai.llm

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimType

/**
 * Checks that a label the model chose is backed by the rider's own words.
 *
 * Measured on the iQOO 15 (Gemma 3 1B on the NPU, five spoken statements): 10 of 12
 * clauses were labelled right, and both misses fell back to BRAKED_BEFORE_IMPACT --
 * "it was his fault" and "I did not brake". The second is the dangerous one: a rider
 * saying they did NOT brake would be checked as claiming they did. A small model
 * guessing under doubt is expected; code catching it is the design (DESIGN.md #5).
 *
 * The rule is narrow: a label needs at least one cue word for it in the clause, and
 * the action labels must not be negated. A label that fails becomes OTHER -- shown to
 * the rider as their words, never checked against the sensors -- so this can only
 * remove a claim, never invent one. English and Hindi cues, because the statement
 * may be in either (whisper writes Hindi in Devanagari).
 */
object ClaimWording {

    fun check(claim: Claim, clause: String): Claim {
        val words = clause.lowercase()
        val cues = CUES[claim.type] ?: return claim
        val cued = cues.any { it in words }
        val negated = claim.type in NEGATABLE && NEGATIONS.any { it.containsMatchIn(words) }
        return if (cued && !negated) claim else Claim(ClaimType.OTHER, quote = claim.quote)
    }

    private val CUES: Map<ClaimType, List<String>> = mapOf(
        ClaimType.BRAKED_BEFORE_IMPACT to listOf(
            "brak", "break", "slow", "stop", "halt", "ब्रेक", "रोक", "धीमा", "धीरे",
        ),
        ClaimType.WAS_STATIONARY to listOf(
            "stop", "stationary", "standing", "parked", "not moving", "waiting", "signal",
            "still", "didn't move", "did not move", "रुक", "खड़",
        ),
        ClaimType.SPEED_BELOW_X to listOf(
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "km", "speed", "kilomet",
            "ten", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty",
            "स्पीड", "रफ़्तार", "रफ्तार", "किलोमीटर",
        ),
        ClaimType.SWERVED_LEFT to listOf("left", "बाएं", "बायें", "बाईं", "लेफ्ट"),
        ClaimType.SWERVED_RIGHT to listOf("right", "दाएं", "दायें", "दाईं", "राइट"),
        ClaimType.HIT_FROM_REAR to listOf(
            "behind", "back", "rear", "पीछे",
        ),
        ClaimType.HIT_FROM_FRONT to listOf(
            "front", "ahead", "head-on", "head on", "आगे", "सामने",
        ),
        ClaimType.HIT_FROM_SIDE to listOf(
            "side", "left", "right", "बगल", "साइड", "बाएं", "दाएं", "बाईं", "दाईं",
        ),
    )

    /**
     * Things a rider did, which a "not" reverses. Not WAS_STATIONARY: "I was not
     * moving" is how people say it. Not where contact came from: no such reading.
     */
    private val NEGATABLE = setOf(
        ClaimType.BRAKED_BEFORE_IMPACT,
        ClaimType.SWERVED_LEFT,
        ClaimType.SWERVED_RIGHT,
    )

    private val NEGATIONS = listOf(
        Regex("""\bnot\b"""),
        Regex("""n't\b"""),
        Regex("""\bnever\b"""),
        Regex("""\bno time\b"""),
        Regex("""\bunable\b"""),
        Regex("""\bfailed to\b"""),
        Regex("""नहीं"""),
        Regex("""ना\s"""),
    )
}
