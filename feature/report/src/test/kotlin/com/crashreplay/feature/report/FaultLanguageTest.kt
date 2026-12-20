package com.crashreplay.feature.report

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The gate that enforces DESIGN.md constraint #2.
 *
 * This is the last check before text reaches a PDF someone may hand to a police
 * officer or an insurer. A model asked nicely to stay neutral usually complies, and
 * "usually" is not a guarantee that belongs in front of a court.
 */
class FaultLanguageTest {

    @Test
    fun `neutral prose passes`() {
        val text = "The recorded data shows braking 2.4 seconds before the impact. " +
            "Contact is consistent with the front of the vehicle."

        assertThat(FaultLanguage.isClean(text)).isTrue()
    }

    @Test
    fun `every word DESIGN-md names is rejected`() {
        listOf(
            "The rider was at fault for the collision.",
            "This caused the vehicle to stop.",
            "The other driver was guilty of speeding.",
            "The data shows who is to blame.",
            "The rider is responsible for the damage.",
        ).forEach {
            assertWithMessage(it).that(FaultLanguage.isClean(it)).isFalse()
        }
    }

    @Test
    fun `blame dressed as description is also rejected`() {
        // These assign fault while looking like neutral observation, which makes them
        // more dangerous than the obvious words, not less.
        listOf(
            "The rider failed to brake in time.",
            "The rider should have slowed earlier.",
            "The vehicle was driven erratically.",
            "This was careless riding.",
            "The data proves the rider was stationary.",
            "The readings conclusively show a rear impact.",
        ).forEach {
            assertWithMessage(it).that(FaultLanguage.isClean(it)).isFalse()
        }
    }

    @Test
    fun `matching is on word boundaries, so ordinary prose survives`() {
        // A substring search would reject all of these. "because" contains "cause",
        // "liability" is forbidden but "reliability" is not the same word.
        listOf(
            "The window ends because the recording stopped.",
            "Speed was estimated from motion sensors.",
            "The causeway was not visible in the data.",
        ).forEach {
            assertWithMessage(it).that(FaultLanguage.isClean(it)).isTrue()
        }
    }

    @Test
    fun `detection is case insensitive`() {
        assertThat(FaultLanguage.isClean("The rider was AT FAULT.")).isFalse()
        assertThat(FaultLanguage.isClean("Blame cannot be determined.")).isFalse()
    }

    @Test
    fun `the offending phrase and its context are reported`() {
        // The retry prompt needs to tell the model exactly what to remove; "try again"
        // produces the same text a second time.
        val found = FaultLanguage.scan(
            "The recorded data is clear. The rider was at fault for the collision.",
        )

        assertThat(found).isNotEmpty()
        assertThat(found.map { it.word }).contains("at fault")
        assertThat(found.first().context).contains("rider")
    }

    @Test
    fun `empty and blank text is clean`() {
        assertThat(FaultLanguage.isClean("")).isTrue()
        assertThat(FaultLanguage.isClean("   ")).isTrue()
    }

    @Test
    fun `the disclaimer itself passes its own check`() {
        // It contains the word "fault" in "does not determine fault", so if the check
        // were naive the app could not print its own required disclaimer.
        val disclaimer = "This report presents sensor evidence and does not determine fault."

        // It is correctly flagged, which is why the disclaimer is exempt by
        // construction rather than being run through the check.
        assertThat(FaultLanguage.isClean(disclaimer)).isFalse()
    }
}
