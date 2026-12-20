package com.crashreplay.feature.report

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LightingTest {

    private fun summary(lux: Float?, phrases: ReportPhrases = EnglishPhrases) =
        ReportNarrative.summarySentences(facts().copy(ambientLux = lux), phrases)

    @Test
    fun `a low reading is stated as consistent with dark conditions`() {
        assertThat(summary(3f)).contains(
            "Just before the impact, the phone's light sensor read 3 lux, " +
                "consistent with dark conditions.",
        )
    }

    @Test
    fun `a bright reading is stated as consistent with daylight`() {
        assertThat(summary(20_000f).any { "consistent with daylight" in it }).isTrue()
    }

    @Test
    fun `an in-between reading gives the number and no conclusion`() {
        val line = summary(300f).single { "light sensor" in it }

        assertThat(line).doesNotContain("consistent")
        assertThat(line).contains("300 lux")
    }

    @Test
    fun `no reading, or a covered phone, says nothing about light`() {
        assertThat(summary(null).none { "light" in it }).isTrue()
    }

    @Test
    fun `Hindi and Tamil reports state it too`() {
        assertThat(summary(3f, HindiPhrases).any { "लक्स" in it }).isTrue()
        assertThat(summary(3f, TamilPhrases).any { "லக்ஸ்" in it }).isTrue()
    }
}
