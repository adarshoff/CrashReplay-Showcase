package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimResult
import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactSummary
import com.crashreplay.core.reconstruction.NoteCode
import com.crashreplay.core.reconstruction.TimelineNote
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.SpeedPoint
import com.crashreplay.core.reconstruction.TimelineEvent

/** A rear-end collision with GPS: the case where the app can say the most. */
fun rearEndTimeline() = EventTimeline(
    incidentId = "inc_test_rear",
    impactTimeMs = 0,
    gpsAvailable = true,
    impact = ImpactSummary(
        peakG = 4.2f,
        directionDeg = 178f,
        zone = ImpactZone.REAR,
        confidence = Confidence.HIGH,
    ),
    events = listOf(
        TimelineEvent(tMs = -2400, type = EventType.HARD_BRAKE, peakG = 0.55f, confidence = Confidence.HIGH),
        TimelineEvent(tMs = -900, type = EventType.SWERVE_LEFT, yawRateDps = 48f, confidence = Confidence.MEDIUM),
        TimelineEvent(tMs = 0, type = EventType.IMPACT, peakG = 4.2f, confidence = Confidence.HIGH),
        TimelineEvent(tMs = 1200, type = EventType.STOPPED, confidence = Confidence.HIGH),
    ),
    speedSeriesKmh = listOf(
        SpeedPoint(-5000, 38.4f),
        SpeedPoint(-2000, 31.0f),
        SpeedPoint(0, 28.5f),
        SpeedPoint(1200, 0f),
    ),
    noteCodes = emptyList(),
)

/** Indoors, no fix: the case where the app has to admit what it does not know. */
fun indoorTimeline() = EventTimeline(
    incidentId = "inc_test_indoor",
    impactTimeMs = 0,
    gpsAvailable = false,
    impact = ImpactSummary(
        peakG = 1.9f,
        directionDeg = 12f,
        zone = ImpactZone.UNKNOWN,
        confidence = Confidence.LOW,
    ),
    events = listOf(
        TimelineEvent(tMs = 0, type = EventType.IMPACT, peakG = 1.9f, confidence = Confidence.MEDIUM),
    ),
    speedSeriesKmh = listOf(SpeedPoint(-1000, 6.1f), SpeedPoint(0, 5.2f)),
    noteCodes = listOf(TimelineNote(NoteCode.SPEED_FROM_IMU_NO_FIX)),
)

/** A saved moment: riding with braking and a swerve, and no impact at all. */
fun momentTimeline() = EventTimeline(
    incidentId = "inc_test_moment",
    impactTimeMs = 0,
    gpsAvailable = true,
    impact = null,
    events = listOf(
        TimelineEvent(tMs = 13_200, type = EventType.SWERVE_LEFT, yawRateDps = 25f, confidence = Confidence.MEDIUM),
        TimelineEvent(tMs = 18_200, type = EventType.HARD_BRAKE, peakG = 0.5f, confidence = Confidence.HIGH),
        TimelineEvent(tMs = 26_500, type = EventType.STOPPED, confidence = Confidence.HIGH),
    ),
    speedSeriesKmh = listOf(SpeedPoint(0, 20f), SpeedPoint(12_000, 50f), SpeedPoint(28_000, 0f)),
    noteCodes = emptyList(),
)

fun facts(
    timeline: EventTimeline = rearEndTimeline(),
    transcript: String? = null,
    claims: List<ClaimResult> = emptyList(),
    plates: List<PlateFact> = emptyList(),
    photoCount: Int = 0,
) = ReportFacts(
    incidentId = timeline.incidentId,
    // 2026-10-10T19:33+05:30, the finale weekend. Fixed so formatted output is assertable.
    recordedUtcMs = 1_791_640_980_000L,
    detectorPreset = "ROAD",
    triggerSource = "AUTOMATIC",
    gpsAvailable = timeline.gpsAvailable,
    approximateLocation = if (timeline.gpsAvailable) "12.97 N, 77.59 E" else null,
    impact = timeline.impact,
    events = timeline.events,
    topSpeedKmh = timeline.speedSeriesKmh.maxByOrNull { it.v }?.v,
    speedConfidence = if (timeline.gpsAvailable) Confidence.HIGH else Confidence.LOW,
    path = timeline.path,
    speedSeriesKmh = timeline.speedSeriesKmh,
    transcript = transcript,
    claims = claims,
    plates = plates,
    photoCount = photoCount,
    notes = timeline.noteCodes,
)

fun claimResult(
    type: ClaimType,
    status: ClaimStatus,
    evidence: String,
    speedKmh: Float? = null,
) = ClaimResult(Claim(type, speedKmh = speedKmh), status, evidence)
