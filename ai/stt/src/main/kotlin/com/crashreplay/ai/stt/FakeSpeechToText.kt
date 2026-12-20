package com.crashreplay.ai.stt

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A scripted [SpeechToText] for tests, previews and demos without a model.
 *
 * Emits the transcript word by word so the UI's partial-text path is genuinely
 * exercised rather than jumping straight to a finished string -- a fake that skips the
 * intermediate states would let a broken live view pass every test.
 */
class FakeSpeechToText(
    private val transcript: String = DEFAULT_TRANSCRIPT,
    private val availability: SttAvailability = SttAvailability.Ready,
    private val wordDelayMs: Long = 120,
    private val failWith: String? = null,
) : SpeechToText {

    @Volatile
    private var stopped = false

    override suspend fun availability(): SttAvailability = availability

    override suspend fun status(): SttStatus = SttStatus(
        runtime = "Test stand-in",
        installedModel = "fake".takeIf { availability == SttAvailability.Ready },
        modelDir = null,
    )

    override fun listen(): Flow<TranscriptionState> = flow {
        stopped = false
        failWith?.let {
            emit(TranscriptionState.Failed(it))
            return@flow
        }

        val words = transcript.split(" ")
        val spoken = StringBuilder()

        for ((i, word) in words.withIndex()) {
            if (stopped) break
            if (spoken.isNotEmpty()) spoken.append(' ')
            spoken.append(word)
            emit(
                TranscriptionState.Listening(
                    partial = spoken.toString(),
                    seconds = (i + 1) * wordDelayMs / 1000f,
                ),
            )
            delay(wordDelayMs)
        }

        emit(TranscriptionState.Transcribing)
        delay(wordDelayMs)
        emit(TranscriptionState.Done(spoken.toString()))
    }

    override fun stop() {
        stopped = true
    }

    override suspend fun transcribe(pcm16: ShortArray, sampleRateHz: Int): Result<String> =
        failWith?.let { Result.failure(IllegalStateException(it)) } ?: Result.success(transcript)

    companion object {
        /** The line the demo script uses. */
        const val DEFAULT_TRANSCRIPT =
            "I was going about thirty, I braked before it hit me, and it came from the left"
    }
}
