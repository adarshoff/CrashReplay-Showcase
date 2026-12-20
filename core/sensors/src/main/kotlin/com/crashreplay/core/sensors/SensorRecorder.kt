package com.crashreplay.core.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.GpsSample
import com.crashreplay.core.model.Quaternion
import com.crashreplay.core.model.Trace
import com.crashreplay.core.reconstruction.CrashTrigger
import com.crashreplay.core.reconstruction.Detector
import com.crashreplay.core.reconstruction.DetectorConfig
import com.crashreplay.core.reconstruction.NearMissCounter
import com.crashreplay.core.reconstruction.WalkingGate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Samples the IMU and GPS into a rolling [RecorderConfig.bufferSeconds] window.
 *
 * Threading: every sensor and location callback is delivered to a single dedicated
 * [HandlerThread], so the write path never touches the main thread and never
 * contends with UI work. The UI reads [status] (a StateFlow republished every
 * [RecorderConfig.statusIntervalMs]) and polls [recentMagnitudes] for the graph --
 * nothing is emitted per sample, because at ~500 Hz that would swamp Compose.
 *
 * Sample fusion: the four sensors arrive as independent event streams at different
 * rates, but an [com.crashreplay.core.model.ImuSample] needs all thirteen components
 * at once. The accelerometer is used as the clock: its event triggers a write, using
 * the most recent value seen from each of the others. This is the conventional
 * approach and keeps the fused rate equal to the accelerometer rate.
 */
