package com.crashreplay.feature.report

import com.crashreplay.core.model.Trace
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.core.storage.isMoment
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The raw measurements behind the report, listed rather than summarised.
 *
 * Everything an assessor would ask for before trusting the summary: how much data
 * there is and at what rate, and what the detector actually measured. Every value is
 * a reading or a direct calculation from readings; nothing here is the model's.
 */
data class SensorRecord(
    val windowSeconds: Float,
    val imuSamples: Int,
    val imuRateHz: Float,
    val gpsFixes: Int,
    val peakHorizontalG: Float?,
    val peakVerticalG: Float?,
    val jerkGPerSec: Float?,
    val pulseMs: Long?,
    val impactDirectionDeg: Float?,
    val speedChangeKmh: Float?,
    val speedAtImpactKmh: Float?,
    val peakRotationDps: Float,
    val tiltChangeDeg: Float?,
    val ambientLux: Float?,
    val detectorConfidence: Float?,
) {
    companion object {
        fun from(entity: IncidentEntity, trace: Trace, timeline: EventTimeline): SensorRecord {
            val crash = !entity.isMoment
            val peakRotation = trace.imu.maxOfOrNull {
                sqrt(it.gx * it.gx + it.gy * it.gy + it.gz * it.gz)
            }?.times(RAD_TO_DEG) ?: 0f
            return SensorRecord(
                windowSeconds = trace.durationSeconds.toFloat(),
                imuSamples = trace.imu.size,
                imuRateHz = trace.imuRateHz.toFloat(),
                gpsFixes = trace.gps.size,
                peakHorizontalG = entity.peakHorizontalG,
                peakVerticalG = entity.peakVerticalG,
                jerkGPerSec = entity.jerkGPerSec.takeIf { crash },
                pulseMs = entity.pulseMs.takeIf { crash },
                impactDirectionDeg = timeline.impact?.directionDeg,
                speedChangeKmh = timeline.impact?.deltaVKmh ?: entity.speedChangeKmh,
                speedAtImpactKmh = timeline.impact?.let {
                    timeline.speedSeriesKmh.minByOrNull { p -> abs(p.tMs) }?.v
                },
                peakRotationDps = peakRotation,
                tiltChangeDeg = entity.orientationChangeDeg.takeIf { crash },
                ambientLux = entity.ambientLux,
                detectorConfidence = entity.confidence.takeIf { crash },
            )
        }

        private const val RAD_TO_DEG = (180.0 / Math.PI).toFloat()
    }
}

/** The rows of the sensor-record table, labelled in [p]'s language. */
internal fun SensorRecord.rows(p: ReportPhrases): List<List<String>> = buildList {
    fun row(key: SensorRow, value: String?) {
        if (value != null) add(listOf(p.sensorRow(key), value))
    }
    row(SensorRow.WINDOW, "${windowSeconds.oneDp()} s")
    row(SensorRow.MOTION_SAMPLES, "$imuSamples \u00b7 ${imuRateHz.zeroDp()} Hz")
    row(SensorRow.GPS_FIXES, gpsFixes.toString())
    row(SensorRow.PEAK_HORIZONTAL, peakHorizontalG?.let { "${it.oneDp()} g" })
    row(SensorRow.PEAK_VERTICAL, peakVerticalG?.let { "${it.oneDp()} g" })
    row(SensorRow.JERK, jerkGPerSec?.let { "${it.zeroDp()} g/s" })
    row(SensorRow.PULSE, pulseMs?.let { "$it ms" })
    row(SensorRow.DIRECTION, impactDirectionDeg?.let { "${it.zeroDp()}\u00b0" })
    row(SensorRow.SPEED_AT_IMPACT, speedAtImpactKmh?.let { "${it.zeroDp()} km/h" })
    row(SensorRow.SPEED_CHANGE, speedChangeKmh?.let { "${it.oneDp()} km/h" })
    row(SensorRow.ROTATION, "${peakRotationDps.zeroDp()} \u00b0/s")
    row(SensorRow.TILT, tiltChangeDeg?.let { "${it.zeroDp()}\u00b0" })
    row(SensorRow.LIGHT, ambientLux?.let { "${it.zeroDp()} lux" })
    row(SensorRow.CONFIDENCE, detectorConfidence?.let { "%.2f".format(java.util.Locale.ROOT, it) })
}

enum class SensorRow {
    WINDOW, MOTION_SAMPLES, GPS_FIXES, PEAK_HORIZONTAL, PEAK_VERTICAL, JERK, PULSE,
    DIRECTION, SPEED_AT_IMPACT, SPEED_CHANGE, ROTATION, TILT, LIGHT, CONFIDENCE,
}
