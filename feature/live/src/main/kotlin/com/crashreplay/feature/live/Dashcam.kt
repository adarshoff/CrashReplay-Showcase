package com.crashreplay.feature.live

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.crashreplay.core.storage.VideoClipStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * The phone's rear camera as a dashcam, recording beside the sensors.
 *
 * Works like the sensor ring buffer: video is recorded in [SEGMENT_MS] chunks into
 * the app's cache, and only the last few are kept. Nothing is stored unless a crash
 * is saved; then the chunks that overlap the incident window are encrypted into the
 * incident with [VideoClipStore], and the replay plays them in sync with the 3D view.
 *
 * Sync is by clock, not by guesswork: each chunk's first frame is placed on the same
 * monotonic clock (elapsedRealtimeNanos) the sensor samples use, from the recording's
 * own reported duration.
 *
 * No audio is recorded. Runs only while the Live screen is showing, so the phone
 * on the dashboard is visibly recording, and no background camera is needed.
 */
class Dashcam(
    private val context: Context,
    private val clips: VideoClipStore,
    private val scope: CoroutineScope,
) {
    /** One chunk of video on disk, from camera session [session]. */
    private class Segment(val file: File, val session: Int) {
        @Volatile var startNanos: Long? = null
        @Volatile var durationNanos: Long = 0
        val finished = CompletableDeferred<Unit>()
        val endNanos: Long? get() = startNanos?.plus(durationNanos)
    }

    private val dir = File(context.cacheDir, "dashcam")
    private var provider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var current: Segment? = null
    private val kept = ArrayDeque<Segment>()
    private var rotation: Job? = null
    private var running = false

    /**
     * Bumped on every start. Turning the phone sideways -- how a dashcam is usually
     * mounted -- rebuilds the screen, stopping the camera and starting it again while
     * the old chunk is still closing. Only a chunk from the current session may start
     * the next one; the first version restarted from a stale one and crashed.
     */
    private var session = 0

    private val _active = MutableStateFlow(false)
    /** True while the camera is recording. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Starts the camera and the rolling recording. Main thread. */
    fun start(owner: LifecycleOwner, surface: Preview.SurfaceProvider) {
        if (running) return
        running = true
        session++
        dir.mkdirs()
        // Keep chunks from before a restart (a rotation): they hold the run-up to any
        // crash. Only files no longer tracked are cleared.
        val tracked = kept.map { it.file } + listOfNotNull(current?.file)
        dir.listFiles()?.filter { it !in tracked }?.forEach { it.delete() }

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!running) return@addListener
            val cameraProvider = future.get()
            provider = cameraProvider
            val preview = Preview.Builder().build().also { it.surfaceProvider = surface }
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)),
                )
                .build()
            val capture = VideoCapture.withOutput(recorder)
            videoCapture = capture
            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            }.onFailure {
                Log.e(TAG, "Could not start the camera", it)
                running = false
                return@addListener
            }
            startSegment()
            rotation?.cancel()
            rotation = scope.launch {
                while (running) {
                    delay(SEGMENT_MS)
                    if (running) recording?.stop() // finalising starts the next segment
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Stops recording and releases the camera. Keeps the chunks for a pending save. */
    fun stop() {
        if (!running) return
        running = false
        rotation?.cancel()
        recording?.stop()
        recording = null
        provider?.unbindAll()
        _active.value = false
    }

    /**
     * Encrypts the video covering [fromNanos]..[toNanos] into [incidentId].
     *
     * Finalises the chunk being recorded first (the crash is in it), then carries on
     * recording if the camera is still running. Returns how many clips were kept.
     */
    suspend fun attach(incidentId: String, fromNanos: Long, toNanos: Long): Int {
        val inProgress = withContext(Dispatchers.Main) {
            current?.also { recording?.stop() }
        }
        inProgress?.let { withTimeoutOrNull(FINALIZE_TIMEOUT_MS) { it.finished.await() } }

        val overlapping = withContext(Dispatchers.Main) {
            (kept + listOfNotNull(inProgress)).distinct().filter { seg ->
                val start = seg.startNanos ?: return@filter false
                val end = seg.endNanos ?: return@filter false
                seg.file.length() > 0 && end >= fromNanos && start <= toNanos
            }
        }
        return withContext(Dispatchers.IO) {
            overlapping.count { seg ->
                runCatching { clips.save(incidentId, seg.file, seg.startNanos!!) }
                    .onFailure { Log.e(TAG, "Could not keep video for $incidentId", it) }
                    .isSuccess
            }.also { Log.i(TAG, "Kept $it video clip(s) with incident $incidentId") }
        }
    }

    private fun startSegment() {
        val capture = videoCapture ?: return
        val segment = Segment(File(dir, "seg_${SystemClock.elapsedRealtimeNanos()}.mp4"), session)
        current = segment
        recording = runCatching {
            capture.output
                .prepareRecording(context, FileOutputOptions.Builder(segment.file).build())
                .start(ContextCompat.getMainExecutor(context)) { event ->
                    val recorded = event.recordingStats.recordedDurationNanos
                    when (event) {
                        is VideoRecordEvent.Start -> _active.value = true
                        is VideoRecordEvent.Status -> {
                            // First frame = now minus what has been recorded. Taken from the
                            // first report with any duration, before encoder drift builds up.
                            if (segment.startNanos == null && recorded > 0) {
                                segment.startNanos = SystemClock.elapsedRealtimeNanos() - recorded
                            }
                            segment.durationNanos = recorded
                        }
                        is VideoRecordEvent.Finalize -> {
                            segment.durationNanos = recorded
                            if (event.hasError()) Log.w(TAG, "Segment ended with error ${event.error}")
                            onFinished(segment)
                        }
                    }
                }
        }.getOrElse {
            // The recorder had not let go of the previous chunk yet: try again shortly.
            Log.w(TAG, "Could not start a video chunk: ${it.message}")
            current = null
            scheduleNextSegment(segment.session)
            null
        }
    }

    /** Starts the next chunk once the recorder has released the last one. */
    private fun scheduleNextSegment(fromSession: Int) {
        scope.launch {
            delay(RESTART_DELAY_MS)
            if (running && fromSession == session && current == null) startSegment()
        }
    }

    private fun onFinished(segment: Segment) {
        if (current === segment) current = null
        if (segment.startNanos != null && segment.file.length() > 0) {
            kept.addLast(segment)
            while (kept.size > KEEP_SEGMENTS) kept.removeFirst().file.delete()
        }
        segment.finished.complete(Unit)
        // Never start from inside the recorder's own callback: it still counts the old
        // recording as active until this returns.
        if (running && segment.session == session) scheduleNextSegment(segment.session)
        else if (!running) _active.value = false
    }

    private companion object {
        const val TAG = "CR/Dashcam"

        /** Chunk length. Two kept chunks always cover the 20 s before an impact. */
        const val SEGMENT_MS = 30_000L
        const val KEEP_SEGMENTS = 2
        const val FINALIZE_TIMEOUT_MS = 5_000L
        const val RESTART_DELAY_MS = 150L
    }
}