class SensorRecorder(
    context: Context,
    private val config: RecorderConfig = RecorderConfig(),
) {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(SensorManager::class.java)
    private val locationManager = appContext.getSystemService(LocationManager::class.java)

    val imuBuffer = ImuRingBuffer.forDuration(config.bufferSeconds, config.maxImuRateHz)
    val gpsBuffer = GpsRingBuffer.forDuration(config.bufferSeconds)

    /** The window the recorder promises, independent of ring capacity. */
    private val windowNanos: Long = config.bufferSeconds * 1_000_000_000L

    private val _status = MutableStateFlow(RecorderStatus())
    val status: StateFlow<RecorderStatus> = _status.asStateFlow()

    /**
     * Confirmed crashes, emitted from the sampling thread.
     *
     * A trigger arrives about [DetectorConfig.confirmWindowMs] after the impact it
     * describes, because confirmation needs data from after the peak. Collectors must
     * therefore wait for the post-roll to fill before snapshotting the window.
     */
    private val _crashes = MutableSharedFlow<CrashTrigger>(extraBufferCapacity = 8)
    val crashes: SharedFlow<CrashTrigger> = _crashes.asSharedFlow()

    /** Set before [start] to arm crash detection. Null disables it. */
    @Volatile
    var detectorConfig: DetectorConfig? = null

    private var detector: Detector? = null

    /**
     * Road rules, run alongside a lower-threshold preset (Demo Mode). Demo thresholds
     * are for a phone knocked on a table; on a bike ride on 2026-11-20 they fired on
     * 1.6-2.6 g bumps and braking. So while GPS says the vehicle is moving, the road
     * detector decides, whatever the setting.
     */
    private var roadDetector: Detector? = null
    private var wasMoving = false

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile
    private var running = false

    // --- sampling-thread state (only touched on the HandlerThread) ---

    private val accelRate = RateMeter()
    private val linearRate = RateMeter()
    private val gyroRate = RateMeter()
    private val rotationRate = RateMeter()
    private val fusedRate = RateMeter()

    private var lastLinear = FloatArray(3)
    private var lastGravity = FloatArray(3)
    private var lastGyro = FloatArray(3)
    private val quaternion = floatArrayOf(1f, 0f, 0f, 0f) // w, x, y, z

    private var haveLinear = false
    private var haveGravity = false
    private var haveRotation = false

    private var graphDecimator = 0
    private var graphStride = 1
    private val graph = MagnitudeRing(config.graphPoints)

    private var latestLocation: Location? = null
    private var satellitesUsed: Int? = null
    private var clockWarning: String? = null

    @Volatile
    private var lastLux: Float? = null

    @Volatile
    private var covered: Boolean = false

    /**
     * The latest ambient light reading, or null when there is none or the phone is
     * covered -- a pocket reads as darkness whatever the time of day.
     */
    fun ambientLuxForEvidence(): Float? = lastLux?.takeUnless { covered }

    /** Near-misses this ride. Sensor thread writes; the status ticker reads. */
    private val nearMisses = NearMissCounter()

    /** Step-detector timestamps from the last few seconds. Sensor thread only. */
    private val recentSteps = ArrayDeque<Long>()

    // --- lifecycle ---

    fun start(): Boolean {
        if (running) return true

        val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelerometer == null) {
            Log.e(TAG, "No accelerometer on this device; cannot record")
            _status.value = _status.value.copy(
                isRecording = false,
                availability = detectAvailability(),
            )
            return false
        }

        val handlerThread = HandlerThread("CR/SensorThread", Process.THREAD_PRIORITY_URGENT_AUDIO)
        handlerThread.start()
        val h = Handler(handlerThread.looper)
        thread = handlerThread
        handler = h

        resetSamplingState()
        // A new session starts empty. The buffer survives stop() so "Save last 30 s"
        // still works afterwards, but carrying it into the next session put the
        // previous run -- and the phone being picked up and put back -- into the next
        // crash's window, where it decided which way "forward" was. Found in a
        // rehearsal: a frontal knock was reported as a rear impact.
        clearBuffers()
        detector = detectorConfig?.let { Detector(it) }
        roadDetector = detectorConfig?.takeIf { it != DetectorConfig.ROAD }?.let { Detector(DetectorConfig.ROAD) }
        wasMoving = false
        running = true

        sensorManager.registerListener(sensorListener, accelerometer, config.requestedDelayUs, h)
        sensorManager.optionalSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensorManager.registerListener(sensorListener, it, config.requestedDelayUs, h)
        }
        sensorManager.optionalSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensorManager.registerListener(sensorListener, it, config.requestedDelayUs, h)
        }
        sensorManager.optionalSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensorManager.registerListener(sensorListener, it, config.requestedDelayUs, h)
        }
        // Footsteps, to tell a person walking from a rider. Needs the activity
        // recognition permission; without it no steps arrive and nothing is ignored.
        sensorManager.optionalSensor(Sensor.TYPE_STEP_DETECTOR)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL, h)
        }
        // Light, for "it was dark" in the report; proximity, to know when that
        // reading means nothing because the phone is in a pocket.
        sensorManager.optionalSensor(Sensor.TYPE_LIGHT)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL, h)
        }
        sensorManager.optionalSensor(Sensor.TYPE_PROXIMITY)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL, h)
        }
        // Only needed when TYPE_LINEAR_ACCELERATION is missing, but registering
        // unconditionally keeps the fallback ready without a restart.
        sensorManager.optionalSensor(Sensor.TYPE_GRAVITY)?.let {
            sensorManager.registerListener(sensorListener, it, config.requestedDelayUs, h)
        }

        startLocationUpdates(h)

        h.postDelayed(statusTicker, config.statusIntervalMs)
        Log.i(TAG, "Recording started (buffer ${config.bufferSeconds}s, capacity ${imuBuffer.capacity})")
        return true
    }

    fun stop() {
        if (!running) return
        running = false

        sensorManager?.unregisterListener(sensorListener)
        stopLocationUpdates()

        handler?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        handler = null

        detector = null
        roadDetector = null
        _status.value = _status.value.copy(isRecording = false)
        Log.i(TAG, "Recording stopped (${imuBuffer.size} IMU samples buffered)")
    }

    /**
     * Moving: a recent GPS fix with speed of at least [MOVING_KMH]. Without GPS (indoors,
     * at a demo table) the phone is treated as stationary, which is when the
     * low-threshold preset is meant to apply.
     */
    private fun isMoving(): Boolean {
        val fix = latestLocation ?: return false
        val ageMs = (android.os.SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000
        return fix.hasSpeed() && fix.speed * 3.6f >= MOVING_KMH && ageMs <= MOVING_FIX_MAX_AGE_MS
    }

    private var candidatesLogged = 0

    /**
     * Every spike the detector examined and turned down, with its reason. Without this
     * a knock that did not beep left no trace at all, and "why didn't it fire" could
     * only be guessed at.
     */
    private fun logRejections(d: Detector) {
        val all = d.candidates
        if (all.size < candidatesLogged) candidatesLogged = 0
        for (i in candidatesLogged until all.size) {
            val c = all[i]
            val reason = c.rejection ?: continue
            Log.i(
                TAG,
                "Not a crash (%s): %.1f g horizontal, %.1f g vertical, %.0f g/s, %d ms pulse"
                    .format(reason.name, c.peakHorizontalG, c.peakVerticalG, c.jerkGPerSec, c.pulseMs),
            )
        }
        candidatesLogged = all.size
    }

    /** Drops everything currently buffered. */
    fun clearBuffers() {
        nearMisses.reset()
        recentSteps.clear()
        lastLux = null
        covered = false
        imuBuffer.clear()
        gpsBuffer.clear()
        graph.clear()
    }

    /**
     * The configured rolling window as a [Trace], ready for CSV export.
     *
     * Trimmed to [RecorderConfig.bufferSeconds] rather than returning whatever the
     * ring happens to hold. Capacity is sized with rate headroom, so on a device
     * slower than [RecorderConfig.maxImuRateHz] the ring retains MORE than the
     * configured window -- measured on a Galaxy S24 FE, 18 000 slots sized for
     * 600 Hz held 36 s at the 500 Hz the device actually delivers. Exporting that
     * would make "Save last 30 s" a lie, and would blur what "20 s before" means to
     * the Phase 3 detector.
     */
    fun snapshotTrace(): Trace {
        val newest = imuBuffer.newestNanos()
            ?: return Trace(imuBuffer.snapshot(), gpsBuffer.snapshot())
        return snapshotTrace(newest - windowNanos, newest)
    }

    /** A time slice of the window. Phase 3 uses this for 20 s before / 10 s after. */
    fun snapshotTrace(fromNanos: Long, toNanos: Long): Trace = Trace(
        imuBuffer.snapshotRange(fromNanos, toNanos),
        gpsBuffer.snapshotRange(fromNanos, toNanos),
    )

    /** Recent |linear acceleration| in g, oldest first, for the live graph. */
    fun recentMagnitudes(): FloatArray = graph.snapshot()

    // --- sensors ---

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!running) return
            val now = SystemClock.elapsedRealtimeNanos()

            when (event.sensor.type) {
                Sensor.TYPE_LINEAR_ACCELERATION -> {
                    lastLinear[0] = event.values[0]
                    lastLinear[1] = event.values[1]
                    lastLinear[2] = event.values[2]
                    haveLinear = true
                    linearRate.tick(now)
                }

                Sensor.TYPE_GRAVITY -> {
                    lastGravity[0] = event.values[0]
                    lastGravity[1] = event.values[1]
                    lastGravity[2] = event.values[2]
                    haveGravity = true
                }

                Sensor.TYPE_GYROSCOPE -> {
                    lastGyro[0] = event.values[0]
                    lastGyro[1] = event.values[1]
                    lastGyro[2] = event.values[2]
                    gyroRate.tick(now)
                }

                Sensor.TYPE_ROTATION_VECTOR -> {
                    readQuaternion(event, quaternion)
                    haveRotation = true
                    rotationRate.tick(now)
                }

                Sensor.TYPE_ACCELEROMETER -> {
                    accelRate.tick(now)
                    onAccelerometer(event, now)
                }

                Sensor.TYPE_LIGHT -> lastLux = event.values[0]

                Sensor.TYPE_PROXIMITY ->
                    covered = event.values[0] < event.sensor.maximumRange

                Sensor.TYPE_STEP_DETECTOR -> {
                    recentSteps.addLast(event.timestamp)
                    while (recentSteps.isNotEmpty() &&
                        event.timestamp - recentSteps.first() > STEP_MEMORY_NANOS
                    ) {
                        recentSteps.removeFirst()
                    }
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** The accelerometer event is the clock: one fused sample per accelerometer tick. */
    private fun onAccelerometer(event: SensorEvent, nowNanos: Long) {
        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]

        // Sensor timestamps are documented as elapsedRealtimeNanos, but some devices
        // have shipped a different base. Storing a timestamp that does not share a
        // base with the GPS clock would quietly break fusion in Phase 4, so check.
        if (clockWarning == null && abs(event.timestamp - nowNanos) > CLOCK_SKEW_LIMIT_NANOS) {
            val skewSeconds = (event.timestamp - nowNanos) / 1e9
            clockWarning = "Sensor clock differs from elapsedRealtime by %.1f s".format(skewSeconds)
            Log.w(TAG, "$clockWarning -- IMU and GPS timestamps may not align")
        }

        val (lax, lay, laz) = linearAcceleration(ax, ay, az)

        imuBuffer.write(
            tNanos = event.timestamp,
            ax = ax, ay = ay, az = az,
            lax = lax, lay = lay, laz = laz,
            gx = lastGyro[0], gy = lastGyro[1], gz = lastGyro[2],
            qw = quaternion[0], qx = quaternion[1], qy = quaternion[2], qz = quaternion[3],
        )
        fusedRate.tick(nowNanos)

        // Near-misses, in real-world directions so the phone's angle does not matter.
        if (haveRotation) {
            val world = Quaternion.deviceToWorld(quaternion, floatArrayOf(lax, lay, laz))
            val spin = Quaternion.deviceToWorld(quaternion, lastGyro)
            nearMisses.onSample(
                tNanos = event.timestamp,
                horizontalG = sqrt(world[0] * world[0] + world[1] * world[1]) / GRAVITY_MPS2,
                yawDps = spin[2] * RAD_TO_DEG,
                turnDps = sqrt(lastGyro[0] * lastGyro[0] + lastGyro[1] * lastGyro[1] + lastGyro[2] * lastGyro[2]) * RAD_TO_DEG,
            )
        }

        if (graphDecimator++ % graphStride == 0) {
            graph.write(sqrt(lax * lax + lay * lay + laz * laz) / GRAVITY_MPS2)
        }

        detector?.let { d ->
            val speedKmh = latestLocation?.takeIf { it.hasSpeed() }?.let { it.speed * 3.6f }
            val rawMagnitude = sqrt(ax * ax + ay * ay + az * az)
            val sample = { det: Detector ->
                det.onSample(
                    tNanos = event.timestamp,
                    lax = lax, lay = lay, laz = laz,
                    rawMagnitude = rawMagnitude,
                    qw = quaternion[0], qx = quaternion[1],
                    qy = quaternion[2], qz = quaternion[3],
                    speedKmh = speedKmh,
                    gx = lastGyro[0], gy = lastGyro[1], gz = lastGyro[2],
                    ax = ax, ay = ay, az = az,
                )
            }
            val presetTrigger = sample(d).also { logRejections(d) }
            val road = roadDetector
            val roadTrigger = road?.let(sample)
            val moving = road != null && isMoving()
            if (moving != wasMoving) {
                wasMoving = moving
                Log.i(TAG, if (moving) "Moving (GPS): Road rules apply until the vehicle stops" else "Stopped: low-threshold preset applies again")
            }
            if (moving && presetTrigger != null && roadTrigger == null) {
                Log.i(TAG, "Not a crash while moving: %.1f g passed Demo thresholds but not Road rules".format(presetTrigger.peakHorizontalG))
            }
            (if (moving) roadTrigger else presetTrigger)?.takeUnless { trigger ->
                val config = detectorConfig ?: return@takeUnless false
                WalkingGate.isWalking(recentSteps, trigger.atNanos, config).also { walking ->
                    if (walking) {
                        Log.i(
                            TAG,
                            "Ignored a %.1f g impact: %d steps in the %d s before it, so a person walking, not a vehicle"
                                .format(
                                    trigger.peakHorizontalG,
                                    WalkingGate.stepsBefore(recentSteps, trigger.atNanos, config.walkingWindowMs),
                                    config.walkingWindowMs / 1000,
                                ),
                        )
                    }
                }
            }?.let { trigger ->
                nearMisses.onCrash(trigger.atNanos)
                Log.w(
                    TAG,
                    "CRASH TRIGGER: %.1f g horizontal, %.0f g/s jerk, %d ms pulse, confidence %.2f"
                        .format(
                            trigger.peakHorizontalG, trigger.jerkGPerSec,
                            trigger.pulseMs, trigger.confidence,
                        ),
                )
                _crashes.tryEmit(trigger)
            }
        }
    }

    /**
     * Gravity-removed acceleration, in preference order:
     * hardware sensor, then TYPE_GRAVITY subtraction, then gravity rotated into the
     * device frame from the rotation vector. See [LinearAccelSource].
     */
    private fun linearAcceleration(ax: Float, ay: Float, az: Float): Triple<Float, Float, Float> =
        when {
            haveLinear -> Triple(lastLinear[0], lastLinear[1], lastLinear[2])

            haveGravity -> Triple(
                ax - lastGravity[0],
                ay - lastGravity[1],
                az - lastGravity[2],
            )

            haveRotation -> {
                val g = gravityFromQuaternion(quaternion)
                Triple(ax - g[0], ay - g[1], az - g[2])
            }

            else -> Triple(0f, 0f, 0f)
        }

    private fun currentLinearSource(): LinearAccelSource = when {
        haveLinear -> LinearAccelSource.HARDWARE
        haveGravity -> LinearAccelSource.GRAVITY_SENSOR
        haveRotation -> LinearAccelSource.ROTATION_VECTOR
        else -> LinearAccelSource.UNAVAILABLE
    }

    // --- location ---

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!running) return
            latestLocation = location
            gpsBuffer.write(location.toGpsSample())
        }

        // API 29 predates the default methods on LocationListener; implementing all
        // four avoids an AbstractMethodError on minSdk devices.
        @Deprecated("Required for API 29 compatibility")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(gnssStatus: GnssStatus) {
            var used = 0
            for (i in 0 until gnssStatus.satelliteCount) {
                if (gnssStatus.usedInFix(i)) used++
            }
            satellitesUsed = used
        }
    }

    @SuppressLint("MissingPermission") // guarded by hasLocationPermission()
    private fun startLocationUpdates(h: Handler) {
        if (!hasLocationPermission()) {
            Log.w(TAG, "Location permission not granted; recording IMU only")
            return
        }
        val lm = locationManager ?: return
        runCatching {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                config.gpsMinIntervalMs,
                config.gpsMinDistanceM,
                locationListener,
                h.looper,
            )
            lm.registerGnssStatusCallback(gnssCallback, h)
        }.onFailure { Log.e(TAG, "Could not start location updates", it) }
    }

    private fun stopLocationUpdates() {
        val lm = locationManager ?: return
        runCatching { lm.removeUpdates(locationListener) }
        runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    // --- status publishing ---

    private val statusTicker = object : Runnable {
        override fun run() {
            if (!running) return
            publishStatus()
            handler?.postDelayed(this, config.statusIntervalMs)
        }
    }

    private fun publishStatus() {
        // Keep the graph near its target rate as the real IMU rate becomes known.
        val fused = fusedRate.hz
        if (fused > 0f) {
            graphStride = (fused / config.graphHz).toInt().coerceAtLeast(1)
        }

        val location = latestLocation
        val ageSeconds = location?.let {
            (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1e9
        }
        val oldest = imuBuffer.oldestNanos()
        val newest = imuBuffer.newestNanos()

        _status.value = RecorderStatus(
            isRecording = true,
            harshSpeedChanges = nearMisses.harshSpeedChanges,
            sharpSwerves = nearMisses.swerves,
            rates = SensorRates(
                accelerometerHz = accelRate.hz,
                linearAccelerationHz = linearRate.hz,
                gyroscopeHz = gyroRate.hz,
                rotationVectorHz = rotationRate.hz,
                fusedImuHz = fused,
            ),
            availability = detectAvailability(),
            gps = GpsStatus(
                providerEnabled = locationManager
                    ?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true,
                permissionGranted = hasLocationPermission(),
                hasFix = location != null && ageSeconds != null && ageSeconds < FIX_STALE_SECONDS,
                lastFixAgeSeconds = ageSeconds,
                accuracyM = location?.accuracy,
                speedMps = location?.takeIf { it.hasSpeed() }?.speed,
                bearingDeg = location?.takeIf { it.hasBearing() }?.bearing,
                satellitesUsed = satellitesUsed,
            ),
            linearAccelSource = currentLinearSource(),
            // Report the window that would actually be exported, not the ring span.
            bufferedImuSamples = if (newest != null) {
                imuBuffer.countSince(newest - windowNanos)
            } else {
                0
            },
            bufferedSeconds = if (oldest != null && newest != null) {
                ((newest - oldest) / 1e9).coerceAtMost(config.bufferSeconds.toDouble())
            } else {
                0.0
            },
            bufferedGpsFixes = gpsBuffer.size,
            currentLinearG = graph.latest(),
            clockWarning = clockWarning,
        )
    }

    private fun detectAvailability() = SensorAvailability(
        accelerometer = sensorManager.optionalSensor(Sensor.TYPE_ACCELEROMETER) != null,
        linearAcceleration = sensorManager.optionalSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null,
        gyroscope = sensorManager.optionalSensor(Sensor.TYPE_GYROSCOPE) != null,
        rotationVector = sensorManager.optionalSensor(Sensor.TYPE_ROTATION_VECTOR) != null,
        gravity = sensorManager.optionalSensor(Sensor.TYPE_GRAVITY) != null,
    )

    private fun resetSamplingState() {
        accelRate.reset()
        linearRate.reset()
        gyroRate.reset()
        rotationRate.reset()
        fusedRate.reset()
        haveLinear = false
        haveGravity = false
        haveRotation = false
        graphDecimator = 0
        graphStride = 1
        latestLocation = null
        satellitesUsed = null
        clockWarning = null
    }

    private fun SensorManager?.optionalSensor(type: Int): Sensor? = this?.getDefaultSensor(type)

    private fun Location.toGpsSample() = GpsSample(
        tNanos = elapsedRealtimeNanos,
        lat = latitude,
        lon = longitude,
        // hasSpeed()/hasBearing() matter: a fix without Doppler must stay null, not 0.
        speedMps = if (hasSpeed()) speed else null,
        bearingDeg = if (hasBearing()) bearing else null,
        accuracyM = if (hasAccuracy()) accuracy else Float.NaN,
    )

    companion object {
        private const val TAG = "CR/Recorder"

        /** Footsteps older than this can never matter to the walking check. */
        private const val STEP_MEMORY_NANOS = 10_000_000_000L
        private const val RAD_TO_DEG = 57.29578f
        private const val FIX_STALE_SECONDS = 5.0
        private const val CLOCK_SKEW_LIMIT_NANOS = 1_000_000_000L

        /** At or above this GPS speed the vehicle is moving and Road rules apply. */
        private const val MOVING_KMH = 10f
        private const val MOVING_FIX_MAX_AGE_MS = 5_000L
    }
}

/**
 * Reads a rotation-vector event into a (w, x, y, z) quaternion.
 *
 * `SensorManager.getQuaternionFromVector` writes w first, which is the order used
 * throughout this project and in the CSV format.
 */
internal fun readQuaternion(event: SensorEvent, out: FloatArray) {
    SensorManager.getQuaternionFromVector(out, event.values)
}

/**
 * Gravity expressed in the device frame, derived from a (w, x, y, z) quaternion.
 *
 * Delegates to [Quaternion.gravityInDeviceFrame]; the maths moved to :core:model in
 * Phase 2 so the pure-Kotlin synthetic generator could share it rather than keeping a
 * second copy that could drift out of agreement with this one.
 */
internal fun gravityFromQuaternion(q: FloatArray): FloatArray =
    Quaternion.gravityInDeviceFrame(q)

/** Small ring of graph points; overwritten in place so plotting allocates nothing. */
internal class MagnitudeRing(private val capacity: Int) {
    private val lock = Any()
    private val values = FloatArray(capacity)
    private var head = 0
    private var count = 0

    fun write(value: Float) = synchronized(lock) {
        values[head] = value
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun snapshot(): FloatArray = synchronized(lock) {
        val out = FloatArray(count)
        val start = if (count < capacity) 0 else head
        for (i in 0 until count) out[i] = values[(start + i) % capacity]
        out
    }

    fun latest(): Float = synchronized(lock) {
        if (count == 0) 0f else values[(head - 1 + capacity) % capacity]
    }

    fun clear() = synchronized(lock) {
        head = 0
        count = 0
    }
}
