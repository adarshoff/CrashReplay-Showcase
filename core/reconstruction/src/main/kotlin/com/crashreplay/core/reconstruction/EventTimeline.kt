package com.crashreplay.core.reconstruction

/**
 * How much to trust a reconstructed value.
 *
 * DESIGN.md's example shows only HIGH and MEDIUM; LOW exists because the honest
 * answer indoors, with no GPS and pure IMU integration, is neither of those. A
 * value the app cannot stand behind must be able to say so -- the report is
 * evidence, and overstating certainty is the one failure that would matter.
 */
enum class Confidence { HIGH, MEDIUM, LOW }

/**
 * The less confident of the two.
 *
 * Explicit because the obvious spelling is wrong: the enum is declared most-confident
 * first, so `minOf(HIGH, LOW)` returns HIGH. Written as `minOf` this silently turned
 * every confidence cap in the codebase into a no-op, and a value derived from an
 * unreliable input was reported as certain.
 */
fun Confidence.cappedBy(other: Confidence): Confidence =
    if (ordinal >= other.ordinal) this else other

/** Event types, exactly the enum in DESIGN.md. */
enum class EventType {
    HARD_BRAKE,
    HARD_ACCEL,
    SWERVE_LEFT,
    SWERVE_RIGHT,
    IMPACT,
    STOPPED,
    FALL_OVER,
}

/** Which part of the vehicle was struck. Exactly the enum in DESIGN.md. */
enum class ImpactZone { FRONT, REAR, LEFT, RIGHT, UNKNOWN }

/** How the vehicle's forward direction was established. */
/** How the phone sits on the vehicle, when that is known by design rather than measured. */
enum class DevicePlacement {
    /** Anything: a pocket, a bag, a holder. Nothing is assumed. */
    UNKNOWN,

    /** Lying flat, top edge pointing the way the vehicle travels. The Demo Mode setup. */
    FLAT_TOP_FORWARD,
}

enum class ForwardAxisSource {
    /** GPS bearing while moving faster than the threshold. Best case. */
    GPS_BEARING,

    /** Direction of the first sustained horizontal acceleration. Indoors, demo. */
    FIRST_ACCELERATION,

    /**
     * Demo Mode only: the way the phone's top edge points while it lies flat on the
     * vehicle. The demo is set up that way on purpose, so the phone's own attitude
     * sensor says which way is forward -- a measurement, where inferring it from a
     * hand push on a table proved unreliable in rehearsal.
     */
    DEVICE_PLACEMENT,

    /** Nothing usable; forward assumed to be north and everything relative to it. */
    UNKNOWN,
}

/**
 * One reconstructed event.
 *
 * [tMs] is relative to the impact, so negative means before it. Optional fields are
 * null when they do not apply rather than zero -- a `peakG` of 0 on a STOPPED event
 * would read as a measurement, and this file is the contract the LLM consumes.
 */
data class TimelineEvent(
    val tMs: Long,
    val type: EventType,
    val peakG: Float? = null,
    val yawRateDps: Float? = null,
    val speedKmh: Float? = null,
    val durationMs: Long? = null,
    val confidence: Confidence,
    /** Plain, neutral sentence describing what the data showed. */
    val note: String? = null,
    /**
     * FALL_OVER only: which side the vehicle went onto, or null when the recording
     * cannot say -- it went over forwards or backwards, or the attitude is ambiguous.
     * Null is an answer, not a gap: the replay does not choose a side for it.
     */
    val side: Side? = null,
)

/** A side of the vehicle, relative to its direction of travel. */
enum class Side { LEFT, RIGHT }

/**
 * The impact itself.
 *
 * [directionDeg] is the bearing the force **came from**, relative to vehicle forward:
 * 0 = struck head-on, 90 = struck on the right, 180 = struck from behind, 270 =
 * struck on the left. DESIGN.md's example does not define this, and the difference
 * between "where the force came from" and "where the vehicle was pushed" is a 180
 * degree error in the report, so it is pinned here and asserted in tests.
 */
data class ImpactSummary(
    val peakG: Float,
    val directionDeg: Float,
    val zone: ImpactZone,
    val confidence: Confidence,
    val deltaVKmh: Float? = null,
    /**
     * Compass bearing the vehicle was pushed towards by the collision, from the
     * earth-frame impulse; what Crash Match compares between two vehicles.
     */
    val pushBearingDeg: Float? = null,
    /**
     * Size of the collision's push as a change of speed, km/h: the horizontal
     * acceleration integrated over the pulse. Mass x this is the momentum the other
     * vehicle must have taken too (Newton's third law).
     */
    val impulseKmh: Float? = null,
)

/** One point on the reconstructed speed curve. */
data class SpeedPoint(val tMs: Long, val v: Float)

/**
 * The contract between reconstruction, the replay UI and the LLM.
 *
 * Serialised by [EventTimelineJson] to the shape in DESIGN.md.
 */
data class EventTimeline(
    val incidentId: String,
    val impactTimeMs: Long = 0,
    val gpsAvailable: Boolean,
    val impact: ImpactSummary?,
    val events: List<TimelineEvent>,
    val speedSeriesKmh: List<SpeedPoint>,
    /**
     * Limitations the reconstruction records about itself, as codes.
     *
     * Codes rather than sentences so the bilingual report can render them in the
     * reader's language -- see [TimelineNote].
     */
    val noteCodes: List<TimelineNote> = emptyList(),
    /** Not part of the DESIGN.md contract; used by the replay view. */
    val forwardAxis: ForwardAxisEstimate? = null,
    /** Not part of the DESIGN.md contract; the track the replay canvas draws. */
    val path: List<PathPoint> = emptyList(),
) {
    /** The notes in English. Derived, so it cannot drift from [noteCodes]. */
    val notes: List<String> get() = noteCodes.map { it.english() }

    fun eventsOfType(type: EventType): List<TimelineEvent> = events.filter { it.type == type }

    fun firstOfType(type: EventType): TimelineEvent? = events.firstOrNull { it.type == type }
}

data class ForwardAxisEstimate(
    val bearingDeg: Float,
    val source: ForwardAxisSource,
    val confidence: Confidence,
)
