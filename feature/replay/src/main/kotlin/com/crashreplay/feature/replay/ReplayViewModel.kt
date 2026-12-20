package com.crashreplay.feature.replay

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.Reconstructor
import com.crashreplay.core.sensors.TraceSharing
import com.crashreplay.feature.replay.cloud.CloudReceipt
import com.crashreplay.feature.replay.cloud.CloudSender
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.storage.VideoClip
import com.crashreplay.core.storage.VideoClipStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.placement

sealed interface ReplayUiState {
    data object Loading : ReplayUiState
    data class Failed(val reason: String) : ReplayUiState
    data class Ready(
        val timeline: EventTimeline,
        val geometry: PathGeometry,
        val speed: GraphSeries,
        val gForce: GraphSeries,
        val startMs: Long,
        val endMs: Long,
        /** Where playback begins, and restarts: see [PlaybackStart]. */
        val playFromMs: Long,
        /** How long reconstruction took, for the performance pass in Phase 9. */
        val reconstructionMs: Long,
        /** Sensor-clock time of replay position 0, for syncing the dashcam video. */
        val referenceNanos: Long,
        /** A real crash saved minutes ago: ask the rider if they are OK first. */
        val freshCrash: Boolean = false,
    ) : ReplayUiState
}

data class PlaybackState(
    val positionMs: Long = 0,
    val playing: Boolean = false,
    val speed: Float = 1f,
)

