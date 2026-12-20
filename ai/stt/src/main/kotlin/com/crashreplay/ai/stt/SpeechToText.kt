package com.crashreplay.ai.stt

import kotlinx.coroutines.flow.Flow

/** Progress while a recording is being transcribed. */
sealed interface TranscriptionState {
    data object Idle : TranscriptionState

    /** Audio is being captured. [partial] is what has been recognised so far. */
    data class Listening(val partial: String, val seconds: Float) : TranscriptionState

    data object Transcribing : TranscriptionState

    data class Done(val transcript: String) : TranscriptionState

    data class Failed(val reason: String) : TranscriptionState
}

/** Why speech recognition is unavailable, if it is. */
sealed interface SttAvailability {
    data object Ready : SttAvailability

    /**
     * The model file has not been placed on the device.
     *
     * DESIGN.md: models are never bundled in git and never downloaded. The app says
     * so plainly rather than silently degrading or reaching for the network.
     */
    data class ModelMissing(val expectedPath: String) : SttAvailability

    data class Unsupported(val reason: String) : SttAvailability
}

/**
 * What is installed and what has been measured, for the About / Privacy screen.
 * Measured on this phone this session; null until it has happened.
 */
data class SttStatus(
    /** "whisper.cpp", or "Test stand-in" for the fake. */
    val runtime: String,
    /** File name of the installed model, or null when none is installed. */
    val installedModel: String?,
    val modelDir: String?,
    val loadMs: Long? = null,
    /** The most recent transcription: how much audio, and how long it took. */
    val lastAudioSeconds: Float? = null,
    val lastTranscribeMs: Long? = null,
)

/**
 * Turns the rider's spoken statement into text, on the device.
 *
 * An interface with a working fake behind it so `:feature:statement`, the claim
 * pipeline and every test can run with no model present -- DESIGN.md's rule that AI
 * sits behind interfaces so the UI and tests work without models. The whisper.cpp
 * implementation is one more class behind this boundary, not a rewrite.
 */
interface SpeechToText {

    /** Whether transcription can run right now, and why not if it cannot. */
    suspend fun availability(): SttAvailability

    /** What is installed and measured so far. Never loads the model. */
    suspend fun status(): SttStatus

    /**
     * Records from the microphone until [stop] is called, emitting progress.
     *
     * Partial text is emitted as it becomes available so the rider can see they are
     * being heard -- a silent progress spinner during a statement about a crash is a
     * poor experience at a bad moment.
     */
    fun listen(): Flow<TranscriptionState>

    fun stop()

    /** Transcribes already-captured PCM audio. Used for tests and for re-runs. */
    suspend fun transcribe(pcm16: ShortArray, sampleRateHz: Int): Result<String>
}
