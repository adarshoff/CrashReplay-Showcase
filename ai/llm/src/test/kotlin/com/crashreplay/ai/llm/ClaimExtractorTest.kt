package com.crashreplay.ai.llm

import com.crashreplay.core.reconstruction.ClaimType
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Claim extraction, against a scripted model.
 *
 * Two things are being protected here. First, the model must never see sensor data --
 * if it could, it would produce claims that agree with the timeline and verification
 * would be circular. Second, a reply that cannot be parsed must become a visible
 * UNKNOWN rather than a guess: coercing an invented enum value to the nearest real one
 * would put words in the rider's mouth and then check them.
 *
 * The statement is labelled one clause per call, so a scripted reply list is consumed
 * part by part (and the fake repeats its last reply when it runs out).
 */
class ClaimExtractorTest {

    private val transcript =
        "I was going about thirty, I braked before it hit me, and it came from the left"

    private val single = "I braked before it hit me"

    private fun reply(type: String, speed: Int? = null) =
        """{"claims":[{"type":"$type","speedKmh":${speed ?: "null"}}]}"""

    // ------------------------------------------------------------ happy path

    @Test
    fun `each part of the statement is labelled in its own call`() = runTest {
        val llm = FakeLocalLlm(
            listOf(
                reply("SPEED_BELOW_X", 30),
                reply("BRAKED_BEFORE_IMPACT"),
                reply("HIT_FROM_SIDE"),
            ),
        )

        val result = ClaimExtractor(llm).extract(transcript)

        assertThat(result.claims.map { it.type }).containsExactly(
            ClaimType.SPEED_BELOW_X,
            ClaimType.BRAKED_BEFORE_IMPACT,
            ClaimType.HIT_FROM_SIDE,
        ).inOrder()
        assertThat(llm.prompts).hasSize(3)
        assertThat(result.attempts).isEqualTo(3)
        assertThat(result.warning).isNull()
    }

    @Test
    fun `a stated speed is carried through in km per hour`() = runTest {
        val llm = FakeLocalLlm(listOf(reply("SPEED_BELOW_X", 30)))

        val claim = ClaimExtractor(llm).extract("I was going about thirty").claims.single()

        assertThat(claim.speedKmh).isWithin(0.01f).of(30f)
    }

    @Test
    fun `the quote is the rider's exact clause, never the model's copy`() = runTest {
        // A small model paraphrases. Whatever it writes as a quote is discarded.
        val llm = FakeLocalLlm(
            listOf("""{"claims":[{"type":"BRAKED_BEFORE_IMPACT","quote":"the rider braked"}]}"""),
        )

        val result = ClaimExtractor(llm).extract(transcript)

        assertThat(result.claims.map { it.quote }).containsExactly(
            "I was going about thirty",
            "I braked before it hit me",
            "it came from the left",
        ).inOrder()
    }

    @Test
    fun `a clause making two claims keeps both, but not a repeated type`() = runTest {
        val llm = FakeLocalLlm(
            listOf(
                """{"claims":[{"type":"BRAKED_BEFORE_IMPACT"},{"type":"SWERVED_LEFT"},""" +
                    """{"type":"BRAKED_BEFORE_IMPACT"}]}""",
            ),
        )

        val result = ClaimExtractor(llm).extract("I braked hard and swerved left")

        assertThat(result.claims.map { it.type })
            .containsExactly(ClaimType.BRAKED_BEFORE_IMPACT, ClaimType.SWERVED_LEFT)
    }

    // --------------------------------------------------------- the prompt

    @Test
    fun `the model is given the rider's words and nothing else`() = runTest {
        // The core of the honesty claim. A model that could see the timeline would
        // produce claims that match it, and verification would prove nothing.
        val llm = FakeLocalLlm(listOf(reply("OTHER")))

        ClaimExtractor(llm).extract(transcript)

        StatementParts.split(transcript).zip(llm.prompts).forEach { (part, prompt) ->
            assertThat(prompt).contains(part)
            listOf("peakG", "EventTimeline", "impactTimeMs", "speedSeries", "zone", "confidence")
                .forEach {
                    assertWithMessage("prompt leaked sensor data: %s", it)
                        .that(prompt).doesNotContain(it)
                }
        }
    }

    @Test
    fun `the prompt lists every allowed type and no others`() = runTest {
        val llm = FakeLocalLlm(listOf(reply("OTHER")))

        ClaimExtractor(llm).extract(single)

        val prompt = llm.prompts.single()
        ClaimType.entries.forEach {
            assertWithMessage("%s missing from prompt", it).that(prompt).contains(it.name)
        }
    }

    @Test
    fun `the prompt forbids judging the rider`() = runTest {
        val llm = FakeLocalLlm(listOf(reply("OTHER")))

        ClaimExtractor(llm).extract(single)

        assertThat(llm.prompts.single()).contains("Do not judge whether they are right")
    }

    // ------------------------------------------------------------- retries

