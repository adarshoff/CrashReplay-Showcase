package com.crashreplay.ai.llm

/** One way to try loading a model: which file, on which accelerator. */
data class LoadAttempt(val fileName: String, val accelerator: LlmAccelerator)

/**
 * Decides which model files to try, on which accelerators, in which order.
 *
 * Pure so it can be tested without a phone -- this is where "does it say NPU when it
 * is on the NPU" is actually decided, and that claim is judged from device telemetry.
 *
 * The rules:
 *  - An NPU model is compiled for **one exact chip** (`..._sm8850.litertlm` runs on a
 *    Snapdragon 8 Elite Gen 5 and nothing else). It is tried only when its name
 *    carries this phone's SoC model, and only on the NPU.
 *  - A general model is tried on the GPU, then the CPU.
 *  - NPU first when possible, because it is faster and uses less power -- and on the
 *    phone the demo runs on, it is the point.
 *
 * Nothing here claims an accelerator. The runtime reports the one that actually
 * loaded; this only says what to try.
 */
object ModelPlan {

    const val EXTENSION = ".litertlm"

    /** Chip identifiers that appear in NPU model file names. */
    private val SOC_PATTERN = Regex("(sm\\d{4}|mt\\d{4}|google_tensor_g\\d)", RegexOption.IGNORE_CASE)

    fun attempts(fileNames: List<String>, socModel: String?): List<LoadAttempt> {
        val models = fileNames.filter { it.endsWith(EXTENSION, ignoreCase = true) }.sorted()
        val soc = socModel?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        val forThisChip = models.filter { name ->
            val tagged = SOC_PATTERN.find(name)?.value?.lowercase()
            tagged != null && soc != null && tagged == soc
        }
        val general = models.filter { SOC_PATTERN.find(it) == null }

        return buildList {
            forThisChip.forEach { add(LoadAttempt(it, LlmAccelerator.NPU)) }
            general.forEach { add(LoadAttempt(it, LlmAccelerator.GPU)) }
            general.forEach { add(LoadAttempt(it, LlmAccelerator.CPU)) }
        }
    }

    /** A readable model name from its file, e.g. "Gemma3-1B-IT q4 sm8850". */
    fun displayName(fileName: String): String =
        fileName.removeSuffix(EXTENSION).replace('_', ' ').trim()
}
