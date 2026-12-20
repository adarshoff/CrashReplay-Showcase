package com.crashreplay.feature.report

import com.crashreplay.ai.llm.FakeLocalLlm
import com.crashreplay.ai.llm.LlmAccelerator
import com.crashreplay.ai.llm.LlmAvailability
import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The model is allowed to write one paragraph, and is trusted with nothing.
 *
 * These tests exist because "we told the model to stay neutral" is a claim about a
 * prompt, and this project's pitch is that neutrality is a property of the code.
 */
class ReportProseTest {

    private val neutral =
        "The data shows braking 2.4 s before an impact peaking at 4.2 g, consistent " +
            "with contact at the rear. The vehicle came to rest 1.2 s afterwards."

    @Test
    fun `neutral prose that matches the facts is used`() = runTest {
        val llm = FakeLocalLlm(responses = listOf(neutral))

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.MODEL)
        assertThat(result.text).isEqualTo(neutral)
        assertThat(result.attempts).isEqualTo(1)
    }

    @Test
    fun `prose that drops the figures for adjectives falls back to the template`() = runTest {
        // What the model wrote on the iQOO 15 for a ride with no crash in it.
        val hyped = "The data shows that braking was recorded at an extremely high speed " +
            "into this recording. The vehicle came to rest at an astonishing speed."
        val llm = FakeLocalLlm(responses = listOf(hyped))

        val result = ReportProse(llm).write(facts(momentTimeline()))

        assertThat(result.source).isEqualTo(ProseSource.TEMPLATE)
        assertThat(result.note).contains("left out recorded figures")
    }

    @Test
    fun `dramatising words are rejected even when the figures are kept`() = runTest {
        val llm = FakeLocalLlm(
            responses = listOf(
                "The data shows an impressive impact of 4.2 g at the rear, braking 2.4 s " +
                    "before, and rest 1.2 s after.",
                neutral,
            ),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.MODEL)
        assertThat(result.text).isEqualTo(neutral)
        assertThat(result.attempts).isEqualTo(2)
    }

    @Test
    fun `statement counts are never left to the model`() = runTest {
        // On the phone, Gemma rewrote "1 supported, 2 not supported" as "two do not
        // provide any data". The counts now bypass the model and are appended exactly.
        val llm = FakeLocalLlm(responses = listOf(neutral))
        val withClaims = facts(
            claims = listOf(
                claimResult(ClaimType.HIT_FROM_REAR, ClaimStatus.CONFIRMED, "rear"),
                claimResult(ClaimType.BRAKED_BEFORE_IMPACT, ClaimStatus.NOT_SUPPORTED, "none"),
                claimResult(ClaimType.WAS_STATIONARY, ClaimStatus.NOT_SUPPORTED, "moving"),
            ),
        )

        val result = ReportProse(llm).write(withClaims)

        val counts = ReportNarrative.claimsSentence(withClaims, EnglishPhrases)!!
        assertThat(counts).contains("1 are supported")
        assertThat(result.text).isEqualTo("$neutral $counts")
        assertThat(llm.prompts.single()).doesNotContain("statements checked")
    }

    @Test
    fun `prose that assigns blame is rejected and regenerated`() = runTest {
        val llm = FakeLocalLlm(
            responses = listOf(
                "The rider was at fault; the late braking caused the collision.",
                neutral,
            ),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.MODEL)
        assertThat(result.text).isEqualTo(neutral)
        assertThat(result.attempts).isEqualTo(2)
        assertThat(result.rejectedPhrases.map { it.word }).containsAtLeast("at fault", "caused")
    }

    @Test
    fun `the retry names the exact words that were rejected`() = runTest {
        // "Try again" produces the same paragraph a second time. The complaint has to
        // be specific enough to act on.
        val llm = FakeLocalLlm(responses = listOf("The rider was to blame.", neutral))

        ReportProse(llm).write(facts())

        assertThat(llm.prompts).hasSize(2)
        assertThat(llm.prompts[1]).contains("PREVIOUS ATTEMPT WAS REJECTED")
        assertThat(llm.prompts[1]).contains("blame")
    }

    @Test
    fun `a model that will not stop assigning blame loses its turn`() = runTest {
        val llm = FakeLocalLlm(responses = listOf("The rider caused this."))

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.TEMPLATE)
        assertThat(result.text).isNull()
        assertThat(result.attempts).isEqualTo(3)
        assertThat(result.note).contains("assigns blame")
    }

    // ------------------------------------------------------- invented numbers

    @Test
    fun `a number that is not in the facts is rejected`() = runTest {
        // 55 km/h appears nowhere in the verified facts. A report saying it would be
        // the app inventing evidence about a rider's speed.
        val llm = FakeLocalLlm(
            responses = listOf(
                "The data shows the vehicle travelling at around 55 km/h before the impact.",
                neutral,
            ),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.MODEL)
        assertThat(result.attempts).isEqualTo(2)
        assertThat(result.rejectedNumbers).contains("55")
    }

    @Test
    fun `rounding a fact is not treated as inventing one`() = runTest {
        // The facts say "4.2 g"; "4.2" written as part of ordinary prose is the same
        // number. Rejecting tidy phrasing would make the check useless in practice.
        val llm = FakeLocalLlm(
            responses = listOf("An impact of 4.2 g was recorded, 2.4 s after braking began."),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.MODEL)
        assertThat(result.rejectedNumbers).isEmpty()
    }

    @Test
    fun `the number check is on values, not on strings`() {
        val prose = ReportProse(FakeLocalLlm())
        val verified = listOf("An impact peaking at 4.20 g.", "Speed up to 38 km/h.")

        assertThat(prose.unsupportedNumbers("Impact of 4.2 g at 38 km/h.", verified)).isEmpty()
        assertThat(prose.unsupportedNumbers("Impact of 4.9 g.", verified)).containsExactly("4.9")
    }

    // ------------------------------------------------------------- what it sees

    @Test
    fun `the model is shown verified sentences and nothing else`() = runTest {
        val llm = FakeLocalLlm(responses = listOf(neutral))

        ReportProse(llm).write(facts())

        val prompt = llm.prompts.single()
        // No raw sensor vocabulary: if these words were in the prompt, the model would
        // be in a position to draw its own conclusions from data nobody verified.
        listOf("accelerometer", "quaternion", "gyroscope", "csv", "lax", "t_nanos")
            .forEach {
                assertWithMessage("prompt leaked '%s'", it)
                    .that(prompt.lowercase()).doesNotContain(it)
            }

        ReportNarrative.summarySentences(facts(), EnglishPhrases).forEach {
            assertThat(prompt).contains(it)
        }
    }

    @Test
    fun `the prompt forbids fault language explicitly`() = runTest {
        val llm = FakeLocalLlm(responses = listOf(neutral))

        ReportProse(llm).write(facts())

        // Belt and braces: the check catches it, and the prompt discourages it. The
        // check is what makes the guarantee; the prompt is what makes retries rare.
        assertThat(llm.prompts.single()).contains("Never say or suggest who is at fault")
    }

    // --------------------------------------------------------- missing model

    @Test
    fun `a missing model falls back to templates without failing the report`() = runTest {
        val llm = FakeLocalLlm(
            availability = LlmAvailability.ModelMissing("/data/.../model.litertlm"),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.TEMPLATE)
        assertThat(result.note).contains("No language model is loaded")
        assertThat(llm.prompts).isEmpty()
    }

    @Test
    fun `a stub is never presented as a model that wrote prose`() = runTest {
        // Found on the device: the fake answered a prose prompt with its canned claim
        // JSON, the number check rejected it, and the screen then said "the model used
        // figures that are not in the sensor record" -- implying a model existed and
        // misbehaved. There is no model. Saying so is the honest answer, and the
        // report is complete either way.
        val llm = FakeLocalLlm(
            responses = listOf(neutral),
            availability = LlmAvailability.Ready("fake", LlmAccelerator.CPU, isStub = true),
        )

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.TEMPLATE)
        assertThat(result.note).contains("No language model is installed")
        assertThat(llm.prompts).isEmpty()
    }

    @Test
    fun `a model that throws falls back rather than losing the report`() = runTest {
        val llm = FakeLocalLlm(failWith = "out of memory")

        val result = ReportProse(llm).write(facts())

        assertThat(result.source).isEqualTo(ProseSource.TEMPLATE)
        assertThat(result.note).contains("out of memory")
    }

    @Test
    fun `an empty reply is retried, not printed`() = runTest {
        val llm = FakeLocalLlm(responses = listOf("", neutral))

        val result = ReportProse(llm).write(facts())

        assertThat(result.text).isEqualTo(neutral)
        assertThat(llm.prompts[1]).contains("previous reply was empty")
    }

    @Test
    fun `markdown fencing and a leading label are stripped`() = runTest {
        val llm = FakeLocalLlm(responses = listOf("Paragraph:\n  $neutral  "))

        val result = ReportProse(llm).write(facts())

        assertThat(result.text).isEqualTo(neutral)
    }

    @Test
    fun `the accelerator and latency are reported, not guessed`() = runTest {
        val llm = FakeLocalLlm(
            responses = listOf("The rider caused this.", neutral),
            availability = LlmAvailability.Ready("test-model", LlmAccelerator.CPU),
            latencyMs = 130,
        )

        val result = ReportProse(llm).write(facts())

        // Both attempts cost time, and the privacy screen must show what it really cost.
        assertThat(result.latencyMs).isEqualTo(260)
        assertThat(result.accelerator).isEqualTo(LlmAccelerator.CPU)
    }
}
