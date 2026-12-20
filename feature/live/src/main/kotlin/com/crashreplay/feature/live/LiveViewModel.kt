package com.crashreplay.feature.live

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.reconstruction.TraceIncident
import com.crashreplay.core.sensors.PlaybackState
import com.crashreplay.core.sensors.RecorderSettings
import com.crashreplay.core.storage.CrashCapture
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.storage.TriggerSource
import com.crashreplay.core.storage.VideoClipStore
import com.crashreplay.core.sensors.PlaybackStatus
import com.crashreplay.core.sensors.RecorderService
import com.crashreplay.core.sensors.RecorderStatus
import com.crashreplay.core.sensors.SensorRecorder
import com.crashreplay.core.sensors.TracePlayer
import com.crashreplay.core.sensors.TraceExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

sealed interface LiveEvent {
    data class Saved(val file: File, val imuSamples: Int, val seconds: Double) : LiveEvent
    data class SaveFailed(val reason: String) : LiveEvent
    data class TraceLoaded(val label: String, val samples: Int, val seconds: Double) : LiveEvent
    data class TraceLoadFailed(val reason: String) : LiveEvent

    /** A trace was run through detection and an incident was saved. */
    data class IncidentCreated(val incidentId: String) : LiveEvent

    data class DetectFailed(val reason: String) : LiveEvent
}

