package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimResult
import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.PathPoint
import com.crashreplay.core.reconstruction.SpeedPoint
import com.crashreplay.core.reconstruction.StatementRecord
import com.crashreplay.core.reconstruction.TimelineNote
import com.crashreplay.core.reconstruction.TimelineEvent
import com.crashreplay.core.reconstruction.cappedBy

/** A plate as the camera read it and as the rider confirmed it. */
data class PlateFact(val confirmed: String, val asRead: String?)

/**
 * Everything the report is allowed to say, and nothing else.
 *
 * This type is the boundary DESIGN.md constraint #5 draws. It is assembled from the
 * reconstruction and from stored evidence by plain Kotlin, and it is the *only* thing
 * the language model is ever shown when writing the summary. The model therefore
 * cannot introduce a fact, because it is never given the raw trace to invent one from
 * -- it can only rearrange what has already been checked.
 *
 * Every number here already carries its [Confidence] from reconstruction. Nothing is
 * promoted on the way in.
 */
data class ReportFacts(
    val incidentId: String,
    val recordedUtcMs: Long,
    val detectorPreset: String,
    val triggerSource: String,

    val gpsAvailable: Boolean,
    /** Rounded to ~1 km, as stored. Null when there was no fix. */
    val approximateLocation: String?,

    val impact: ImpactSummary?,
    val events: List<TimelineEvent>,

    val topSpeedKmh: Float?,
    val speedConfidence: Confidence,

    /**
     * The reconstructed track and speed trace, for the figures in the PDF.
     *
     * A report that only asserts "38 km/h" asks to be taken on trust. A graph beside
     * it lets a reader see the shape of the braking and judge the claim themselves,
     * which is the difference between evidence and a verdict.
     */
    val path: List<PathPoint>,
    val speedSeriesKmh: List<SpeedPoint>,

    val transcript: String?,
    val claims: List<ClaimResult>,

    val plates: List<PlateFact>,
    val photoCount: Int,

    /**
     * Limitations the reconstruction recorded about itself, as codes.
     *
     * Codes, not sentences, so the Hindi and Tamil reports can state them too. They
     * were English-only until a real report was read on a phone, where the caveat
     * "speed was estimated, not measured" appeared in English under a Hindi heading.
     */
    val notes: List<TimelineNote>,

    /** Ambient light before the impact, in lux; null when unknown or the phone was covered. */
    val ambientLux: Float? = null,

    /** The raw measurements, listed in the report; null where not built (tests). */
    val sensorRecord: SensorRecord? = null,

    /** Whether the record still matches its fingerprint from save time. */
    val fingerprint: com.crashreplay.core.storage.FingerprintCheck? = null,
) {
    val confirmedClaims: Int get() = claims.count { it.status == ClaimStatus.CONFIRMED }
    val notSupportedClaims: Int get() = claims.count { it.status == ClaimStatus.NOT_SUPPORTED }
    val unknownClaims: Int get() = claims.count { it.status == ClaimStatus.UNKNOWN }

    fun firstEvent(type: EventType): TimelineEvent? = events.firstOrNull { it.type == type }

    companion object {

        /**
         * Builds the fact sheet from a reconstructed timeline and stored evidence.
         *
         * [speedConfidence] is derived rather than asked for: without a satellite fix
         * speed is integrated from the accelerometer over a short window, and a report
         * that prints "42 km/h" from that without saying so would be the single most
         * misleading number this app could produce.
         */
        fun from(
            timeline: EventTimeline,
            recordedUtcMs: Long,
            detectorPreset: String,
            triggerSource: String,
            approximateLocation: String?,
            statement: StatementRecord?,
            plates: List<PlateFact>,
            photoCount: Int,
            ambientLux: Float? = null,
            sensorRecord: SensorRecord? = null,
            fingerprint: com.crashreplay.core.storage.FingerprintCheck? = null,
        ): ReportFacts {
            val top = timeline.speedSeriesKmh.maxByOrNull { it.v }?.v

            // A speed series exists either way; what changes is whether it was
            // measured or inferred.
            val speedConfidence = when {
                top == null -> Confidence.LOW
                timeline.gpsAvailable -> Confidence.HIGH
                else -> Confidence.LOW
            }.let { base ->
                timeline.forwardAxis?.confidence?.let { base.cappedBy(it) } ?: base
            }

            return ReportFacts(
                incidentId = timeline.incidentId,
                recordedUtcMs = recordedUtcMs,
                detectorPreset = detectorPreset,
                triggerSource = triggerSource,
                gpsAvailable = timeline.gpsAvailable,
                approximateLocation = approximateLocation,
                impact = timeline.impact,
                events = timeline.events.sortedBy { it.tMs },
                topSpeedKmh = top,
                speedConfidence = speedConfidence,
                path = timeline.path,
                speedSeriesKmh = timeline.speedSeriesKmh,
                transcript = statement?.transcript?.takeIf { it.isNotBlank() },
                claims = statement?.results.orEmpty(),
                plates = plates,
                photoCount = photoCount,
                notes = timeline.noteCodes,
                ambientLux = ambientLux,
                sensorRecord = sensorRecord,
                fingerprint = fingerprint,
            )
        }
    }
}
