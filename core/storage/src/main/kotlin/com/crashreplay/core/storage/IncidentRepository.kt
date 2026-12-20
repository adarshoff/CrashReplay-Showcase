package com.crashreplay.core.storage

import android.util.Log
import com.crashreplay.core.model.GRAVITY_MPS2
import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceCsv
import com.crashreplay.core.reconstruction.CrashTrigger
import com.crashreplay.core.reconstruction.DetectorConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

/** An incident plus a handle to its encrypted trace. */
data class Incident(
    val entity: IncidentEntity,
    private val store: PayloadStore,
) {
    val id: String get() = entity.id

    /** Decrypts and parses the trace. Call off the main thread. */
    fun loadTrace(): Trace =
        TraceCsv.readFromString(store.readText(store.fileFor(entity.id, entity.traceFileName)))

    /**
     * The record exactly as saved, decrypted. Shared byte for byte when the rider
     * chooses to send it, so its SHA-256 equals the fingerprint on the report.
     */
    fun rawRecordText(): String = store.readText(store.fileFor(entity.id, entity.traceFileName))

    /** Recomputes the record's fingerprint and compares it with the one saved. */
    fun fingerprintCheck(): FingerprintCheck {
        val current = Fingerprint.of(store.readText(store.fileFor(entity.id, entity.traceFileName)))
        // Older records have none: reading it fails, and the report says so.
        val saved = runCatching { store.readText(store.fileFor(entity.id, FINGERPRINT_FILE)).trim() }.getOrNull()
        return FingerprintCheck(current, saved)
    }
}

/** Beside the trace, encrypted with it: see [Fingerprint]. */
internal const val FINGERPRINT_FILE = "fingerprint.txt"

/** Header key: the impact on the wall clock, which two phones can compare. */
const val IMPACT_UTC_MS = "impact_utc_ms"

/**
 * When the impact happened on the wall clock. A file that says so (a recorded or
 * simulated trace) is believed; otherwise it is now, less how long ago the impact is
 * from the newest sample -- the save runs as soon as the post-roll is in.
 */
internal fun impactUtcMs(trigger: CrashTrigger, trace: Trace): Long =
    trace.meta[IMPACT_UTC_MS]?.toLongOrNull()
        ?: (System.currentTimeMillis() - ((trace.imu.lastOrNull()?.tNanos ?: trigger.atNanos) - trigger.atNanos) / 1_000_000)

/**
 * Saves and lists incidents: Room for metadata, [EncryptedFileStore] for payloads.
 */