    @Test
    fun `a malformed first reply is retried once and then succeeds`() = runTest {
        val llm = FakeLocalLlm(
            listOf("Sure! Here are the claims I found:", reply("BRAKED_BEFORE_IMPACT")),
        )

        val result = ClaimExtractor(llm).extract(single)

        assertThat(result.attempts).isEqualTo(2)
        assertThat(result.claims.single().type).isEqualTo(ClaimType.BRAKED_BEFORE_IMPACT)
        assertThat(result.warning).isNull()
    }

    @Test
    fun `the retry tells the model what was wrong with its first attempt`() = runTest {
        val llm = FakeLocalLlm(listOf(reply("HIT_FROM_BEHIND"), reply("HIT_FROM_REAR")))

        ClaimExtractor(llm).extract(single)

        assertThat(llm.prompts).hasSize(2)
        assertThat(llm.prompts[1]).contains("HIT_FROM_BEHIND")
        assertThat(llm.prompts[1]).contains("not one of the allowed types")
    }

    @Test
    fun `two bad replies give up on that part rather than guessing`() = runTest {
        val llm = FakeLocalLlm(listOf("no idea", "still no idea"))

        val result = ClaimExtractor(llm).extract(single)

        assertThat(result.claims.single().type).isEqualTo(ClaimType.OTHER)
        assertThat(result.claims.single().quote).isEqualTo(single)
        assertThat(result.warning).contains(single)
    }

    @Test
    fun `one unreadable part does not lose the others`() = runTest {
        val llm = FakeLocalLlm(
            listOf(
                reply("SPEED_BELOW_X", 30),
                "no idea",
                "still no idea",
                reply("HIT_FROM_SIDE"),
            ),
        )

        val result = ClaimExtractor(llm).extract(transcript)

        assertThat(result.claims.map { it.type }).containsExactly(
            ClaimType.SPEED_BELOW_X,
            ClaimType.OTHER,
            ClaimType.HIT_FROM_SIDE,
        ).inOrder()
        assertThat(result.warning).contains("I braked before it hit me")
        assertThat(result.warning).doesNotContain("it came from the left")
    }

    @Test
    fun `an invented enum value is never coerced to the nearest real one`() = runTest {
        // Mapping HIT_FROM_BEHIND to HIT_FROM_REAR would invent a claim the rider did
        // not make, and the verifier would then confirm or deny it as though they had.
        val llm = FakeLocalLlm(listOf(reply("HIT_FROM_BEHIND"), reply("ALSO_NOT_REAL")))

        val result = ClaimExtractor(llm).extract(single)

        assertThat(result.claims.map { it.type }).containsExactly(ClaimType.OTHER)
        assertThat(result.warning).isNotEmpty()
    }

    @Test
    fun `a model failure is handled without throwing`() = runTest {
        val llm = FakeLocalLlm(failWith = "model not loaded")

        val result = ClaimExtractor(llm).extract(single)

        assertThat(result.claims.single().type).isEqualTo(ClaimType.OTHER)
        assertThat(result.warning).contains("model not loaded")
    }

    @Test
    fun `an empty transcript asks the model nothing at all`() = runTest {
        val llm = FakeLocalLlm(listOf("""{"claims":[]}"""))

        val result = ClaimExtractor(llm).extract("   ")

        assertThat(result.claims).isEmpty()
        assertThat(llm.prompts).isEmpty()
    }

    // ---------------------------------------------------------- robustness

    @Test
    fun `JSON wrapped in markdown fences is still read`() = runTest {
        val llm = FakeLocalLlm(listOf("```json\n${reply("WAS_STATIONARY")}\n```"))

        val result = ClaimExtractor(llm).extract("I was completely stopped")

        assertThat(result.claims.single().type).isEqualTo(ClaimType.WAS_STATIONARY)
        assertThat(result.attempts).isEqualTo(1)
    }

    @Test
    fun `JSON surrounded by chatter is still read`() = runTest {
        val llm = FakeLocalLlm(
            listOf("Here you go: ${reply("SWERVED_LEFT")} Let me know if you need anything else!"),
        )

        val result = ClaimExtractor(llm).extract("I went to the left")

        assertThat(result.claims.single().type).isEqualTo(ClaimType.SWERVED_LEFT)
    }

    @Test
    fun `an empty claims array is treated as a failure, not as no claims`() = runTest {
        // Usually the model declining rather than a clause genuinely containing
        // nothing, so it earns a retry.
        val llm = FakeLocalLlm(listOf("""{"claims":[]}""", reply("BRAKED_BEFORE_IMPACT")))

        val result = ClaimExtractor(llm).extract(single)

        assertThat(result.attempts).isEqualTo(2)
        assertThat(result.claims.single().type).isEqualTo(ClaimType.BRAKED_BEFORE_IMPACT)
    }

    @Test
    fun `latency and accelerator are reported for the performance pass`() = runTest {
        val llm = FakeLocalLlm(
            responses = listOf(reply("OTHER")),
            availability = LlmAvailability.Ready("gemma3-1b", LlmAccelerator.NPU),
            latencyMs = 120,
        )

        val result = ClaimExtractor(llm).extract(transcript)

        // Three parts, one call each: the total is what the rider waits for.
        assertThat(result.latencyMs).isEqualTo(360)
        assertThat(result.accelerator).isEqualTo(LlmAccelerator.NPU)
    }
}
