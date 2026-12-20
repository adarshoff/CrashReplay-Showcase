package com.crashreplay.core.sensors

import android.util.Log
import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/** What the Live screen is currently showing. */
enum class PlaybackState { IDLE, PLAYING, PAUSED, FINISHED }

data class PlaybackStatus(
    val state: PlaybackState = PlaybackState.IDLE,
    val sourceName: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
) {
    val isActive: Boolean get() = state == PlaybackState.PLAYING || state == PlaybackState.PAUSED
    val progress: Float
        get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

/**
 * Replays a [Trace] through the same [RecorderStatus] and graph surface the live
 * recorder publishes, so the Live screen renders a loaded trace exactly as it renders
 * live sensors -- which is what DESIGN.md constraint #4 is asking for, and what makes
 * a synthetic trace a usable stand-in for a real crash.
 *
 * Deliberately shares [MagnitudeRing] and the decimation rule with [SensorRecorder]:
 * if playback built its graph differently, "the graph looks the same" would prove
 * nothing about the live path.
 */
class TracePlayer(
    private val config: RecorderConfig = RecorderConfig(),
    /**
     * Wall clock, injectable so playback speed can be asserted against virtual time
     * instead of measured with a stopwatch against a real device.
     */
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val _status = MutableStateFlow(RecorderStatus())
    val status: StateFlow<RecorderStatus> = _status.asStateFlow()

    private val _playback = MutableStateFlow(PlaybackStatus())
    val playback: StateFlow<PlaybackStatus> = _playback.asStateFlow()

    private val graph = MagnitudeRing(config.graphPoints)

    private var trace: Trace = Trace.EMPTY
    private var job: Job? = null
    private var cursor = 0
    private var startNanos = 0L

    /** Whole loaded trace, so Save works during playback exactly as it does live. */
    fun snapshotTrace(): Trace = trace

    fun recentMagnitudes(): FloatArray = graph.snapshot()

    /** Loads [source] and rewinds. Blocking read; call from a background dispatcher. */
    fun load(source: TraceSource): Result<Trace> = runCatching {
        stop()
        val loaded = source.load()
        require(loaded.imu.isNotEmpty()) { "Trace has no IMU samples" }

        trace = loaded
        startNanos = loaded.imu.first().tNanos
        cursor = 0
        graph.clear()

        _playback.value = PlaybackStatus(
            state = PlaybackState.PAUSED,
            sourceName = source.displayName,
            positionMs = 0,
            durationMs = (loaded.durationNanos / 1_000_000),
        )
        publish(0L)
        Log.i(
            TAG,
            "Loaded ${source.id}: ${loaded.imu.size} IMU + ${loaded.gps.size} GPS, " +
                "%.1f s at %.0f Hz".format(loaded.durationSeconds, loaded.imuRateHz),
        )
        loaded
    }.onFailure { Log.e(TAG, "Could not load trace", it) }

    fun play(scope: CoroutineScope, speed: Float = 1f) {
        if (trace.imu.isEmpty()) return
        job?.cancel()

        if (_playback.value.state == PlaybackState.FINISHED) rewind()
        _playback.value = _playback.value.copy(state = PlaybackState.PLAYING, speed = speed)

        job = scope.launch {
            // Wall-clock driven rather than one-frame-per-sample: a 400 Hz trace must
            // take 30 s to play, not 12 000 frames.
            var lastFrameMs = nowMs()
            var positionMs = _playback.value.positionMs

            while (isActive && cursor < trace.imu.size) {
                delay(FRAME_MS)
                val now = nowMs()
                positionMs += ((now - lastFrameMs) * speed).toLong()
                lastFrameMs = now

                advanceTo(positionMs)
                publish(positionMs)
            }

            if (isActive) {
                _playback.value = _playback.value.copy(
                    state = PlaybackState.FINISHED,
                    positionMs = _playback.value.durationMs,
                )
            }
        }
    }

    fun pause() {
        job?.cancel()
        job = null
        if (_playback.value.state == PlaybackState.PLAYING) {
            _playback.value = _playback.value.copy(state = PlaybackState.PAUSED)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        trace = Trace.EMPTY
        cursor = 0
        graph.clear()
        _playback.value = PlaybackStatus()
        _status.value = RecorderStatus()
    }

    fun rewind() {
        cursor = 0
        graph.clear()
        _playback.value = _playback.value.copy(
            state = PlaybackState.PAUSED,
            positionMs = 0,
        )
        publish(0L)
    }

    /** Feeds every sample up to [positionMs] into the graph, decimated as live does. */
    private fun advanceTo(positionMs: Long) {
        val targetNanos = startNanos + positionMs * 1_000_000
        val rateHz = trace.imuRateHz.toFloat()
        val stride = if (rateHz > 0f) {
            (rateHz / config.graphHz).toInt().coerceAtLeast(1)
        } else {
            1
        }

        while (cursor < trace.imu.size && trace.imu[cursor].tNanos <= targetNanos) {
            val s = trace.imu[cursor]
            if (cursor % stride == 0) {
                graph.write(sqrt(s.lax * s.lax + s.lay * s.lay + s.laz * s.laz) / GRAVITY_MPS2)
            }
            cursor++
        }
    }

    private fun publish(positionMs: Long) {
        val rate = trace.imuRateHz.toFloat()
        // The fix at the playback position, not the file's last one: city_ride ends
        // stopped, and the Live screen read 0 km/h for the whole ride.
        val nowNanos = (trace.imu.firstOrNull()?.tNanos ?: 0L) + positionMs * 1_000_000
        val played = trace.gps.filter { it.tNanos <= nowNanos }
        val gpsInWindow = played.size
        val latest = played.lastOrNull()

        _playback.value = _playback.value.copy(positionMs = positionMs)

        _status.value = RecorderStatus(
            // Reported as "recording" so the Live screen renders identically; the
            // playback banner is what tells the user this is a file, not sensors.
            isRecording = true,
            rates = SensorRates(
                accelerometerHz = rate,
                linearAccelerationHz = rate,
                gyroscopeHz = rate,
                rotationVectorHz = rate,
                fusedImuHz = rate,
            ),
            availability = SensorAvailability(
                accelerometer = true,
                linearAcceleration = true,
                gyroscope = true,
                rotationVector = true,
                gravity = true,
            ),
            gps = GpsStatus(
                providerEnabled = trace.gps.isNotEmpty(),
                permissionGranted = true,
                hasFix = latest != null,
                accuracyM = latest?.accuracyM,
                speedMps = latest?.speedMps,
                bearingDeg = latest?.bearingDeg,
            ),
            linearAccelSource = LinearAccelSource.HARDWARE,
            bufferedImuSamples = cursor,
            bufferedSeconds = positionMs / 1000.0,
            bufferedGpsFixes = gpsInWindow,
            currentLinearG = graph.latest(),
        )
    }

    private companion object {
        const val TAG = "CR/Player"

        /** ~30 fps, matching the rate the Live screen polls the graph at. */
        const val FRAME_MS = 33L
    }
}