class IncidentRepository(
    private val dao: IncidentDao,
    private val store: PayloadStore,
    private val ioDispatcher: CoroutineDispatcher,
) {

    fun observeAll(): Flow<List<IncidentEntity>> = dao.observeAll()

    suspend fun count(): Int = withContext(ioDispatcher) { dao.count() }

    suspend fun get(id: String): Incident? = withContext(ioDispatcher) {
        dao.getById(id)?.let { Incident(it, store) }
    }

    suspend fun all(): List<Incident> = withContext(ioDispatcher) {
        dao.getAll().map { Incident(it, store) }
    }

    /**
     * Persists the window around [trigger].
     *
     * The trace is written encrypted first and the metadata row inserted only if that
     * succeeds, so a failed write cannot leave a row pointing at a file that is
     * missing or half-written -- the incidents list would then offer evidence it
     * cannot produce.
     */
    suspend fun save(
        trigger: CrashTrigger,
        trace: Trace,
        config: DetectorConfig,
        source: TriggerSource,
        presetName: String,
        ambientLux: Float? = null,
    ): Result<Incident> = withContext(ioDispatcher) {
        runCatching {
            require(trace.imu.isNotEmpty()) { "Refusing to save an incident with no IMU data" }

            val id = UUID.randomUUID().toString()
            val fileName = TRACE_FILE

            val text = header(trigger, presetName, trace) + TraceCsv.writeToString(trace)
            store.writeText(store.fileFor(id, fileName), text)
            store.writeText(store.fileFor(id, FINGERPRINT_FILE), Fingerprint.of(text))

            val lastFix = trace.gps.lastOrNull()
            val entity = IncidentEntity(
                id = id,
                createdUtcMs = System.currentTimeMillis(),
                triggerSource = source.name,
                detectorPreset = presetName,
                impactNanos = trigger.atNanos,
                windowStartNanos = trigger.windowStartNanos(config),
                windowEndNanos = trigger.windowEndNanos(config),
                durationMs = trace.durationNanos / 1_000_000,
                peakHorizontalG = trigger.peakHorizontalG,
                peakVerticalG = trigger.peakVerticalG,
                jerkGPerSec = trigger.jerkGPerSec,
                pulseMs = trigger.pulseMs,
                speedChangeKmh = trigger.speedChangeKmh,
                orientationChangeDeg = trigger.orientationChangeDeg,
                confidence = trigger.confidence,
                hadGps = trace.gps.isNotEmpty(),
                latRounded = lastFix?.let { IncidentEntity.roundCoordinate(it.lat) },
                lonRounded = lastFix?.let { IncidentEntity.roundCoordinate(it.lon) },
                traceFileName = fileName,
                imuSampleCount = trace.imu.size,
                gpsFixCount = trace.gps.size,
                ambientLux = ambientLux,
            )

            dao.insert(entity)
            Log.i(
                TAG,
                "Saved incident $id: %.1f g peak, %.1f s, %d IMU + %d GPS".format(
                    trigger.peakHorizontalG, trace.durationSeconds,
                    trace.imu.size, trace.gps.size,
                ),
            )
            Incident(entity, store)
        }.onFailure { Log.e(TAG, "Could not save incident", it) }
    }

    /**
     * Persists [trace] as a *moment*: riding worth keeping with no impact in it -- a
     * hard brake, a swerve, a near miss. Nothing is invented to fill the crash fields:
     * no impact time, no jerk, no pulse, zero detector confidence. The replay and
     * report then describe speed, braking and swerving only, and say no impact was
     * recorded.
     */
    suspend fun saveMoment(
        trace: Trace,
        source: TriggerSource,
        presetName: String,
        ambientLux: Float? = null,
    ): Result<Incident> = withContext(ioDispatcher) {
        runCatching {
            require(trace.imu.isNotEmpty()) { "Refusing to save a moment with no IMU data" }

            val id = UUID.randomUUID().toString()
            val fileName = TRACE_FILE
            val text = buildString {
                appendLine("# crashreplay-trace v1")
                appendLine("# source=MOMENT")
                appendLine("# detector_preset=$presetName")
                appendLine("# imu_samples=${trace.imu.size}")
                appendLine("# gps_samples=${trace.gps.size}")
            } + TraceCsv.writeToString(trace)
            store.writeText(store.fileFor(id, fileName), text)
            store.writeText(store.fileFor(id, FINGERPRINT_FILE), Fingerprint.of(text))

            val lastFix = trace.gps.lastOrNull()
            val entity = IncidentEntity(
                id = id,
                createdUtcMs = System.currentTimeMillis(),
                triggerSource = source.name,
                detectorPreset = presetName,
                impactNanos = IncidentEntity.NO_IMPACT,
                windowStartNanos = trace.imu.first().tNanos,
                windowEndNanos = trace.imu.last().tNanos,
                durationMs = trace.durationNanos / 1_000_000,
                peakHorizontalG = trace.imu.maxOf { hypot(it.lax, it.lay) } / GRAVITY_MPS2,
                peakVerticalG = trace.imu.maxOf { abs(it.laz) } / GRAVITY_MPS2,
                jerkGPerSec = 0f,
                pulseMs = 0,
                speedChangeKmh = null,
                orientationChangeDeg = 0f,
                confidence = 0f,
                hadGps = trace.gps.isNotEmpty(),
                latRounded = lastFix?.let { IncidentEntity.roundCoordinate(it.lat) },
                lonRounded = lastFix?.let { IncidentEntity.roundCoordinate(it.lon) },
                traceFileName = fileName,
                imuSampleCount = trace.imu.size,
                gpsFixCount = trace.gps.size,
                ambientLux = ambientLux,
            )
            dao.insert(entity)
            Log.i(TAG, "Saved moment $id: %.1f s, %d IMU + %d GPS".format(
                trace.durationSeconds, trace.imu.size, trace.gps.size,
            ))
            Incident(entity, store)
        }.onFailure { Log.e(TAG, "Could not save moment", it) }
    }

    suspend fun delete(id: String) = withContext(ioDispatcher) {
        dao.deleteById(id)
        store.delete(id)
    }

    /** Readable provenance inside the encrypted file. `#` lines are skipped by the parser. */
    private fun header(trigger: CrashTrigger, preset: String, trace: Trace): String = buildString {
        appendLine("# crashreplay-trace v1")
        appendLine("# source=INCIDENT")
        appendLine("# detector_preset=$preset")
        appendLine("# impact_nanos=${trigger.atNanos}")
        appendLine("# $IMPACT_UTC_MS=${impactUtcMs(trigger, trace)}")
        appendLine("# peak_horizontal_g=${trigger.peakHorizontalG}")
        appendLine("# peak_vertical_g=${trigger.peakVerticalG}")
        appendLine("# jerk_g_per_s=${trigger.jerkGPerSec}")
        appendLine("# pulse_ms=${trigger.pulseMs}")
        appendLine("# confidence=${trigger.confidence}")
        appendLine("# imu_samples=${trace.imu.size}")
        appendLine("# gps_samples=${trace.gps.size}")
    }

    private companion object {
        const val TAG = "CR/Incidents"
        const val TRACE_FILE = "trace.csv"
    }
}
