package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.EventType
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Turns a [ReportFacts] into a finished [ReportDocument].
 *
 * Every sentence here is produced by Kotlin from an already-verified number. The
 * language model's only possible contribution is the summary paragraph in English,
 * passed in as [prose] after it has been checked -- and if it is absent, the
 * templated summary takes its place and the report is no less complete. That is the
 * test of whether the AI is doing honest work or decorative work: remove it and see
 * whether anything true disappears. Nothing does.
 */
object ReportNarrative {

    /** How :core:storage records an incident found in a trace file. */
    const val TRACE_SOURCE = "TRACE"

    fun build(
        facts: ReportFacts,
        language: ReportLanguage,
        prose: String? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ReportDocument {
        val p = ReportPhrases.of(language)
        val summary = summarySentences(facts, p)

        // Model prose is English-only by design; see ReportPhrases.
        val useProse = language == ReportLanguage.ENGLISH && !prose.isNullOrBlank()

        return ReportDocument(
            language = language,
            title = p.title,
            subtitle = p.subtitle,
            header = buildList {
                if (facts.triggerSource == TRACE_SOURCE) add(p.fromTrace)
                add(
                    p.recordedAt(
                        p.dateFormat.format(
                            Instant.ofEpochMilli(facts.recordedUtcMs).atZone(zone),
                        ),
                    ),
                )
                add(p.incidentReference(facts.incidentId))
                facts.fingerprint?.let { check ->
                    // Grouped so the 64 characters wrap on a narrow page.
                    add(p.fingerprint(check.current.chunked(16).joinToString(" "), check.status))
                }
                add(
                    facts.approximateLocation
                        ?.let { p.locationApproximate(it) }
                        ?: p.locationNone,
                )
            },
            sections = buildList {
                add(
                    ReportSection(
                        heading = p.sectionSummary,
                        paragraphs = if (useProse) listOf(prose!!.trim()) else summary,
                    ),
                )
                add(ReportSection(heading = p.sectionEvents, table = eventTable(facts, p)))
                facts.sensorRecord?.let { record ->
                    add(
                        ReportSection(
                            heading = p.sectionSensors,
                            table = ReportTable(
                                columns = listOf(p.columnMeasurement, p.columnValue),
                                rows = record.rows(p),
                            ),
                        ),
                    )
                }
                add(statementSection(facts, p))
                add(evidenceSection(facts, p))
                if (facts.notes.isNotEmpty()) {
                    add(
                        ReportSection(
                            heading = p.sectionLimits,
                            paragraphs = facts.notes.map { p.note(it) },
                        ),
                    )
                }
            },
            disclaimer = p.disclaimer,
            proseSource = if (useProse) ProseSource.MODEL else ProseSource.TEMPLATE,
        )
    }

    /**
     * The deterministic summary.
     *
     * Doubles as the fact list handed to the model: it is written from the verified
     * timeline, so a model given only these sentences cannot reach past them.
     */
    /**
     * The one sentence that counts the checked statements, or null with none.
     *
     * Kept separate so the on-device model never rewrites it: in testing it turned
     * "1 supported, 2 not supported, 0 unknown" into "two do not provide any data".
     * Counts are facts; the template states them exactly and the model leaves them alone.
     */
    fun claimsSentence(facts: ReportFacts, phrases: ReportPhrases): String? =
        facts.claims.takeIf { it.isNotEmpty() }?.let {
            phrases.claimsSummary(facts.confirmedClaims, facts.notSupportedClaims, facts.unknownClaims)
        }

    fun summarySentences(
        facts: ReportFacts,
        phrases: ReportPhrases,
        includeClaims: Boolean = true,
    ): List<String> = buildList {
        add(facts.impact?.let { phrases.impact(it.peakG, it.zone) } ?: phrases.impactNone)

        // A saved moment: no impact to time events from, so they are timed from the
        // start of the recording, and none of them is "before" or "after" anything.
        if (facts.impact == null) {
            facts.firstEvent(EventType.HARD_BRAKE)?.let { add(phrases.brakingAt(it.tMs / 1000f)) }
            facts.events
                .firstOrNull { it.type == EventType.SWERVE_LEFT || it.type == EventType.SWERVE_RIGHT }
                ?.let { add(phrases.swerveAt(it.tMs / 1000f, it.type == EventType.SWERVE_LEFT)) }
            facts.firstEvent(EventType.STOPPED)?.let { add(phrases.stoppedAt(it.tMs / 1000f)) }
        }

        facts.firstEvent(EventType.HARD_BRAKE)
            ?.takeIf { facts.impact != null && it.tMs < 0 }
            ?.let { add(phrases.braking(-it.tMs / 1000f)) }

        facts.events
            .firstOrNull {
                (it.type == EventType.SWERVE_LEFT || it.type == EventType.SWERVE_RIGHT) &&
                    facts.impact != null && it.tMs < 0
            }
            ?.let { add(phrases.swerve(-it.tMs / 1000f, it.type == EventType.SWERVE_LEFT)) }

        facts.firstEvent(EventType.FALL_OVER)?.let { add(phrases.fellOver(it.tMs / 1000f)) }

        facts.firstEvent(EventType.STOPPED)
            ?.takeIf { facts.impact != null && it.tMs >= 0 }
            ?.let { add(phrases.stopped(it.tMs / 1000f)) }

        // Speed is the number most likely to be quoted back at a rider, so how it was
        // obtained travels with it rather than being buried in a confidence column.
        val top = facts.topSpeedKmh
        when {
            top == null -> add(phrases.speedUnknown)
            facts.gpsAvailable -> add(phrases.speedMeasured(top))
            else -> add(phrases.speedInferred(top))
        }

        // Light only when the phone was not covered; the recorder drops it otherwise.
        facts.ambientLux?.let { lux ->
            add(phrases.lighting(lux.toInt(), LightLevel.of(lux)))
        }

        if (includeClaims) claimsSentence(facts, phrases)?.let { add(it) }
    }

    private fun eventTable(facts: ReportFacts, p: ReportPhrases) = ReportTable(
        columns = listOf(p.columnTime, p.columnEvent, p.columnDetail, p.columnConfidence),
        rows = facts.events.map { e ->
            listOf(
                "%+.1f s".format(Locale.ROOT, e.tMs / 1000f),
                p.eventName(e.type),
                buildList {
                    e.peakG?.let { add("${it.oneDp()} g") }
                    e.yawRateDps?.let { add("${it.zeroDp()} deg/s") }
                    e.speedKmh?.let { add("${it.zeroDp()} km/h") }
                }.joinToString(", ").ifEmpty { "-" },
                p.confidenceName(e.confidence),
            )
        },
    )

    private fun statementSection(facts: ReportFacts, p: ReportPhrases): ReportSection {
        if (facts.claims.isEmpty() && facts.transcript == null) {
            return ReportSection(p.sectionStatement, paragraphs = listOf(p.statementNone))
        }

        return ReportSection(
            heading = p.sectionStatement,
            paragraphs = listOfNotNull(facts.transcript?.let { p.transcriptHeading() }),
            quote = facts.transcript,
            table = ReportTable(
                columns = listOf(p.columnClaim, p.columnVerdict, p.columnEvidence),
                rows = facts.claims.map { result ->
                    listOf(
                        claimLabel(result.claim.type, result.claim.speedKmh, p),
                        p.statusName(result.status),
                        // Evidence strings come from ClaimVerifier and are English by
                        // construction. They are the actual reason for a verdict, so
                        // they are printed as-is rather than paraphrased away.
                        result.evidence,
                    )
                },
            ).takeIf { it.rows.isNotEmpty() },
        )
    }

    private fun claimLabel(type: ClaimType, speedKmh: Float?, p: ReportPhrases): String {
        val base = p.claimName(type)
        return if (type == ClaimType.SPEED_BELOW_X && speedKmh != null) {
            "$base (${speedKmh.zeroDp()} km/h)"
        } else {
            base
        }
    }

    private fun evidenceSection(facts: ReportFacts, p: ReportPhrases) = ReportSection(
        heading = p.sectionEvidence,
        paragraphs = buildList {
            add(if (facts.photoCount > 0) p.photos(facts.photoCount) else p.photosNone)
            facts.plates.forEach { add(p.plate(it.confirmed, it.asRead)) }
        },
    )
}
