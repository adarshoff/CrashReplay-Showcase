package com.crashreplay.ai.stt

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Speech to text with whisper.cpp, on the phone.
 *
 * Records 16 kHz mono from the microphone until [stop] or [MAX_SECONDS], then
 * transcribes the whole statement in one pass. whisper is not a streaming model, and
 * a statement is short; transcribing once gives better text than stitching together
 * guesses made halfway through a sentence.
 *
 * Audio is held in memory only for the length of the transcription and is never
 * written to disk. The transcript is what becomes evidence -- the rider confirms it on
 * screen -- not a recording of their voice.
 *
 * The model (a ggml `.bin`) lives in the app's external files folder next to the
 * language model; see docs/models.md.
 */
class WhisperSpeechToText(
    private val context: Context,
    /** ISO code, or "auto" to detect. The claim extractor reads English. */
    private val language: String = "en",
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SpeechToText {

    private val mutex = Mutex()
    private var handle = 0L
    private var loadedFrom: String? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var loadMs: Long? = null

    /** Seconds of audio and milliseconds taken, for the last transcription. */
    @Volatile
    private var lastRun: Pair<Float, Long>? = null

    val modelDirs: List<File>
        get() = listOfNotNull(
            context.getExternalFilesDir(MODELS_DIR),
            File(context.filesDir, MODELS_DIR),
        )

    override suspend fun availability(): SttAvailability = withContext(dispatcher) {
        if (findModel() == null) {
            SttAvailability.ModelMissing(modelDirs.first().absolutePath)
        } else {
            SttAvailability.Ready
        }
    }

    override suspend fun status(): SttStatus = withContext(dispatcher) {
        SttStatus(
            runtime = "whisper.cpp",
            installedModel = findModel()?.name,
            modelDir = modelDirs.first().absolutePath,
            loadMs = loadMs,
            lastAudioSeconds = lastRun?.first,
            lastTranscribeMs = lastRun?.second,
        )
    }

    @SuppressLint("MissingPermission") // The statement screen requests it before calling.
    override fun listen(): Flow<TranscriptionState> = flow {
        stopRequested = false

        val minBuffer = AudioRecord.getMinBufferSize(
            AudioPcm.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            emit(TranscriptionState.Failed("This phone cannot record at 16 kHz."))
            return@flow
        }

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                AudioPcm.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 4,
            )
        } catch (e: SecurityException) {
            emit(TranscriptionState.Failed("Microphone permission is needed to record a statement."))
            return@flow
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            emit(TranscriptionState.Failed("The microphone could not be opened."))
            return@flow
        }

        val captured = ShortArray(AudioPcm.SAMPLE_RATE_HZ * MAX_SECONDS)
        var count = 0
        val chunk = ShortArray(AudioPcm.SAMPLE_RATE_HZ / 10)
        var lastEmit = 0L

        try {
            recorder.startRecording()
            emit(TranscriptionState.Listening(partial = "", seconds = 0f))
            while (!stopRequested && count < captured.size) {
                val read = recorder.read(chunk, 0, minOf(chunk.size, captured.size - count))
                if (read <= 0) continue
                System.arraycopy(chunk, 0, captured, count, read)
                count += read

                val now = SystemClock.elapsedRealtime()
                if (now - lastEmit >= 250) {
                    lastEmit = now
                    emit(TranscriptionState.Listening(partial = "", seconds = AudioPcm.seconds(count)))
                }
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }

        val audio = captured.copyOf(count)
        if (AudioPcm.peakLevel(audio) < SILENCE_LEVEL) {
            emit(TranscriptionState.Failed("No speech was heard. Please try again, closer to the phone."))
            return@flow
        }

        emit(TranscriptionState.Transcribing)
        transcribe(audio, AudioPcm.SAMPLE_RATE_HZ).fold(
            onSuccess = { text ->
                if (text.isBlank()) {
                    emit(TranscriptionState.Failed("Nothing was recognised. Please try again."))
                } else {
                    emit(TranscriptionState.Done(text))
                }
            },
            onFailure = { emit(TranscriptionState.Failed(it.message ?: "Transcription failed.")) },
        )
    }.flowOn(dispatcher)

    override fun stop() {
        stopRequested = true
    }

    override suspend fun transcribe(pcm16: ShortArray, sampleRateHz: Int): Result<String> =
        withContext(dispatcher) {
            mutex.withLock {
                runCatching {
                    require(sampleRateHz == AudioPcm.SAMPLE_RATE_HZ) {
                        "whisper needs 16 kHz audio, got $sampleRateHz Hz"
                    }
                    val ctx = ensureLoaded()
                    val started = SystemClock.elapsedRealtime()
                    val bytes = WhisperJni.nativeTranscribe(
                        ctx,
                        AudioPcm.toFloat(pcm16),
                        language,
                        THREADS,
                        translate = false,
                    ) ?: error("The speech model could not process the recording.")
                    val text = TranscriptCleaner.clean(String(bytes, Charsets.UTF_8))
                    lastRun = AudioPcm.seconds(pcm16.size) to
                        (SystemClock.elapsedRealtime() - started)
                    Log.i(
                        TAG,
                        "Transcribed %.1f s in %d ms: %d chars".format(
                            AudioPcm.seconds(pcm16.size),
                            SystemClock.elapsedRealtime() - started,
                            text.length,
                        ),
                    )
                    text
                }.onFailure { Log.e(TAG, "Transcription failed", it) }
            }
        }

    /** Must be called with [mutex] held. */
    private fun ensureLoaded(): Long {
        val model = findModel() ?: error("No speech model is installed.")
        if (handle != 0L && loadedFrom == model.absolutePath) return handle
        if (handle != 0L) WhisperJni.nativeFree(handle)

        val started = SystemClock.elapsedRealtime()
        handle = WhisperJni.nativeInit(model.absolutePath)
        check(handle != 0L) { "The speech model ${model.name} could not be loaded." }
        loadedFrom = model.absolutePath
        loadMs = SystemClock.elapsedRealtime() - started
        Log.i(
            TAG,
            "Loaded ${model.name} in $loadMs ms; " +
                WhisperJni.nativeSystemInfo(),
        )
        return handle
    }

    private fun findModel(): File? = modelDirs
        .flatMap { it.listFiles()?.toList().orEmpty() }
        .filter { it.isFile && it.name.startsWith("ggml-") && it.name.endsWith(".bin") }
        .minByOrNull { it.name }

    private companion object {
        const val TAG = "CR/Stt"
        const val MODELS_DIR = "models"

        /** A statement, not a deposition. Also bounds memory: 60 s is ~1.9 MB. */
        const val MAX_SECONDS = 60

        /** Four threads: the performance cores on both demo phones. */
        const val THREADS = 4

        /** Below ~1% of full scale is room noise, not a voice. */
        const val SILENCE_LEVEL = 0.01f
    }
}