@HiltViewModel
class LiveViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: SensorRecorder,
    private val player: TracePlayer,
    private val catalog: TraceCatalog,
    private val exporter: TraceExporter,
    private val incidents: IncidentRepository,
    private val settings: RecorderSettings,
    private val crashCapture: CrashCapture,
    videoClips: VideoClipStore,
) : ViewModel() {

    /** The rear camera as a dashcam; see [Dashcam]. Bound by the Live screen. */
    val dashcam = Dashcam(context, videoClips, viewModelScope)

    private val dashcamPrefs = context.getSharedPreferences(DASHCAM_PREFS, Context.MODE_PRIVATE)

    // Remembered: in rehearsal the app was cleared from Recents again and again, each
    // restart quietly turned the dashcam off, and crashes were saved without video.
    private val _dashcamOn = MutableStateFlow(dashcamPrefs.getBoolean(DASHCAM_KEY, false))
    /** Whether the rider has turned the dashcam on. It records while recording runs. */
    val dashcamOn: StateFlow<Boolean> = _dashcamOn.asStateFlow()

    fun setDashcam(on: Boolean) {
        _dashcamOn.value = on
        dashcamPrefs.edit().putBoolean(DASHCAM_KEY, on).apply()
    }

    val playback: StateFlow<PlaybackStatus> = player.playback

    /**
     * The screen renders one status regardless of where samples come from. Playback
     * publishes the same [RecorderStatus] shape as the recorder, which is what makes
     * a loaded trace look identical to live data (DESIGN.md constraint #4).
     */
    val status: StateFlow<RecorderStatus> =
        combine(recorder.status, player.status, player.playback) { live, played, pb ->
            if (pb.isActive || pb.state == PlaybackState.FINISHED) played else live
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecorderStatus())

    private val _graph = MutableStateFlow(FloatArray(0))
    val graph: StateFlow<FloatArray> = _graph.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _traces = MutableStateFlow<List<TraceEntry>>(emptyList())
    val traces: StateFlow<List<TraceEntry>> = _traces.asStateFlow()

    private val _events = Channel<LiveEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        // A live crash is saved by the recorder service once its post-roll is in.
        // Opening the replay then, rather than leaving the rider to find it under
        // Incidents, is the moment the demo exists to show.
        viewModelScope.launch {
            crashCapture.saved.collect { incident ->
                _events.send(LiveEvent.IncidentCreated(incident.id))
                // The replay opens at once and picks the video up when it lands: the
                // chunk with the impact in it is finalised and encrypted meanwhile.
                if (_dashcamOn.value) {
                    launch {
                        dashcam.attach(
                            incident.id,
                            incident.entity.windowStartNanos,
                            incident.entity.windowEndNanos,
                        )
                    }
                }
            }
        }
        // Neither source emits per sample -- at ~500 Hz that would swamp Compose --
        // so the graph is polled at display rate from whichever is active.
        viewModelScope.launch {
            while (true) {
                val pb = player.playback.value
                when {
                    pb.isActive -> {
                        _graph.value = player.recentMagnitudes()
                        delay(GRAPH_REFRESH_MS)
                    }

                    recorder.status.value.isRecording -> {
                        _graph.value = recorder.recentMagnitudes()
                        delay(GRAPH_REFRESH_MS)
                    }

                    else -> delay(IDLE_REFRESH_MS)
                }
            }
        }
    }

    // --- live recording ---

    fun startRecording() {
        player.stop()
        RecorderService.start(context)
    }

    fun stopRecording() = RecorderService.stop(context)

    // --- trace playback ---

    fun refreshTraces() {
        viewModelScope.launch { _traces.value = catalog.list() }
    }

    fun loadTrace(entry: TraceEntry) {
        viewModelScope.launch {
            // Stop live sampling first: two writers into one graph would interleave.
            RecorderService.stop(context)

            val result = withContext(Dispatchers.IO) { player.load(entry.source) }
            result.fold(
                onSuccess = {
                    _graph.value = FloatArray(0)
                    player.play(viewModelScope)
                    _events.send(
                        LiveEvent.TraceLoaded(entry.label, it.imu.size, it.durationSeconds),
                    )
                },
                onFailure = {
                    _events.send(LiveEvent.TraceLoadFailed(it.message ?: "Unreadable trace"))
                },
            )
        }
    }

    fun loadTraceFromUri(uri: Uri, label: String) = loadTrace(catalog.fromUri(uri, label))

    /**
     * Runs [entry] through the same detector and capture window as a live ride, and
     * saves what it finds as an incident marked [TriggerSource.TRACE].
     *
     * Uses whichever preset is armed, exactly as the recorder would, so a phone drop
     * that is rejected on the road is rejected here too.
     *
     * A trace with no impact in it is kept as a *moment* rather than dropped: riding
     * with braking and swerving but no crash is worth replaying too, and nothing has to
     * be faked to show it.
     */
    fun detectInTrace(entry: TraceEntry) {
        viewModelScope.launch {
            val preset = settings.detectorPreset()
            val outcome = withContext(Dispatchers.Default) {
                runCatching {
                    val trace = entry.source.load()
                    val found = TraceIncident.detect(trace, preset.config)
                    if (found != null) {
                        incidents.save(
                            trigger = found.trigger,
                            // Keep the file's header: a recorded impact time travels with it.
                            trace = found.window.copy(meta = trace.meta),
                            config = preset.config,
                            source = TriggerSource.TRACE,
                            presetName = preset.name,
                        ).getOrThrow()
                    } else {
                        incidents.saveMoment(trace, TriggerSource.TRACE, preset.name).getOrThrow()
                    }
                }
            }
            outcome.fold(
                onSuccess = { incident -> _events.send(LiveEvent.IncidentCreated(incident.id)) },
                onFailure = {
                    _events.send(LiveEvent.DetectFailed(it.message ?: "Unreadable trace"))
                },
            )
        }
    }

    fun togglePlayback() {
        when (player.playback.value.state) {
            PlaybackState.PLAYING -> player.pause()
            PlaybackState.PAUSED -> player.play(viewModelScope, player.playback.value.speed)
            PlaybackState.FINISHED -> {
                player.rewind()
                player.play(viewModelScope, player.playback.value.speed)
            }

            PlaybackState.IDLE -> Unit
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val wasPlaying = player.playback.value.state == PlaybackState.PLAYING
        player.pause()
        if (wasPlaying) player.play(viewModelScope, speed)
    }

    fun exitPlayback() {
        player.stop()
        _graph.value = FloatArray(0)
    }

    // --- saving ---

    fun saveLastWindow() {
        if (_saving.value) return
        _saving.value = true

        viewModelScope.launch {
            val playing = player.playback.value.isActive
            val trace = if (playing) player.snapshotTrace() else recorder.snapshotTrace()
            val label = if (playing) "replay" else "manual"
            val result = exporter.export(trace, label)
            // Also kept as a moment in Incidents, so the replay can show speed, braking
            // and swerving with no impact. A live save is MANUAL; a trace stays TRACE so
            // it is never mistaken for a ride.
            if (trace.imu.isNotEmpty()) {
                incidents.saveMoment(
                    trace = trace,
                    source = if (playing) TriggerSource.TRACE else TriggerSource.MANUAL,
                    presetName = settings.detectorPreset().name,
                )
            }

            result.fold(
                onSuccess = {
                    _events.send(
                        LiveEvent.Saved(it, trace.imu.size, trace.durationSeconds),
                    )
                },
                onFailure = {
                    _events.send(LiveEvent.SaveFailed(it.message ?: "Unknown error"))
                },
            )
            _saving.value = false
        }
    }

    override fun onCleared() {
        player.stop()
        super.onCleared()
    }

    private companion object {
        const val DASHCAM_PREFS = "crashreplay_dashcam"
        const val DASHCAM_KEY = "on"
        const val GRAPH_REFRESH_MS = 33L // ~30 fps
        const val IDLE_REFRESH_MS = 500L
    }
}
