package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.TimelineNote

/**
 * Every sentence the report can contain, in one language.
 *
 * **Why the regional report is templated and not translated by the model.**
 * The fault-word check in [FaultLanguage] only understands English. If a 1B-class
 * on-device model wrote the Hindi or Tamil prose, nothing would be checking it for
 * blame -- so the one safeguard DESIGN.md calls non-negotiable would be switched off
 * in exactly the version a rider is most likely to hand to a local official. Templates
 * are neutral by construction: a human wrote them once, they were reviewed once, and
 * only numbers vary.
 *
 * It is an interface rather than a map so that a missing Tamil sentence is a
 * compile error. A silent English fallback inside a legal document is worse than a
 * build failure.
 */
interface ReportPhrases {

    val language: ReportLanguage

    val title: String
    val subtitle: String

    val sectionSummary: String
    val sectionEvents: String
    val sectionStatement: String
    val sectionEvidence: String
    val sectionLimits: String

    /** The measurements table: what each sensor recorded, before any interpretation. */
    val sectionSensors: String
    val columnMeasurement: String
    val columnValue: String
    fun sensorRow(row: SensorRow): String

    /**
     * How a date is written in this language.
     *
     * Per language, because a Hindi sentence containing "14 September 2026" is only
     * half translated -- the same half-measure as the English limitations under a
     * Hindi heading.
     */
    val dateFormat: java.time.format.DateTimeFormatter

    /**
     * Stated at the top of any report made from a trace file.
     *
     * The report is the one artefact that leaves the phone. A PDF of a scripted crash
     * that did not say so on its first page would be a fabricated record.
     */
    val fromTrace: String

    fun recordedAt(dateTime: String): String
    fun incidentReference(id: String): String

    /** The record's SHA-256, and whether it still matches the one taken at save time. */
    fun fingerprint(hex: String, status: com.crashreplay.core.storage.FingerprintStatus): String
    fun locationApproximate(location: String): String
    val locationNone: String

    fun impact(peakG: Float, zone: ImpactZone): String
    val impactNone: String
    fun braking(secondsBefore: Float): String
    fun swerve(secondsBefore: Float, left: Boolean): String
    fun stopped(secondsAfter: Float): String
    fun fellOver(seconds: Float): String

    /**
     * The same events in a saved moment, where there is no impact to count from:
     * timed from the start of the recording instead.
     */
    fun brakingAt(seconds: Float): String
    fun swerveAt(seconds: Float, left: Boolean): String
    fun stoppedAt(seconds: Float): String

    fun speedMeasured(kmh: Float): String
    fun speedInferred(kmh: Float): String

    /** The light reading just before the impact, and what it is consistent with. */
    fun lighting(lux: Int, level: LightLevel): String
    val speedUnknown: String

    fun claimsSummary(confirmed: Int, notSupported: Int, unknown: Int): String
    val statementNone: String
    fun transcriptHeading(): String

    fun photos(count: Int): String
    val photosNone: String
    fun plate(confirmed: String, asRead: String?): String

    val disclaimer: String

    val columnTime: String
    val columnEvent: String
    val columnDetail: String
    val columnConfidence: String
    val columnClaim: String
    val columnVerdict: String
    val columnEvidence: String

    fun eventName(type: EventType): String
    fun zoneName(zone: ImpactZone): String
    fun confidenceName(confidence: Confidence): String
    fun statusName(status: ClaimStatus): String
    fun claimName(type: ClaimType): String

    /**
     * A limitation of the record, in this language.
     *
     * The most important sentences in the document to get right in the reader's own
     * language: they are what stops an estimate being read as a measurement.
     */
    fun note(note: TimelineNote): String

    companion object {
        fun of(language: ReportLanguage): ReportPhrases = when (language) {
            ReportLanguage.ENGLISH -> EnglishPhrases
            ReportLanguage.HINDI -> HindiPhrases
            ReportLanguage.TAMIL -> TamilPhrases
        }
    }
}

/** One decimal place, Western digits in every language, as Indian forms do. */
internal fun Float.oneDp(): String = String.format(java.util.Locale.ROOT, "%.1f", this)

internal fun Float.zeroDp(): String = String.format(java.util.Locale.ROOT, "%.0f", this)
