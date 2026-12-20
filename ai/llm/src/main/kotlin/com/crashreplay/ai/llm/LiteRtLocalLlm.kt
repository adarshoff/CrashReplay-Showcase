package com.crashreplay.ai.llm

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A language model running on this phone through LiteRT-LM.
 *
 * Nothing leaves the device: the model is a file in app storage, put there by the
 * developer with adb (see docs/models.md), and the runtime has no network code path
 * the app uses -- the manifest still declares no INTERNET permission.
 *
 * Loading is lazy and happens once. It takes seconds -- LiteRT-LM documents up to ten
 * on first load, longer on the NPU while it builds its compilation cache -- so the
 * first caller pays it and later callers do not. [availability] triggers it, which is
 * why the statement screen asking "is a model ready?" doubles as the warm-up.
 *
 * The accelerator reported is the one that actually loaded, never the one hoped for.
 * The submission is judged partly on NPU use from device telemetry; a screen saying
 * NPU while running on the CPU would be exactly the kind of claim this project
 * refuses to make.
 */
class LiteRtLocalLlm(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LocalLlm {

    private val mutex = Mutex()
    private var engine: Engine? = null
    @Volatile
    private var loaded: Loaded? = null
    private var failure: String? = null

    /** Accelerators given up on at the last load, with why; see [LlmStatus.failedAttempts]. */
    @Volatile
    private var failedAttempts: List<String> = emptyList()

    @Volatile
    private var lastGenerateMs: Long? = null

    private data class Loaded(val fileName: String, val accelerator: LlmAccelerator, val loadMs: Long)

    /** Where models are looked for. The first is the one adb can write to directly. */
    val modelDirs: List<File>
        get() = listOfNotNull(
            context.getExternalFilesDir(MODELS_DIR),
            File(context.filesDir, MODELS_DIR),
        )

    override suspend fun availability(): LlmAvailability = withContext(dispatcher) {
        mutex.withLock {
            if (findModels().isEmpty()) {
                return@withLock LlmAvailability.ModelMissing(modelDirs.first().absolutePath)
            }
            ensureLoaded()
            val now = loaded
            if (now != null) {
                LlmAvailability.Ready(ModelPlan.displayName(now.fileName), now.accelerator)
            } else {
                LlmAvailability.Unsupported(failure ?: "The model could not be loaded.")
            }
        }
    }

    override suspend fun status(): LlmStatus = withContext(dispatcher) {
        // No mutex: a generation can hold it for seconds, and this only reads.
        val now = loaded
        val installed = now?.fileName
            ?: findModels().map { it.name }.minOrNull()
        LlmStatus(
            runtime = "LiteRT-LM",
            failedAttempts = failedAttempts,
            installedModel = installed?.let(ModelPlan::displayName),
            modelDir = modelDirs.first().absolutePath,
            accelerator = now?.accelerator,
            loadMs = now?.loadMs,
            lastGenerateMs = lastGenerateMs,
        )
    }

    override suspend fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
    ): Result<LlmResponse> = withContext(dispatcher) {
        mutex.withLock {
            runCatching {
                ensureLoaded()
                val running = engine ?: error(failure ?: "No language model is loaded.")
                val accelerator = loaded?.accelerator ?: LlmAccelerator.NONE

                val started = SystemClock.elapsedRealtime()
                val conversation = running.createConversation(
                    ConversationConfig(
                        samplerConfig = SamplerConfig(
                            topK = TOP_K,
                            topP = TOP_P,
                            temperature = temperature.toDouble(),
                        ),
                        maxOutputToken = maxTokens,
                    ),
                )
                val text = conversation.use { c ->
                    c.sendMessage(prompt).contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString("") { it.text }
                }
                val latency = SystemClock.elapsedRealtime() - started

                Log.i(TAG, "Generated ${text.length} chars in ${latency}ms on $accelerator")
                lastGenerateMs = latency
                // Verbose only: the reply can quote the rider's statement.
                Log.v(TAG, "Reply: $text")
                LlmResponse(text = text, latencyMs = latency, accelerator = accelerator)
            }.onFailure { Log.e(TAG, "Generation failed", it) }
        }
    }

    /** Must be called with [mutex] held. */
    private fun ensureLoaded() {
        if (engine != null) return

        val files = findModels()
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null
        val attempts = ModelPlan.attempts(files.map { it.name }, soc)
        Log.i(TAG, "SoC=$soc; will try ${attempts.map { "${it.fileName}@${it.accelerator}" }}")

        val reasons = mutableListOf<String>()
        for (attempt in attempts) {
            val file = files.first { it.name == attempt.fileName }
            val started = SystemClock.elapsedRealtime()
            val candidate = runCatching {
                Engine(
                    EngineConfig(
                        modelPath = file.absolutePath,
                        backend = backendFor(attempt.accelerator),
                        // Compiled kernels and the NPU's AOT cache persist here, so only
                        // the very first load pays for them.
                        cacheDir = context.cacheDir.absolutePath,
                    ),
                ).also { it.initialize() }
            }
            val elapsed = SystemClock.elapsedRealtime() - started

            candidate.onSuccess {
                engine = it
                loaded = Loaded(attempt.fileName, attempt.accelerator, elapsed)
                failure = null
                failedAttempts = reasons.toList()
                Log.i(TAG, "Loaded ${attempt.fileName} on ${attempt.accelerator} in ${elapsed}ms")
                return
            }.onFailure {
                // Expected on devices without the accelerator: the next attempt is the
                // fallback. Kept, so "why is it on the CPU" has an answer.
                reasons += "${attempt.accelerator}: ${it.message ?: it.javaClass.simpleName}"
                Log.w(TAG, "Could not load ${attempt.fileName} on ${attempt.accelerator}", it)
            }
        }
        failedAttempts = reasons.toList()
        failure = if (attempts.isEmpty()) {
            "No model on this device matches its chip, and there is no general model."
        } else {
            "The model could not be started: ${reasons.joinToString("; ")}"
        }
    }

    private fun backendFor(accelerator: LlmAccelerator): Backend = when (accelerator) {
        LlmAccelerator.NPU -> Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)
        LlmAccelerator.GPU -> Backend.GPU()
        else -> Backend.CPU()
    }

    private fun findModels(): List<File> = modelDirs
        .flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
        .filter { it.isFile && it.name.endsWith(ModelPlan.EXTENSION, ignoreCase = true) }
        .distinctBy { it.name }

    private companion object {
        const val TAG = "CR/Llm"
        const val MODELS_DIR = "models"

        // Low-temperature sampling with a modest top-k: the two jobs are classifying a
        // transcript into a fixed enum and rephrasing checked sentences, and neither
        // benefits from creativity.
        const val TOP_K = 40
        const val TOP_P = 0.95
    }
}
