package com.crashreplay.ai.llm

/**
 * A scripted [LocalLlm] for tests and for running the app with no model present.
 *
 * [responses] are returned in order, so a test can script a malformed first reply and
 * a valid second one and actually exercise the retry path -- which is the part of
 * claim extraction most likely to be wrong, and the part a happy-path fake would never
 * touch.
 */
class FakeLocalLlm(
    private val responses: List<String> = emptyList(),
    private val availability: LlmAvailability = LlmAvailability.Ready(
        modelName = "fake-model",
        accelerator = LlmAccelerator.CPU,
    ),
    private val latencyMs: Long = 40,
    private val failWith: String? = null,
) : LocalLlm {

    /** Every prompt this was asked, so tests can assert on what was sent. */
    val prompts = mutableListOf<String>()

    private var index = 0

    override suspend fun availability(): LlmAvailability = availability

    override suspend fun status(): LlmStatus = LlmStatus(
        runtime = "Test stand-in",
        installedModel = (availability as? LlmAvailability.Ready)?.modelName,
        modelDir = null,
        accelerator = (availability as? LlmAvailability.Ready)?.accelerator,
        lastGenerateMs = latencyMs.takeIf { prompts.isNotEmpty() },
    )

    override suspend fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
    ): Result<LlmResponse> {
        prompts += prompt
        failWith?.let { return Result.failure(IllegalStateException(it)) }

        val text = responses.getOrNull(index) ?: responses.lastOrNull() ?: ""
        index++

        return Result.success(
            LlmResponse(
                text = text,
                latencyMs = latencyMs,
                accelerator = (availability as? LlmAvailability.Ready)?.accelerator
                    ?: LlmAccelerator.NONE,
            ),
        )
    }
}
