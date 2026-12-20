package com.crashreplay.ai.llm

/** Which accelerator the model is actually running on. */
enum class LlmAccelerator { NPU, GPU, CPU, NONE }

/** What the runtime can do right now. */
sealed interface LlmAvailability {
    data class Ready(
        val modelName: String,
        val accelerator: LlmAccelerator,
        /**
         * True when this is a stand-in, not a model.
         *
         * Callers that would otherwise present generated text as a model's work must
         * check it. A screen saying "written on this device by the language model"
         * over a canned string is precisely the kind of claim DESIGN.md #5 exists to
         * prevent, and the honest answer -- that no model is installed -- is also the
         * more interesting one, because the report is complete without one.
         */
        val isStub: Boolean = false,
    ) : LlmAvailability

    /**
     * The model has not been side-loaded.
     *
     * DESIGN.md: models are never in git and never downloaded. The app shows a clear
     * "model missing" screen rather than reaching for the network.
     */
    data class ModelMissing(val expectedPath: String) : LlmAvailability

    data class Unsupported(val reason: String) : LlmAvailability
}

/**
 * What is installed and what has been measured, for the About / Privacy screen.
 *
 * Every number is one the app actually measured on this phone this session; nothing
 * is a spec-sheet figure. Fields are null until the thing has happened -- the model
 * loads on first use, not when this is asked.
 */
data class LlmStatus(
    /** The runtime, named plainly: "LiteRT-LM", or "Test stand-in" for the fake. */
    val runtime: String,
    /**
     * Accelerators tried and given up on, with the reason, in the order tried --
     * "NPU: <error>" before a GPU that then loaded. Shown on screen, so a phone
     * nobody can attach a debugger to still says why it is not on the NPU.
     */
    val failedAttempts: List<String> = emptyList(),
    /** Display name of the installed model, or null when none is installed. */
    val installedModel: String?,
    /** Where a model is looked for, to tell a developer where to put one. */
    val modelDir: String?,
    /** The accelerator the model actually loaded on; null until it has loaded. */
    val accelerator: LlmAccelerator? = null,
    val loadMs: Long? = null,
    val lastGenerateMs: Long? = null,
)

/** One generation, with what it cost. */
data class LlmResponse(
    val text: String,
    val latencyMs: Long,
    val accelerator: LlmAccelerator,
)

/**
 * A small language model running on this device.
 *
 * Deliberately narrow. The app asks the model for exactly two things -- classify a
 * transcript into claims, and write prose from facts that have already been verified
 * -- and never for a judgement about what happened. That restriction is the project's
 * central design claim, and it is enforced by this interface being the only way in.
 *
 * Chosen runtime is LiteRT-LM; see docs/decisions.md. [FakeLocalLlm] exists so the
 * whole pipeline is testable with no model on disk.
 */
interface LocalLlm {

    suspend fun availability(): LlmAvailability

    /**
     * What is installed and measured so far. Never loads the model: [availability]
     * takes seconds and hundreds of megabytes, which a settings screen must not cost.
     */
    suspend fun status(): LlmStatus

    /**
     * Generates a completion.
     *
     * [maxTokens] is kept low by callers: thermals, not memory, are the binding
     * constraint on phone inference, so both uses are single bursty calls rather than
     * anything streaming.
     */
    suspend fun generate(
        prompt: String,
        maxTokens: Int = 512,
        temperature: Float = 0.2f,
    ): Result<LlmResponse>
}
