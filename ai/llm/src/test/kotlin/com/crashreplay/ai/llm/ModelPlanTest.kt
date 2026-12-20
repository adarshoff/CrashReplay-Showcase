package com.crashreplay.ai.llm

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Which model runs on which accelerator.
 *
 * The NPU claim is scored from device telemetry at the finale. These tests are about
 * the app only ever *trying* the NPU with a model built for this exact chip -- and
 * never believing a model is NPU-capable because it happens to be on the phone.
 */
class ModelPlanTest {

    private val general = "gemma3-1b-it-int4.litertlm"
    private val iqoo = "Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm"
    private val s25 = "Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm"

    @Test
    fun `on the iQOO 15 the chip's own model goes on the NPU first`() {
        val plan = ModelPlan.attempts(listOf(general, iqoo), socModel = "SM8850")

        assertThat(plan.first()).isEqualTo(LoadAttempt(iqoo, LlmAccelerator.NPU))
    }

    @Test
    fun `the general model is the fallback, GPU before CPU`() {
        val plan = ModelPlan.attempts(listOf(general, iqoo), socModel = "SM8850")

        assertThat(plan.drop(1)).containsExactly(
            LoadAttempt(general, LlmAccelerator.GPU),
            LoadAttempt(general, LlmAccelerator.CPU),
        ).inOrder()
    }

    @Test
    fun `an NPU model for a different chip is never tried`() {
        // An sm8750 build on an sm8850 phone would fail at best and misbehave at worst.
        val plan = ModelPlan.attempts(listOf(general, s25), socModel = "SM8850")

        assertThat(plan.map { it.fileName }).doesNotContain(s25)
        assertThat(plan.map { it.accelerator }).doesNotContain(LlmAccelerator.NPU)
    }

    @Test
    fun `a phone with no NPU model uses GPU then CPU`() {
        // The Samsung the app is developed on: Exynos, no Qualcomm NPU model.
        val plan = ModelPlan.attempts(listOf(general), socModel = "s5e9945")

        assertThat(plan).containsExactly(
            LoadAttempt(general, LlmAccelerator.GPU),
            LoadAttempt(general, LlmAccelerator.CPU),
        ).inOrder()
    }

    @Test
    fun `an unknown chip never gets the NPU`() {
        // Build.SOC_MODEL needs Android 12; below that the chip is unknown.
        val plan = ModelPlan.attempts(listOf(general, iqoo), socModel = null)

        assertThat(plan.map { it.accelerator }).doesNotContain(LlmAccelerator.NPU)
    }

    @Test
    fun `only NPU models present, on the wrong chip, means nothing to try`() {
        assertThat(ModelPlan.attempts(listOf(s25), socModel = "SM8850")).isEmpty()
    }

    @Test
    fun `files that are not models are ignored`() {
        val plan = ModelPlan.attempts(listOf("notes.txt", "gemma.task", general), "SM8850")

        assertThat(plan.map { it.fileName }.distinct()).containsExactly(general)
    }

    @Test
    fun `chip names match regardless of case`() {
        val plan = ModelPlan.attempts(listOf("model_SM8850.litertlm"), socModel = "sm8850")

        assertThat(plan.single().accelerator).isEqualTo(LlmAccelerator.NPU)
    }

    @Test
    fun `display name is readable`() {
        assertThat(ModelPlan.displayName(iqoo)).isEqualTo("Gemma3-1B-IT q4 ekv1280 sm8850")
    }
}
