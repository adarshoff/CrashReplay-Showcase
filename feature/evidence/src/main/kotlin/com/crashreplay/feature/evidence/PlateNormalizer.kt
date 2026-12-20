package com.crashreplay.feature.evidence

/** A plate reading, with how much of it the normaliser could make sense of. */
data class PlateCandidate(
    /** Formatted for display, e.g. "TN 01 AB 1234". */
    val formatted: String,
    /** Exactly what OCR produced, before any cleaning. */
    val raw: String,
    /** True when the text matches a known Indian plate layout. */
    val recognised: Boolean,
    val reason: String,
)

/**
 * Turns raw OCR text into an Indian number plate, without ever deciding it is right.
 *
 * DESIGN.md is explicit that a plate is never auto-trusted: this produces a
 * *suggestion* that a person confirms or edits. The normaliser therefore errs towards
 * showing what it read rather than towards forcing a match -- a plate silently
 * "corrected" into a different valid plate would be far worse than one the user has
 * to retype, because it would look authoritative and be wrong.
 *
 * Formats handled:
 *  - Standard:   `TN 01 AB 1234`  (state, district, series, number)
 *  - Short series: `DL 3C 1234`, `KA 05 J 1111`
 *  - Bharat:     `22 BH 1234 AB`
 */
object PlateNormalizer {

    /** Valid state and union territory codes. */
    private val STATE_CODES = setOf(
        "AN", "AP", "AR", "AS", "BR", "CG", "CH", "DD", "DL", "DN", "GA", "GJ", "HP",
        "HR", "JH", "JK", "KA", "KL", "LA", "LD", "MH", "ML", "MN", "MP", "MZ", "NL",
        "OD", "OR", "PB", "PY", "RJ", "SK", "TN", "TR", "TS", "UK", "UA", "UP", "WB",
    )

    /** TN 01 AB 1234 -- series may be 1 to 3 letters, number 1 to 4 digits. */
    private val STANDARD = Regex("^([A-Z]{2})(\\d{1,2})([A-Z]{1,3})(\\d{1,4})$")

    /** 22 BH 1234 AB -- the newer nationwide series. */
    private val BHARAT = Regex("^(\\d{2})(BH)(\\d{4})([A-Z]{1,2})$")

    /**
     * Characters OCR routinely confuses, and which way to resolve them.
     *
     * Applied **positionally**, never globally: an Indian plate alternates letter and
     * digit groups, so a `0` in the series group is almost certainly `O`, while an `O`
     * in the number group is almost certainly `0`. Substituting globally would corrupt
     * plates that were read correctly.
     */
    private val TO_DIGIT = mapOf('O' to '0', 'Q' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8', 'Z' to '2')
    private val TO_LETTER = mapOf('0' to 'O', '1' to 'I', '5' to 'S', '8' to 'B', '2' to 'Z')

    fun normalize(raw: String): PlateCandidate {
        val cleaned = raw.uppercase()
            .replace(Regex("[^A-Z0-9]"), "")

        if (cleaned.isEmpty()) {
            return PlateCandidate("", raw, false, "No plate characters were found.")
        }

        bharat(cleaned, raw)?.let { return it }
        standard(cleaned, raw)?.let { return it }

        // Nothing matched. Show the cleaned text so the user edits rather than retypes.
        return PlateCandidate(
            formatted = cleaned,
            raw = raw,
            recognised = false,
            reason = "Did not match a known Indian plate format. Please check it.",
        )
    }

    private fun standard(cleaned: String, raw: String): PlateCandidate? {
        val fixed = repairStandard(cleaned) ?: return null
        val m = STANDARD.matchEntire(fixed) ?: return null
        val (state, district, series, number) = m.destructured

        val knownState = state in STATE_CODES
        return PlateCandidate(
            formatted = "$state $district $series $number",
            raw = raw,
            recognised = knownState,
            reason = if (knownState) {
                "Matches the standard Indian format."
            } else {
                "\"$state\" is not a state code we recognise. Please check it."
            },
        )
    }

    private fun bharat(cleaned: String, raw: String): PlateCandidate? {
        val m = BHARAT.matchEntire(cleaned) ?: return null
        val (year, _, number, series) = m.destructured
        return PlateCandidate(
            formatted = "$year BH $number $series",
            raw = raw,
            recognised = true,
            reason = "Matches the Bharat (BH) series format.",
        )
    }

    /**
     * Positional repair of confusable characters.
     *
     * Only applied where the overall length already looks like a plate, and only in
     * the direction the position demands. Returns null rather than guessing when the
     * shape is not recognisable at all.
     */
    private fun repairStandard(cleaned: String): String? {
        if (cleaned.length !in 6..11) return null
        if (STANDARD.matches(cleaned)) return cleaned

        val chars = cleaned.toCharArray()

        // First two are always the state code: letters.
        for (i in 0..1) {
            if (i < chars.size) chars[i] = TO_LETTER[chars[i]] ?: chars[i]
        }
        // Last up-to-four are the number: digits.
        val tail = maxOf(chars.size - 4, 2)
        for (i in tail until chars.size) {
            chars[i] = TO_DIGIT[chars[i]] ?: chars[i]
        }

        val repaired = String(chars)
        return if (STANDARD.matches(repaired)) repaired else null
    }

    /** Whether a user-edited string is an acceptable plate to save. */
    fun isPlausible(text: String): Boolean {
        val cleaned = text.uppercase().replace(Regex("[^A-Z0-9]"), "")
        return cleaned.length in 6..11 &&
            (STANDARD.matches(cleaned) || BHARAT.matches(cleaned))
    }
}
