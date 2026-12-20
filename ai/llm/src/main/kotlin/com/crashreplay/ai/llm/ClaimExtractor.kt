package com.crashreplay.ai.llm

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimType

/** What extraction produced, and how it went. */
data class ExtractionResult(
    val claims: List<Claim>,
    /** Model calls made, across every part of the statement. */
    val attempts: Int,
    val latencyMs: Long,
    val accelerator: LlmAccelerator,
    /** Set when the model never returned usable JSON for some part. */
    val warning: String? = null,
)

/**
 * Turns a spoken statement into claims from the fixed enum.
 *
 * The model is given the **rider's words and nothing else** -- no sensor data, no
 * timeline, no hint about what happened. That is deliberate and is the reason the
 * project can claim its AI is honest: a model that could see the sensor record might
 * produce claims that agree with it, and the verification would then be circular. Its
 * only job is classifying what the rider *said*.
 *
 * The statement is cut into clauses by [StatementParts] and each clause is labelled
 * in its own call. On the device, Gemma 3 1B writes one claim per reply however it is
 * asked for more: four prompt layouts, all tried on "I was going about 30, I braked
 * before it hit me, and it came from the left", each came back with a single claim.
 * Asking it one small question per clause plays to what it does well. It also makes
 * every quote exact: the quote is the clause itself, set here, never text the model
 * wrote.
 *
 * Output must be strict JSON against a closed enum, so the answer is checkable. When
 * it is not, the contract is: retry once, then give up on that clause and mark it
 * OTHER -- which the verifier reports as UNKNOWN -- rather than guessing at intent.
 */
class ClaimExtractor(private val llm: LocalLlm) {

    suspend fun extract(transcript: String): ExtractionResult {
        val parts = StatementParts.split(transcript)
        if (parts.isEmpty()) {
            return ExtractionResult(emptyList(), 0, 0, LlmAccelerator.NONE)
        }

        val claims = mutableListOf<Claim>()
        val failures = mutableListOf<String>()
        var calls = 0
        var totalLatency = 0L
        var accelerator = LlmAccelerator.NONE

        for (part in parts) {
            var lastProblem: String? = null
            var labelled: List<Claim>? = null

            // One retry, as DESIGN.md specifies. The second attempt says what was
            // wrong with the first, which is far more effective than asking again.
            for (attempt in 1..MAX_ATTEMPTS) {
                val prompt = if (attempt == 1) {
                    buildPrompt(part)
                } else {
                    buildRetryPrompt(part, lastProblem.orEmpty())
                }

                calls++
                val generated = llm.generate(prompt, maxTokens = 120, temperature = 0.1f)
                val response = generated.getOrNull()
                if (response == null) {
                    lastProblem = generated.exceptionOrNull()?.message
                        ?: "the model did not respond"
                    continue
                }

                totalLatency += response.latencyMs
                accelerator = response.accelerator

                when (val parsed = ClaimJson.parse(response.text)) {
                    is ClaimJson.Parsed -> {
                        labelled = parsed.claims
                        break
                    }

                    is ClaimJson.Invalid -> lastProblem = parsed.reason
                }
            }

            if (labelled == null) {
                // Never guess. An unlabelled clause is kept as OTHER, visible to the
                // user and never checked, rather than silently dropped.
                claims += Claim(ClaimType.OTHER, quote = part)
                failures += "\"$part\" ($lastProblem)"
            } else {
                // The quote is always the clause, never the model's copy of it: a
                // small model paraphrases, and a claim is shown as the rider's words.
                // A clause that makes two claims keeps both; a type repeated within
                // one clause is kept once.
                // Then each label must be backed by the words themselves: see ClaimWording.
                labelled
                    .map { ClaimWording.check(it.copy(quote = part), part) }
                    .distinctBy { it.type }
                    .forEach { claims += it }
            }
        }

        return ExtractionResult(
            claims = claims,
            attempts = calls,
            latencyMs = totalLatency,
            accelerator = accelerator,
            warning = failures.takeIf { it.isNotEmpty() }?.let {
                "Part of the statement could not be broken into checkable claims: " +
                    it.joinToString("; ") +
                    ". It is recorded but not checked against the sensor data."
            },
        )
    }

    /**
     * The prompt for one clause.
     *
     * Short worked examples rather than long rules: a 1B model copies a pattern far
     * more reliably than it follows an instruction. The examples are generic clauses,
     * not ones from any test statement, and include a blame clause going to OTHER,
     * which the verifier never checks.
     *
     * The side-impact / swerve pair is there because without it Gemma 3 1B labelled
     * "it came from the left" SWERVED_LEFT: "left" was the only word it keyed on.
     */
    fun buildPrompt(part: String): String = """
You label one part of a statement made by someone after a road incident.

Return ONLY a JSON object. No explanation, no markdown, no code fences.

Allowed values for "type", and nothing else:
${ClaimType.entries.joinToString("\n") { "- $it" }}

Rules:
- BRAKED_BEFORE_IMPACT: they say they braked, slowed or stopped before being hit.
- WAS_STATIONARY: they say they were stopped or not moving.
- SPEED_BELOW_X: they state a speed. Put the number in speedKmh, in km/h.
- SWERVED_LEFT / SWERVED_RIGHT: they say they turned or swerved that way.
- HIT_FROM_FRONT / HIT_FROM_REAR / HIT_FROM_SIDE: where they say contact came from. "From the left" or "from the right" is HIT_FROM_SIDE.
- OTHER: anything else, including anything about the other party.
- Do not infer anything they did not say. Do not judge whether they are right.

Examples:
Part: "I had stopped at the signal"
{"claims":[{"type":"WAS_STATIONARY","speedKmh":null}]}
Part: "a bus hit me from behind"
{"claims":[{"type":"HIT_FROM_REAR","speedKmh":null}]}
Part: "I was doing maybe 25"
{"claims":[{"type":"SPEED_BELOW_X","speedKmh":25}]}
Part: "a scooter came at me from the right"
{"claims":[{"type":"HIT_FROM_SIDE","speedKmh":null}]}
Part: "I swerved to the left"
{"claims":[{"type":"SWERVED_LEFT","speedKmh":null}]}
Part: "I slammed the brakes"
{"claims":[{"type":"BRAKED_BEFORE_IMPACT","speedKmh":null}]}
Part: "I could not brake in time"
{"claims":[{"type":"OTHER","speedKmh":null}]}
Part: "it was his fault"
{"claims":[{"type":"OTHER","speedKmh":null}]}

Part: "$part"
""".trim()

    // Concatenated, not trimIndent(): the flush-left prompt spliced into an indented
    // template would leave the header lines indented.
    private fun buildRetryPrompt(part: String, problem: String): String =
        "Your previous reply could not be parsed: $problem\n\n" +
            "Reply with ONLY the JSON object, starting with { and ending with }.\n" +
            "No code fences, no commentary.\n\n" +
            buildPrompt(part)

    private companion object {
        const val MAX_ATTEMPTS = 2
    }
}
