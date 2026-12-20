package com.crashreplay.ai.llm

/**
 * Splits a statement into clauses before the model sees it.
 *
 * On the device, Gemma 3 1B reliably labels *one* clause and then stops: given "I was
 * going about 30, I braked before it hit me, and it came from the left" it returned
 * the speed claim, valid JSON, and nothing else -- however the prompt asked for every
 * claim. Numbering the clauses turns "find all the claims" (which a 1B model does
 * badly) into "label each of these lines" (which it does well).
 *
 * This is plain text handling, not judgement: it cuts at punctuation and a few
 * joining words, and every part is an exact substring of what the rider said, so the
 * quotes the model copies back are the rider's own words.
 */
object StatementParts {

    /** Most statements have two to four clauses; more is a ramble the list won't fix. */
    const val MAX_PARTS = 8

    /** A fragment shorter than this ("about 30", "then") is joined to the previous part. */
    private const val MIN_WORDS = 3

    private const val JOINERS = "and|but|then|when|so|because|after|while"

    /** Punctuation (plus any joining word right after it), or a joining word alone. */
    private val boundary = Regex(
        """[.,;!?]+\s*(?:(?:$JOINERS)\s+)?|\s+(?:$JOINERS)\s+""",
        RegexOption.IGNORE_CASE,
    )

    fun split(statement: String): List<String> {
        val text = statement.trim()
        if (text.isEmpty()) return emptyList()

        // Spans between boundaries, as index ranges into the original text.
        val spans = mutableListOf<IntRange>()
        var start = 0
        boundary.findAll(text).forEach { match ->
            if (match.range.first > start) spans += start until match.range.first
            start = match.range.last + 1
        }
        if (start < text.length) spans += start until text.length

        val merged = mutableListOf<IntRange>()
        spans.forEach { span ->
            val words = text.substring(span).trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            val previous = merged.lastOrNull()
            merged += if (words < MIN_WORDS && previous != null) {
                merged.removeAt(merged.lastIndex)
                previous.first..span.last
            } else {
                span
            }
        }
        // A short *first* fragment ("Look, ...") is joined forward instead.
        if (merged.size > 1) {
            val first = merged.first()
            if (text.substring(first).trim().split(Regex("\\s+")).size < MIN_WORDS) {
                merged[1] = first.first..merged[1].last
                merged.removeAt(0)
            }
        }

        val parts = merged.map { text.substring(it).trim() }.filter { it.isNotEmpty() }
        if (parts.size <= MAX_PARTS) return parts
        // Too many: keep the first ones and put everything after into the last part.
        return parts.take(MAX_PARTS - 1) +
            text.substring(merged[MAX_PARTS - 1].first).trim()
    }
}
