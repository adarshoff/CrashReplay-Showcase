package com.crashreplay.feature.report

/** A phrase that would make the report assign blame, and where it appeared. */
data class FaultPhrase(val word: String, val context: String)

/**
 * Rejects prose that assigns blame.
 *
 * DESIGN.md constraint #2: the app never states or implies who is at fault. This is
 * the last gate before text reaches a PDF that someone may hand to a police officer
 * or an insurer, and it is checked rather than trusted -- a language model asked
 * nicely to stay neutral will usually comply, and "usually" is not a guarantee you can
 * put in front of a court.
 *
 * The list is deliberately broader than DESIGN.md's five words. "At fault" is obvious;
 * "failed to", "should have" and "erratic" assign blame just as effectively while
 * looking like description.
 */
object FaultLanguage {

    /**
     * Words and phrases that assign or imply blame.
     *
     * Matched on word boundaries so ordinary prose survives: "the vehicle **caused**
     * a spray of gravel" is blame, but "be**cause**" is not, and a naive substring
     * search would reject the second.
     */
    private val FORBIDDEN = listOf(
        // DESIGN.md's explicit list
        "fault", "faulty", "at fault", "caused", "causing", "cause of",
        "guilty", "guilt", "blame", "blamed", "blameworthy", "responsible",
        "responsibility", "liable", "liability",
        // Blame dressed up as description
        "negligent", "negligence", "reckless", "recklessly", "careless", "carelessly",
        "failed to", "should have", "ought to have", "at fault for",
        "erratic", "erratically", "dangerous driving", "rash",
        "victim", "offender", "perpetrator", "wrongdoing",
        // Verdicts
        "proves", "proven", "conclusive", "conclusively", "establishes that",
        "clearly shows", "demonstrates that",
    )

    private val PATTERNS = FORBIDDEN.map { phrase ->
        phrase to Regex("\\b${Regex.escape(phrase)}\\b", RegexOption.IGNORE_CASE)
    }

    /** Every forbidden phrase found, with surrounding words for the retry prompt. */
    fun scan(text: String): List<FaultPhrase> = PATTERNS.mapNotNull { (phrase, regex) ->
        regex.find(text)?.let { match ->
            FaultPhrase(phrase, context(text, match.range.first, match.range.last))
        }
    }

    fun isClean(text: String): Boolean = scan(text).isEmpty()

    private fun context(text: String, from: Int, to: Int): String {
        val start = (from - 40).coerceAtLeast(0)
        val end = (to + 40).coerceAtMost(text.length)
        return buildString {
            if (start > 0) append("…")
            append(text.substring(start, end).replace('\n', ' ').trim())
            if (end < text.length) append("…")
        }
    }
}
