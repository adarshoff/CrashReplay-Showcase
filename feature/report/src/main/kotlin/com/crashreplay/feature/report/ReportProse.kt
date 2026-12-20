package com.crashreplay.feature.report

import com.crashreplay.ai.llm.LlmAccelerator
import com.crashreplay.ai.llm.LlmAvailability
import com.crashreplay.ai.llm.LocalLlm
import kotlin.math.abs
import kotlin.math.max

/** The outcome of asking the model for a summary paragraph. */
data class ProseResult(
    /** Null when the templated summary should be used instead. */
    val text: String?,
    val source: ProseSource,
    val attempts: Int,
    /** Blame words that were caught and rejected, across all attempts. */
    val rejectedPhrases: List<FaultPhrase> = emptyList(),
    /** Numbers the model produced that are not in the verified facts. */
    val rejectedNumbers: List<String> = emptyList(),
    val latencyMs: Long = 0,
    val accelerator: LlmAccelerator? = null,
    /** Shown on screen when the model's output was not used, saying why. */
    val note: String? = null,
)

/**
 * Asks the on-device model to write the English summary, and refuses to trust it.
 *
 * Two checks stand between the model and the page, and both are deterministic Kotlin:
 *
 *  1. **[FaultLanguage]** -- the paragraph must not assign blame. DESIGN.md #2.
 *  2. **Numbers must already be in the facts.** Every numeric token in the output is
 *     matched against the verified sentences it was given. A model that writes 'at
 *     around 50 km/h' when the data says 42 has invented evidence, and no amount of
 *     careful prompting makes that impossible -- so it is checked rather than hoped
 *     for. This is the check that makes 'the LLM never judges numbers' true rather
 *     than aspirational.
 *
 * On failure it regenerates, naming the exact problem, up to [maxAttempts]. If it
 * still fails, the templated summary is used and the screen says so. The report is
 * never blocked on the model: prose is presentation, and every fact survives without it.
 */
