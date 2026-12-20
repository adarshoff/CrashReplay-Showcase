package com.crashreplay.feature.evidence

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The plate normaliser.
 *
 * The governing rule is DESIGN.md's: never auto-trust. The dangerous failure here is
 * not refusing to read a plate -- the user simply types it -- but silently "correcting"
 * one valid plate into a different valid plate, which then looks authoritative in a
 * report and is wrong. Several tests below exist only to pin that down.
 */
class PlateNormalizerTest {

    @Test
    fun `a clean standard plate is formatted into groups`() {
        val result = PlateNormalizer.normalize("TN01AB1234")

        assertThat(result.formatted).isEqualTo("TN 01 AB 1234")
        assertThat(result.recognised).isTrue()
    }

    @Test
    fun `existing spacing and punctuation are ignored`() {
        listOf("TN 01 AB 1234", "TN-01-AB-1234", "tn01ab1234", " TN01 AB1234 ").forEach {
            assertWithMessage(it).that(PlateNormalizer.normalize(it).formatted)
                .isEqualTo("TN 01 AB 1234")
        }
    }

    @Test
    fun `real plate layouts across the country are recognised`() {
        mapOf(
            "KA05J1111" to "KA 05 J 1111",
            "DL3CAB123" to "DL 3 CAB 123",
            "MH12DE1433" to "MH 12 DE 1433",
            "WB06F5561" to "WB 06 F 5561",
            "KL7CD9999" to "KL 7 CD 9999",
        ).forEach { (input, expected) ->
            val result = PlateNormalizer.normalize(input)
            assertWithMessage(input).that(result.formatted).isEqualTo(expected)
            assertWithMessage(input).that(result.recognised).isTrue()
        }
    }

    @Test
    fun `the Bharat series is recognised`() {
        val result = PlateNormalizer.normalize("22BH1234AB")

        assertThat(result.formatted).isEqualTo("22 BH 1234 AB")
        assertThat(result.recognised).isTrue()
    }

    // ------------------------------------------------- confusable characters

    @Test
    fun `a zero read in the state code is repaired to a letter`() {
        // "TN" misread as "TN" is fine; "0D" should become "OD" (Odisha).
        val result = PlateNormalizer.normalize("0D02AB1234")

        assertThat(result.formatted).isEqualTo("OD 02 AB 1234")
        assertThat(result.recognised).isTrue()
    }

    @Test
    fun `a letter read in the number group is repaired to a digit`() {
        // "12O4" cannot be a number group, so the O is resolved to a zero.
        val result = PlateNormalizer.normalize("TN01AB12O4")

        assertThat(result.formatted).isEqualTo("TN 01 AB 1204")
    }

    @Test
    fun `a genuinely ambiguous reading is left alone for the user to settle`() {
        // "TN01ABI234" parses perfectly well as a three-letter series, TN 01 ABI 234.
        // It might equally be TN 01 AB 1234 with a misread 1. Both are real plates, and
        // choosing between them is exactly the guess DESIGN.md forbids: a plate quietly
        // turned into a DIFFERENT valid plate looks authoritative and is wrong.
        val result = PlateNormalizer.normalize("TN01ABI234")

        assertThat(result.formatted).isEqualTo("TN 01 ABI 234")
    }

    @Test
    fun `repair is positional, so a correct plate is never altered`() {
        // The dangerous case: "O" appears in the series group, where it is a letter,
        // and must not be turned into a zero just because O and 0 are confusable.
        val result = PlateNormalizer.normalize("KA01OB1234")

        assertThat(result.formatted).isEqualTo("KA 01 OB 1234")
    }

    @Test
    fun `a digit in the series group survives`() {
        val result = PlateNormalizer.normalize("TN01AB1000")

        assertThat(result.formatted).isEqualTo("TN 01 AB 1000")
    }

    // ------------------------------------------------------------ refusals

    @Test
    fun `an unrecognised state code is surfaced rather than corrected`() {
        // "XX" is not a state. The right behaviour is to show it and say so, not to
        // find the nearest real state code and quietly substitute it.
        val result = PlateNormalizer.normalize("XX01AB1234")

        assertThat(result.formatted).isEqualTo("XX 01 AB 1234")
        assertThat(result.recognised).isFalse()
        assertThat(result.reason).contains("XX")
    }

    @Test
    fun `unreadable text is returned for the user to edit, not discarded`() {
        val result = PlateNormalizer.normalize("SOME RANDOM SIGN")

        assertThat(result.recognised).isFalse()
        assertThat(result.formatted).isNotEmpty()
        assertThat(result.reason).contains("check")
    }

    @Test
    fun `empty input says so plainly`() {
        val result = PlateNormalizer.normalize("   ")

        assertThat(result.formatted).isEmpty()
        assertThat(result.recognised).isFalse()
    }

    @Test
    fun `the raw reading is always preserved`() {
        // The report has to be able to distinguish what the device read from what a
        // person accepted.
        val result = PlateNormalizer.normalize("tn-01-ab-1234")

        assertThat(result.raw).isEqualTo("tn-01-ab-1234")
    }

    // ---------------------------------------------------------- plausibility

    @Test
    fun `plausibility accepts what a user might reasonably type`() {
        listOf("TN 01 AB 1234", "tn01ab1234", "KA05J1111", "22 BH 1234 AB").forEach {
            assertWithMessage(it).that(PlateNormalizer.isPlausible(it)).isTrue()
        }
    }

    @Test
    fun `plausibility rejects things that are not plates`() {
        listOf("", "ABC", "12345678901234", "HELLO THERE").forEach {
            assertWithMessage(it).that(PlateNormalizer.isPlausible(it)).isFalse()
        }
    }
}
