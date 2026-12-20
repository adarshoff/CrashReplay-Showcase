package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.TimelineNote

/**
 * The English report.
 *
 * Wording follows DESIGN.md constraint #2 exactly: "data shows", "consistent with",
 * "not supported by the data". Nothing here says a rider did anything wrong, and
 * [FaultLanguageTest] checks that by walking these strings.
 */
object EnglishPhrases : ReportPhrases {

    override val language = ReportLanguage.ENGLISH

    override val title = "Incident Report"
    override val subtitle = "Sensor evidence recorded on this device"

    override val sectionSummary = "Summary"
    override val sectionEvents = "What the sensors recorded"
    override val sectionStatement = "Rider's statement"
    override val sectionEvidence = "Evidence attached"
    override val sectionLimits = "Limits of this record"
    override val sectionSensors = "Sensor record"
    override val columnMeasurement = "Measurement"
    override val columnValue = "Value"
    override fun sensorRow(row: SensorRow) = when (row) {
        SensorRow.WINDOW -> "Recording window"
        SensorRow.MOTION_SAMPLES -> "Motion samples (accelerometer, gyroscope, rotation)"
        SensorRow.GPS_FIXES -> "GPS fixes"
        SensorRow.PEAK_HORIZONTAL -> "Peak horizontal acceleration"
        SensorRow.PEAK_VERTICAL -> "Peak vertical acceleration"
        SensorRow.JERK -> "Rate of rise (jerk)"
        SensorRow.PULSE -> "Impact pulse length"
        SensorRow.DIRECTION -> "Impact direction (0\u00b0 = front, clockwise)"
        SensorRow.SPEED_AT_IMPACT -> "Speed at impact"
        SensorRow.SPEED_CHANGE -> "Speed change across impact"
        SensorRow.ROTATION -> "Peak rotation rate (gyroscope)"
        SensorRow.TILT -> "Tilt change after impact"
        SensorRow.LIGHT -> "Ambient light (light sensor)"
        SensorRow.CONFIDENCE -> "Detector confidence (0 to 1)"
    }

    override val dateFormat: java.time.format.DateTimeFormatter =
        java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm", java.util.Locale.UK)

    override val fromTrace =
        "TEST REPORT. This incident was created by running a trace file through the " +
            "app's detector. It is not a recording of a real event."

    override fun recordedAt(dateTime: String) = "Recorded on $dateTime."
    override fun incidentReference(id: String) = "Reference: $id"

    override fun fingerprint(hex: String, status: com.crashreplay.core.storage.FingerprintStatus) =
        "Record fingerprint (SHA-256 of the raw sensor data): $hex. " + when (status) {
            com.crashreplay.core.storage.FingerprintStatus.MATCHES -> "Unchanged since it was saved."
            com.crashreplay.core.storage.FingerprintStatus.CHANGED -> "DOES NOT MATCH: the record was changed after it was saved."
            com.crashreplay.core.storage.FingerprintStatus.NOT_RECORDED -> "No fingerprint was taken when this record was saved."
        }
    override fun locationApproximate(location: String) =
        "Approximate location: $location (rounded to about one kilometre)."

    override val locationNone = "No satellite fix was available, so no location was recorded."

    override fun impact(peakG: Float, zone: ImpactZone) =
        "The data shows an impact peaking at ${peakG.oneDp()} g, " +
            "consistent with contact at the ${zoneName(zone).lowercase()}."

    override val impactNone = "No impact was detected in this recording."

    override fun braking(secondsBefore: Float) =
        "Braking was recorded ${secondsBefore.oneDp()} s before the impact."

    override fun swerve(secondsBefore: Float, left: Boolean) =
        "A change of direction to the ${if (left) "left" else "right"} was recorded " +
            "${secondsBefore.oneDp()} s before the impact."

    override fun stopped(secondsAfter: Float) =
        "The vehicle came to rest ${secondsAfter.oneDp()} s after the impact."

    override fun brakingAt(seconds: Float) =
        "Braking was recorded ${seconds.oneDp()} s into the recording."

    override fun swerveAt(seconds: Float, left: Boolean) =
        "A change of direction to the ${if (left) "left" else "right"} was recorded " +
            "${seconds.oneDp()} s into the recording."

    override fun stoppedAt(seconds: Float) =
        "The vehicle came to rest ${seconds.oneDp()} s into the recording."