class ReportProse(
    private val llm: LocalLlm,
    private val maxAttempts: Int = 3,
) {

    suspend fun write(facts: ReportFacts): ProseResult {
        // The statement counts are left out of what the model sees and appended
        // verbatim to what it writes, so they are always exact.
        val verified = ReportNarrative.summarySentences(facts, EnglishPhrases, includeClaims = false)
        val counts = ReportNarrative.claimsSentence(facts, EnglishPhrases)
        if (verified.isEmpty()) return fallback("There were no verified facts to summarise.", 0)

        when (val availability = llm.availability()) {
            !is LlmAvailability.Ready ->
                return fallback("No language model is loaded on this device.", 0)

            // A stub can answer a classification prompt usefully -- there are only
            // nine claim types -- but prose from a stand-in would be presented as the
            // model's work, which is a claim the app is not entitled to make.
            else -> if (availability.isStub) {
                return fallback(
                    "No language model is installed, so the report uses its standard " +
                        "neutral wording. Every fact below is unchanged either way.",
                    0,
                )
            }
        }

        val allPhrases = mutableListOf<FaultPhrase>()
        val allNumbers = mutableListOf<String>()
        var totalLatency = 0L
        var accelerator: LlmAccelerator? = null
        var complaint: String? = null
        var weakened = false

        repeat(maxAttempts) { attempt ->
            val response = llm.generate(
                prompt = buildPrompt(verified, complaint),
                maxTokens = 220,
                temperature = 0.2f,
            ).getOrElse {
                return fallback(
                    "The language model could not be run: ${it.message}",
                    attempt + 1,
                    allPhrases,
                    allNumbers,
                    totalLatency,
                    accelerator,
                )
            }

            totalLatency += response.latencyMs
            accelerator = response.accelerator

            val text = clean(response.text)
            val phrases = FaultLanguage.scan(text)
            val numbers = unsupportedNumbers(text, verified)
            val dropped = missingNumbers(text, verified)
            val hype = embellishments(text)

            when {
                text.isBlank() -> complaint = "The previous reply was empty."

                phrases.isNotEmpty() -> {
                    allPhrases += phrases
                    complaint = "The previous reply used these words, which assign blame " +
                        "and are not allowed: ${phrases.joinToString(", ") { it.word }}. " +
                        "Rewrite it describing only what the sensors recorded."
                }

                numbers.isNotEmpty() -> {
                    allNumbers += numbers
                    complaint = "The previous reply contained these numbers, which are " +
                        "not in the facts given: ${numbers.joinToString(", ")}. " +
                        "Use only the numbers written in the facts, exactly as written."
                }

                // Measured on the iQOO 15: for a ride with no crash, the model wrote
                // "braking was recorded at an extremely high speed ... at an astonishing
                // speed" -- every figure gone, adjectives in their place. A record that
                // loses its numbers says less than the template does.
                dropped.isNotEmpty() -> {
                    weakened = true
                    complaint = "The previous reply left out these numbers from the facts: " +
                        "${dropped.joinToString(", ")}. Keep every number exactly as written."
                }

                hype.isNotEmpty() -> {
                    weakened = true
                    complaint = "The previous reply used these words, which are not neutral: " +
                        "${hype.joinToString(", ")}. Use plain, factual wording only."
                }

                else -> return ProseResult(
                    text = listOfNotNull(text, counts).joinToString(" "),
                    source = ProseSource.MODEL,
                    attempts = attempt + 1,
                    rejectedPhrases = allPhrases,
                    rejectedNumbers = allNumbers,
                    latencyMs = totalLatency,
                    accelerator = accelerator,
                )
            }
        }

        return fallback(
            when {
                allPhrases.isNotEmpty() ->
                    "The model kept using wording that assigns blame, so the report " +
                        "uses the standard neutral wording instead."

                allNumbers.isNotEmpty() ->
                    "The model used figures that are not in the sensor record, so the " +
                        "report uses the standard neutral wording instead."

                weakened ->
                    "The model left out recorded figures or used non-neutral wording, so " +
                        "the report uses the standard neutral wording instead."

                else -> "The model did not produce usable text."
            },
            maxAttempts,
            allPhrases,
            allNumbers,
            totalLatency,
            accelerator,
        )
    }

    /**
     * The whole prompt.
     *
     * Note what is *not* here: the trace, the raw sensor values, the detector output,
     * or any question about what happened. The model is given finished English
     * sentences and asked to join them up. There is nothing for it to conclude.
     */
    internal fun buildPrompt(verified: List<String>, complaint: String?): String = buildString {
        appendLine("You are writing one short paragraph for an accident record.")
        appendLine()
        appendLine("FACTS (these are the only facts that exist; do not add any):")
        verified.forEach { appendLine("- $it") }
        appendLine()
        appendLine("RULES:")
        appendLine("1. Write 2 to 4 sentences of plain English. No headings, no bullet points.")
        appendLine("2. Use only the facts above. Do not add a number that is not written above.")
        appendLine("3. Never say or suggest who is at fault, who caused it, or who was to blame.")
        appendLine("4. Describe only what was recorded. Say 'the data shows' or")
        appendLine("   'consistent with'. Do not draw a conclusion about the collision.")
        appendLine("5. Do not address anyone as 'you'.")
        appendLine()
        if (complaint != null) {
            appendLine("YOUR PREVIOUS ATTEMPT WAS REJECTED.")
            appendLine(complaint)
            appendLine()
        }
        append("Paragraph:")
    }

    private fun fallback(
        note: String,
        attempts: Int,
        phrases: List<FaultPhrase> = emptyList(),
        numbers: List<String> = emptyList(),
        latencyMs: Long = 0,
        accelerator: LlmAccelerator? = null,
    ) = ProseResult(
        text = null,
        source = ProseSource.TEMPLATE,
        attempts = attempts,
        rejectedPhrases = phrases,
        rejectedNumbers = numbers,
        latencyMs = latencyMs,
        accelerator = accelerator,
        note = note,
    )

    private fun clean(raw: String): String = raw
        .trim()
        .removePrefix("Paragraph:")
        .trim()
        .removeSurrounding("\"")
        .replace(Regex("\\s*\\n\\s*"), " ")
        .trim()

    /**
     * Numeric tokens in [text] that no fact supports.
     *
     * Matched by value, not by string, so a model that writes "8 g" where the facts
     * say "8.0 g" is not punished for tidying -- but one that writes "50" where the
     * facts say "42" is.
     */
    internal fun unsupportedNumbers(text: String, verified: List<String>): List<String> {
        val allowed = verified.flatMap { line ->
            NUMBER.findAll(line).mapNotNull { it.value.toDoubleOrNull() }.toList()
        }

        return NUMBER.findAll(text)
            .mapNotNull { match -> match.value.toDoubleOrNull()?.let { match.value to it } }
            .filterNot { (_, value) ->
                allowed.any { abs(it - value) <= max(0.05, abs(it) * 0.005) }
            }
            .map { it.first }
            .distinct()
            .toList()
    }

    /**
     * The facts' numbers, when the text keeps none of them. A paragraph may summarise
     * and skip figures; one that keeps no figure at all (the iQOO run) has stopped
     * being a record. Dramatising words are caught separately, by [embellishments].
     */
    internal fun missingNumbers(text: String, verified: List<String>): List<String> {
        val written = NUMBER.findAll(text).mapNotNull { it.value.toDoubleOrNull() }.toList()
        val facts = verified.flatMap { line -> NUMBER.findAll(line).map { it.value }.toList() }.distinct()
        val missing = facts.filter { value ->
            val v = value.toDouble()
            written.none { abs(it - v) <= max(0.05, abs(v) * 0.005) }
        }
        return if (facts.isNotEmpty() && missing.size == facts.size) missing else emptyList()
    }

    /** Words that dramatise a measurement instead of stating it. */
    internal fun embellishments(text: String): List<String> {
        val lower = text.lowercase()
        return EMBELLISHMENTS.filter { Regex("\\b" + it + "\\b").containsMatchIn(lower) }
    }

    private companion object {
        val EMBELLISHMENTS = listOf(
            "extremely", "impressive", "impressively", "astonishing", "incredible",
            "incredibly", "remarkable", "shocking", "alarming", "alarmingly", "dangerous",
            "dangerously", "reckless", "recklessly", "excessive", "aggressive", "violent",
            "violently", "terrible", "horrific", "massive", "huge", "very high", "very fast",
        )
        val NUMBER = Regex("-?\\d+(?:\\.\\d+)?")
    }
}