@HiltViewModel
class ReplayViewModel @Inject constructor(
    private val repository: IncidentRepository,
    private val videoClips: VideoClipStore,
    private val cloudSender: CloudSender,
    @ApplicationContext private val context: Context,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val _cloud = MutableStateFlow<CloudState>(CloudState.Idle)
    /** Progress of a "Send to CrashReplay Cloud" the rider started. */
    val cloud: StateFlow<CloudState> = _cloud.asStateFlow()

    /** The rider's name for the dashboard, remembered between sends. */
    val riderName: String
        get() = context.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE).getString("rider", "").orEmpty()

    /** Sends this incident, after the rider confirmed in the dialog. */
    fun sendToCloud(rider: String) {
        context.getSharedPreferences(CLOUD_PREFS, Context.MODE_PRIVATE).edit().putString("rider", rider).apply()
        _cloud.value = CloudState.Sending
        viewModelScope.launch {
            _cloud.value = cloudSender.send(incidentId, rider).fold(
                onSuccess = { CloudState.Sent(it) },
                onFailure = { CloudState.Failed(it.message ?: "Could not reach CrashReplay Cloud.") },
            )
        }
    }

    fun dismissCloud() {
        _cloud.value = CloudState.Idle
    }

    private val _video = MutableStateFlow<List<VideoClip>>(emptyList())
    /** Decrypted dashcam clips, ready to play; empty when the incident has none. */
    val video: StateFlow<List<VideoClip>> = _video.asStateFlow()

    private val videoCache: File get() = File(context.cacheDir, "replay_video/$incidentId")

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val _state = MutableStateFlow<ReplayUiState>(ReplayUiState.Loading)
    val state: StateFlow<ReplayUiState> = _state.asStateFlow()

    private val _playback = MutableStateFlow(PlaybackState())
    val playback: StateFlow<PlaybackState> = _playback.asStateFlow()

    private var job: Job? = null

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val incident = repository.get(incidentId)
                        ?: error("That incident is no longer stored on this device.")

                    // Decrypt, parse and reconstruct off the main thread. For a 30 s
                    // window that is ~15 000 samples; doing it on the main thread
                    // would drop frames before the screen ever appeared.
                    val started = System.currentTimeMillis()
                    val trace = incident.loadTrace()
                    val timeline = Reconstructor().reconstruct(
                        trace = trace,
                        incidentId = incident.id,
                        impactNanos = incident.entity.impactOrNull(),
                        placement = incident.entity.placement(),
                    )
                    val elapsed = System.currentTimeMillis() - started

                    val startMs = timeline.path.firstOrNull()?.tMs
                        ?: timeline.speedSeriesKmh.firstOrNull()?.tMs ?: 0L

                    ReplayUiState.Ready(
                        timeline = timeline,
                        geometry = PathGeometry(timeline),
                        speed = speedSeriesOf(timeline),
                        gForce = gForceSeriesOf(timeline),
                        startMs = startMs,
                        playFromMs = PlaybackStart.of(
                            speed = timeline.speedSeriesKmh,
                            impactMs = timeline.impactTimeMs,
                            windowStartMs = startMs,
                        ),
                        endMs = timeline.path.lastOrNull()?.tMs
                            ?: timeline.speedSeriesKmh.lastOrNull()?.tMs ?: 0L,
                        reconstructionMs = elapsed,
                        referenceNanos = incident.entity.impactOrNull()
                            ?: trace.imu.first().tNanos,
                        freshCrash = incident.entity.triggerSource == "AUTO" &&
                            System.currentTimeMillis() - incident.entity.createdUtcMs < FRESH_CRASH_MS,
                    )
                }
            }

            result.fold(
                onSuccess = { ready ->
                    _state.value = ready
                    // Start just before the vehicle set off towards the impact: the
                    // run-up is the part that explains what happened.
                    _playback.value = PlaybackState(positionMs = ready.playFromMs)
                    play()
                    loadVideo()
                },
                onFailure = {
                    _state.value = ReplayUiState.Failed(it.message ?: "Could not open incident")
                },
            )
        }
    }

    /**
     * Finds the dashcam video, decrypted for playback.
     *
     * Waits for it a little: a live crash opens this screen as soon as the sensors are
     * saved, while the video chunk with the impact in it is still being finalised and
     * encrypted. Clips are moved into place only when complete, so what is listed is
     * whole; a short settle catches a second clip landing just after the first.
     */
    private fun loadVideo() {
        viewModelScope.launch(Dispatchers.IO) {
            repeat(VIDEO_WAIT_POLLS) {
                if (videoClips.list(incidentId).isNotEmpty()) {
                    delay(VIDEO_SETTLE_MS)
                    val clips = runCatching {
                        videoClips.list(incidentId).map { clip ->
                            VideoClip(videoClips.decryptTo(clip, File(videoCache, clip.file.name)), clip.startNanos)
                        }
                    }.getOrDefault(emptyList())
                    _video.value = clips
                    return@launch
                }
                delay(VIDEO_POLL_MS)
            }
        }
    }

    fun togglePlay() = if (_playback.value.playing) pause() else play()

    fun play() {
        val ready = _state.value as? ReplayUiState.Ready ?: return
        job?.cancel()
        // Replaying from the end goes back to the same start as opening the incident,
        // not to the first sample. Going back to -20 s meant watching 13 seconds of a
        // parked vehicle, which the first person to try it reported as "it is static".
        if (_playback.value.positionMs >= ready.endMs) {
            _playback.value = _playback.value.copy(positionMs = ready.playFromMs)
        }
        _playback.value = _playback.value.copy(playing = true)

        job = viewModelScope.launch {
            var last = System.currentTimeMillis()
            while (isActive) {
                delay(FRAME_MS)
                val now = System.currentTimeMillis()
                val advance = ((now - last) * _playback.value.speed).toLong()
                last = now

                val next = _playback.value.positionMs + advance
                if (next >= ready.endMs) {
                    _playback.value = _playback.value.copy(
                        positionMs = ready.endMs,
                        playing = false,
                    )
                    return@launch
                }
                _playback.value = _playback.value.copy(positionMs = next)
            }
        }
    }

    fun pause() {
        job?.cancel()
        job = null
        _playback.value = _playback.value.copy(playing = false)
    }

    fun scrubTo(tMs: Long) {
        pause()
        _playback.value = _playback.value.copy(positionMs = tMs)
    }

    fun setSpeed(speed: Float) {
        val wasPlaying = _playback.value.playing
        pause()
        _playback.value = _playback.value.copy(speed = speed)
        if (wasPlaying) play()
    }

    /**
     * Stages this incident's record, byte for byte as saved, and its dashcam clips for
     * the share sheet. The rider chooses where they go (a fleet, an insurer); the app
     * itself sends nothing. Each share replaces the last, so plaintext copies don't pile up.
     */
    suspend fun exportRecord(): List<File> = withContext(Dispatchers.IO) {
        val incident = repository.get(incidentId) ?: return@withContext emptyList()
        val dir = TraceSharing.sharedDir(context).apply { deleteRecursively(); mkdirs() }
        val name = "CrashReplay-${incidentId.take(8)}"
        val record = File(dir, "$name.csv").apply { writeText(incident.rawRecordText()) }
        val clips = videoClips.list(incidentId).mapIndexed { i, clip ->
            videoClips.decryptTo(clip, File(dir, if (i == 0) "$name-dashcam.mp4" else "$name-dashcam-${i + 1}.mp4"))
        }
        listOf(record) + clips
    }

    override fun onCleared() {
        job?.cancel()
        // Plaintext video lives only as long as the screen showing it.
        videoCache.deleteRecursively()
        super.onCleared()
    }

    private companion object {
        const val CLOUD_PREFS = "crashreplay_cloud"
        const val FRAME_MS = 16L // ~60 fps
        const val FRESH_CRASH_MS = 10 * 60_000L
        const val VIDEO_POLL_MS = 500L
        const val VIDEO_WAIT_POLLS = 40 // 20 s: finalising and encrypting a chunk takes a few
        const val VIDEO_SETTLE_MS = 1_500L
    }
}

/** A send the rider started. Nothing is ever sent without one. */
sealed interface CloudState {
    data object Idle : CloudState
    data object Sending : CloudState
    data class Sent(val receipt: CloudReceipt) : CloudState
    data class Failed(val reason: String) : CloudState
}