    override fun fellOver(seconds: Float) =
        "A large change in orientation, consistent with the vehicle going onto its " +
            "side, was recorded at ${seconds.oneDp()} s."

    override fun speedMeasured(kmh: Float) =
        "The highest speed measured by satellite in this window was ${kmh.zeroDp()} km/h."

    override fun speedInferred(kmh: Float) =
        "Speed was estimated from motion sensors at up to ${kmh.zeroDp()} km/h. " +
            "Without a satellite fix this is an estimate, not a measurement."

    override val speedUnknown =
        "Speed could not be established from this recording."

    override fun lighting(lux: Int, level: LightLevel) =
        "Just before the impact, the phone's light sensor read $lux lux" + when (level) {
            LightLevel.DARK -> ", consistent with dark conditions."
            LightLevel.DAYLIGHT -> ", consistent with daylight."
            LightLevel.DIM -> "."
        }

    override fun claimsSummary(confirmed: Int, notSupported: Int, unknown: Int) =
        "Of the statements checked, $confirmed are supported by the recorded data, " +
            "$notSupported are not supported by the recorded data, and $unknown " +
            "cannot be checked against it."

    override val statementNone = "No spoken statement was recorded for this incident."
    override fun transcriptHeading() = "In the rider's own words"

    override fun photos(count: Int) =
        if (count == 1) "One photograph was attached on this device."
        else "$count photographs were attached on this device."

    override val photosNone = "No photographs were attached."

    override fun plate(confirmed: String, asRead: String?) = when {
        asRead == null || asRead == confirmed ->
            "A number plate was read on this device as $confirmed and confirmed by the rider."
        else ->
            "A number plate was read on this device as $asRead and corrected by the " +
                "rider to $confirmed."
    }

    override val disclaimer =
        "This report presents sensor evidence recorded by a phone and does not " +
            "determine fault. Values marked as estimates were derived from motion " +
            "sensors and carry the stated confidence. All processing happened on this " +
            "device; no data was sent anywhere."

    override val columnTime = "Time"
    override val columnEvent = "Event"
    override val columnDetail = "Detail"
    override val columnConfidence = "Confidence"
    override val columnClaim = "Statement"
    override val columnVerdict = "Against the data"
    override val columnEvidence = "Why"

    override fun eventName(type: EventType) = when (type) {
        EventType.HARD_BRAKE -> "Braking"
        EventType.HARD_ACCEL -> "Acceleration"
        EventType.SWERVE_LEFT -> "Direction change, left"
        EventType.SWERVE_RIGHT -> "Direction change, right"
        EventType.IMPACT -> "Impact"
        EventType.STOPPED -> "Came to rest"
        EventType.FALL_OVER -> "Onto its side"
    }

    override fun zoneName(zone: ImpactZone) = when (zone) {
        ImpactZone.FRONT -> "Front"
        ImpactZone.REAR -> "Rear"
        ImpactZone.LEFT -> "Left side"
        ImpactZone.RIGHT -> "Right side"
        ImpactZone.UNKNOWN -> "Direction not established"
    }

    override fun confidenceName(confidence: Confidence) = when (confidence) {
        Confidence.HIGH -> "High"
        Confidence.MEDIUM -> "Medium"
        Confidence.LOW -> "Low"
    }

    override fun statusName(status: ClaimStatus) = when (status) {
        ClaimStatus.CONFIRMED -> "Supported by the data"
        ClaimStatus.NOT_SUPPORTED -> "Not supported by the data"
        ClaimStatus.UNKNOWN -> "Data cannot say"
    }

    override fun claimName(type: ClaimType) = when (type) {
        ClaimType.BRAKED_BEFORE_IMPACT -> "Braked before the impact"
        ClaimType.WAS_STATIONARY -> "Was stationary"
        ClaimType.SPEED_BELOW_X -> "Speed was below a stated figure"
        ClaimType.SWERVED_LEFT -> "Moved to the left"
        ClaimType.SWERVED_RIGHT -> "Moved to the right"
        ClaimType.HIT_FROM_REAR -> "Struck from behind"
        ClaimType.HIT_FROM_FRONT -> "Struck from the front"
        ClaimType.HIT_FROM_SIDE -> "Struck from the side"
        ClaimType.OTHER -> "Other statement"
    }

    // The English sentences live on TimelineNote itself: the replay screen and the
    // EventTimeline JSON need them too, and neither depends on this module.
    override fun note(note: TimelineNote) = note.english()
}
