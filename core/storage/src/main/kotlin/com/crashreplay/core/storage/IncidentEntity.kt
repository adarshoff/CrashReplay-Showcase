package com.crashreplay.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey

/** How an incident came to be saved. */
enum class TriggerSource {
    AUTO,
    MANUAL,

    /**
     * Found by running a trace file through the detector, not by riding.
     *
     * Kept distinct all the way to the report: a scripted crash must never be
     * mistaken for a real one, least of all in a PDF that could be handed to someone.
     */
    TRACE,
}

/**
 * Metadata for one saved incident.
 *
 * **Deliberately holds nothing sensitive.** The Room database itself is not
 * encrypted, so precise coordinates, raw sensor values and anything else that could
 * identify a place or a person live only inside the encrypted trace file. What is
 * stored here is limited to what the incidents list needs to render, plus a
 * *rounded* location at [COORDINATE_DECIMALS] decimal places -- roughly a kilometre,
 * enough to say "which trip was this" and not enough to say where someone was.
 *
 * That is a cheaper and more honest arrangement than encrypting the database too:
 * there is no key ceremony on the metadata path, and the privacy boundary is visible
 * in the schema rather than buried in a config flag.
 */
@Entity(tableName = "incidents")
data class IncidentEntity(
    @PrimaryKey val id: String,

    val createdUtcMs: Long,
    val triggerSource: String,
    val detectorPreset: String,

    /**
     * Impact time on the monotonic clock the trace uses, or [NO_IMPACT] for a saved
     * moment -- read it with [impactOrNull], never directly.
     */
    val impactNanos: Long,
    val windowStartNanos: Long,
    val windowEndNanos: Long,
    val durationMs: Long,

    val peakHorizontalG: Float,
    val peakVerticalG: Float,
    val jerkGPerSec: Float,
    val pulseMs: Long,
    val speedChangeKmh: Float?,
    val orientationChangeDeg: Float,
    val confidence: Float,

    val hadGps: Boolean,
    /** Coarse only -- see the class comment. Null when there was no fix. */
    val latRounded: Double?,
    val lonRounded: Double?,

    /** File name inside the encrypted incident directory. */
    val traceFileName: String,
    val imuSampleCount: Int,
    val gpsFixCount: Int,

    /**
     * Ambient light just before the impact, in lux, from the phone's light sensor.
     * Null when there was no reading or the proximity sensor said the phone was
     * covered (a phone in a pocket reads "dark" at noon).
     */
    val ambientLux: Float? = null,
) {
    companion object {
        /**
         * [impactNanos] of a moment the rider saved with nothing hit: braking, a swerve,
         * a near miss. A sentinel rather than a nullable column, so no migration; the
         * monotonic clock never reads below zero.
         */
        const val NO_IMPACT = -1L

        /** 2 dp is about 1.1 km of latitude. */
        const val COORDINATE_DECIMALS = 2

        fun roundCoordinate(value: Double): Double {
            val factor = Math.pow(10.0, COORDINATE_DECIMALS.toDouble())
            return Math.round(value * factor) / factor
        }
    }
}
