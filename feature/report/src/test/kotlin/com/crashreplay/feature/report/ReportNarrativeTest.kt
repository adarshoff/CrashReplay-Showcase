package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.NoteCode
import com.crashreplay.core.reconstruction.TimelineNote
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.time.ZoneId

class ReportNarrativeTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    @Test
    fun `the fingerprint and whether it still matches head every report`() {
        val hex = "0123456789abcdef".repeat(4)
        ReportLanguage.entries.forEach { language ->
            val p = ReportPhrases.of(language)
            com.crashreplay.core.storage.FingerprintStatus.entries.forEach { status ->
                val saved = when (status) {
                    com.crashreplay.core.storage.FingerprintStatus.MATCHES -> hex
                    com.crashreplay.core.storage.FingerprintStatus.CHANGED -> "f".repeat(64)
                    com.crashreplay.core.storage.FingerprintStatus.NOT_RECORDED -> null
                }
                val check = com.crashreplay.core.storage.FingerprintCheck(hex, saved)
                assertThat(check.status).isEqualTo(status)
                val doc = ReportNarrative.build(facts().copy(fingerprint = check), language, zone = ist)
                val line = doc.header.single { "SHA-256" in it }
                assertWithMessage("%s %s", language, status).that(line)
                    .isEqualTo(p.fingerprint("0123456789abcdef 0123456789abcdef 0123456789abcdef 0123456789abcdef", status))
            }
        }
    }

    @Test
    fun `the sensor record is listed in every language`() {
        val record = SensorRecord(
            windowSeconds = 24.0f, imuSamples = 11_040, imuRateHz = 460f, gpsFixes = 0,
            peakHorizontalG = 2.4f, peakVerticalG = 0.9f, jerkGPerSec = 434f, pulseMs = 71,
            impactDirectionDeg = 353f, speedChangeKmh = null, speedAtImpactKmh = 4f,
            peakRotationDps = 119f, tiltChangeDeg = 3f, ambientLux = 96f, detectorConfidence = 0.97f,
        )
        ReportLanguage.entries.forEach { language ->
            val p = ReportPhrases.of(language)
            val doc = ReportNarrative.build(facts().copy(sensorRecord = record), language, zone = ist)
            val section = doc.sections.single { it.heading == p.sectionSensors }
            val values = section.table!!.rows.map { it[1] }
            assertWithMessage("%s", language).that(values).containsAtLeast(
                "11040 · 460 Hz", "2.4 g", "434 g/s", "71 ms", "353°", "96 lux", "0.97",
            )
            // Unknown values are left out, not printed as blanks or zeros.
            assertWithMessage("%s", language).that(section.table!!.rows.map { it[0] })
                .doesNotContain(p.sensorRow(SensorRow.SPEED_CHANGE))
        }
    }

    @Test
    fun `a saved moment times events from the recording, never from an impact`() {
        ReportLanguage.entries.forEach { language ->
            val phrases = ReportPhrases.of(language)
            val summary = ReportNarrative.summarySentences(facts(momentTimeline()), phrases)

            assertWithMessage("%s", language).that(summary).containsAtLeast(
                phrases.impactNone,
                phrases.brakingAt(18.2f),
                phrases.swerveAt(13.2f, left = true),
                phrases.stoppedAt(26.5f),
            )
            // Nothing timed against an impact that did not happen.
            assertWithMessage("%s", language).that(summary).containsNoneOf(
                phrases.braking(-18.2f),
                phrases.stopped(26.5f),
            )
        }
        val english = ReportNarrative.summarySentences(
            facts(momentTimeline()), ReportPhrases.of(ReportLanguage.ENGLISH),
        )
        english.forEach { assertThat(it).doesNotContain("the impact") }
    }

    @Test
    fun `the summary states what was recorded, in order`() {
        val doc = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)

        val summary = doc.sections.first().paragraphs
        assertThat(summary[0]).contains("4.2 g")
        assertThat(summary[0]).contains("rear")
        assertThat(summary[1]).contains("Braking was recorded 2.4 s before")
        assertThat(summary[2]).contains("left")
        assertThat(summary.last()).contains("38 km/h")
    }

    @Test
    fun `a report with no model prose is still complete`() {
        // The point of the design: remove the language model entirely and no fact is
        // lost. Only the phrasing changes.
        val withProse = ReportNarrative.build(
            facts(),
            ReportLanguage.ENGLISH,
            prose = "The data shows braking 2.4 s before an impact of 4.2 g at the rear.",
            zone = ist,
        )
        val without = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)

        assertThat(withProse.proseSource).isEqualTo(ProseSource.MODEL)
        assertThat(without.proseSource).isEqualTo(ProseSource.TEMPLATE)

        // Every section except the summary is identical, and the tables -- which carry
        // the actual numbers -- are byte-for-byte the same.
        assertThat(withProse.sections.drop(1)).isEqualTo(without.sections.drop(1))
    }

    @Test
    fun `speed without a satellite fix is labelled an estimate`() {
        val doc = ReportNarrative.build(facts(indoorTimeline()), ReportLanguage.ENGLISH, zone = ist)
        val summary = doc.sections.first().paragraphs.joinToString(" ")

        assertThat(summary).contains("estimated from motion sensors")
        assertThat(summary).contains("not a measurement")
        assertThat(summary).doesNotContain("measured by satellite")
    }

    @Test
    fun `a missing fix is stated rather than left out`() {
        val doc = ReportNarrative.build(facts(indoorTimeline()), ReportLanguage.ENGLISH, zone = ist)

        assertThat(doc.header.joinToString(" ")).contains("No satellite fix")
        assertThat(doc.sections.map { it.heading }).contains(EnglishPhrases.sectionLimits)
    }

    @Test
    fun `an unknown impact direction is never printed as a direction`() {
        val doc = ReportNarrative.build(facts(indoorTimeline()), ReportLanguage.ENGLISH, zone = ist)
        val body = doc.allText().joinToString(" ")

        // 12 degrees would read as "the front" to anyone skimming. The zone came back
        // UNKNOWN, so the sentence has to say so.
        assertThat(body).doesNotContain("contact at the front")
        assertThat(body).contains("direction not established")
    }

    @Test
    fun `the event table carries every event with its confidence`() {
        val doc = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)
        val table = doc.sections.first { it.heading == EnglishPhrases.sectionEvents }.table!!

        assertThat(table.rows).hasSize(4)
        assertThat(table.rows[0]).containsExactly("-2.4 s", "Braking", "0.6 g", "High").inOrder()
        assertThat(table.rows[1][3]).isEqualTo("Medium")
    }

    @Test
    fun `verdicts are printed with the reason that produced them`() {
        val doc = ReportNarrative.build(
            facts(
                transcript = "I braked before it hit me.",
                claims = listOf(
                    claimResult(
                        ClaimType.BRAKED_BEFORE_IMPACT,
                        ClaimStatus.CONFIRMED,
                        "Braking of 0.55 g was recorded 2.4 s before the impact.",
                    ),
                    claimResult(
                        ClaimType.WAS_STATIONARY,
                        ClaimStatus.NOT_SUPPORTED,
                        "Speed was 38.4 km/h in the second before the impact.",
                    ),
                ),
            ),
            ReportLanguage.ENGLISH,
            zone = ist,
        )

        val section = doc.sections.first { it.heading == EnglishPhrases.sectionStatement }
        assertThat(section.quote).isEqualTo("I braked before it hit me.")
        assertThat(section.table!!.rows[0][1]).isEqualTo("Supported by the data")
        assertThat(section.table.rows[0][2]).contains("2.4 s before the impact")
        assertThat(section.table.rows[1][1]).isEqualTo("Not supported by the data")
    }

    @Test
    fun `a plate says what the camera read and what the rider changed it to`() {
        val doc = ReportNarrative.build(
            facts(plates = listOf(PlateFact(confirmed = "KA01AB1234", asRead = "KAO1AB1234"))),
            ReportLanguage.ENGLISH,
            zone = ist,
        )

        val text = doc.sections.first { it.heading == EnglishPhrases.sectionEvidence }
            .paragraphs.joinToString(" ")
        assertThat(text).contains("read on this device as KAO1AB1234")
        assertThat(text).contains("corrected by the rider to KA01AB1234")
    }

    @Test
    fun `no report in any language contains a word that assigns blame`() {
        val f = facts(
            transcript = "I was stopped at the signal.",
            claims = listOf(
                claimResult(ClaimType.WAS_STATIONARY, ClaimStatus.CONFIRMED, "Speed was 0.4 km/h."),
                claimResult(ClaimType.OTHER, ClaimStatus.UNKNOWN, "This is not something the data can check."),
            ),
            plates = listOf(PlateFact("KA01AB1234", null)),
            photoCount = 3,
        )

        ReportLanguage.entries.forEach { language ->
            val doc = ReportNarrative.build(f, language, zone = ist)
            // The disclaimer is exempt: it must contain "fault" to say it determines none.
            doc.allText().forEach { line ->
                assertWithMessage("%s: %s", language, line)
                    .that(FaultLanguage.scan(line).map { it.word })
                    .isEmpty()
            }
        }
    }

    @Test
    fun `every language produces a complete report with no leftover placeholders`() {
        val f = facts(transcript = "I braked.", claims = listOf(
            claimResult(ClaimType.SPEED_BELOW_X, ClaimStatus.UNKNOWN, "No fix.", speedKmh = 30f),
        ))

        ReportLanguage.entries.forEach { language ->
            val doc = ReportNarrative.build(f, language, zone = ist)

            assertWithMessage("%s title", language).that(doc.title).isNotEmpty()
            assertWithMessage("%s disclaimer", language).that(doc.disclaimer).isNotEmpty()
            assertWithMessage("%s sections", language).that(doc.sections).hasSize(4)

            doc.allText().forEach { line ->
                // A Kotlin string template that was never substituted, or a %s left in
                // by a refactor, is the failure mode that ships a broken legal document.
                assertWithMessage("%s: %s", language, line).that(line).doesNotContain("%")
                assertWithMessage("%s: %s", language, line).that(line).doesNotContain("${'$'}{")
            }
        }
    }

    @Test
    fun `the Hindi and Tamil reports are actually in those scripts`() {
        // Guards against an English fallback slipping in unnoticed -- which, in a
        // document a rider hands to a local official, would be the whole feature
        // quietly not working.
        val hindi = ReportNarrative.build(facts(), ReportLanguage.HINDI, zone = ist)
        val tamil = ReportNarrative.build(facts(), ReportLanguage.TAMIL, zone = ist)

        assertThat(hindi.title).matches(".*\\p{IsDevanagari}.*")
        assertThat(tamil.title).matches(".*\\p{IsTamil}.*")
        assertThat(hindi.disclaimer).matches("(?s).*\\p{IsDevanagari}.*")
        assertThat(tamil.disclaimer).matches("(?s).*\\p{IsTamil}.*")
    }

    @Test
    fun `model prose is only used for English`() {
        val prose = "The data shows braking 2.4 s before an impact of 4.2 g."

        ReportLanguage.entries.filter { it != ReportLanguage.ENGLISH }.forEach { language ->
            val doc = ReportNarrative.build(facts(), language, prose = prose, zone = ist)

            assertWithMessage("%s", language).that(doc.proseSource).isEqualTo(ProseSource.TEMPLATE)
            assertWithMessage("%s", language)
                .that(doc.sections.first().paragraphs.joinToString(" "))
                .doesNotContain("The data shows braking")
        }
    }

    @Test
    fun `every event type, zone and verdict has a name in every language`() {
        // A missing branch would be a compile error; a branch returning an empty string
        // would not, and that is what this catches.
        ReportLanguage.entries.forEach { language ->
            val p = ReportPhrases.of(language)
            EventType.entries.forEach { assertThat(p.eventName(it)).isNotEmpty() }
            ImpactZone.entries.forEach { assertThat(p.zoneName(it)).isNotEmpty() }
            Confidence.entries.forEach { assertThat(p.confidenceName(it)).isNotEmpty() }
            ClaimStatus.entries.forEach { assertThat(p.statusName(it)).isNotEmpty() }
            ClaimType.entries.forEach { assertThat(p.claimName(it)).isNotEmpty() }
        }
    }

    @Test
    fun `an incident with no statement says so instead of showing an empty table`() {
        val doc = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)
        val section = doc.sections.first { it.heading == EnglishPhrases.sectionStatement }

        assertThat(section.table).isNull()
        assertThat(section.paragraphs).containsExactly(EnglishPhrases.statementNone)
    }

    @Test
    fun `the limits of the record are stated in the report's own language`() {
        // Found by reading a real PDF on a phone: the heading was Hindi and the three
        // caveats under it were English. Those sentences are what stop an estimate
        // being read as a measurement, so they are the worst ones to leave untranslated.
        val f = facts(indoorTimeline())

        val hindi = ReportNarrative.build(f, ReportLanguage.HINDI, zone = ist)
        val limits = hindi.sections.first { it.heading == HindiPhrases.sectionLimits }

        assertThat(limits.paragraphs).isNotEmpty()
        limits.paragraphs.forEach {
            assertWithMessage("untranslated: %s", it).that(it).matches("(?s).*\\p{IsDevanagari}.*")
        }
    }

    @Test
    fun `the date is written in the report's own language`() {
        // "14 September 2026" inside a Hindi sentence is a half-translated document.
        val hindi = ReportNarrative.build(facts(), ReportLanguage.HINDI, zone = ist)
        val tamil = ReportNarrative.build(facts(), ReportLanguage.TAMIL, zone = ist)

        assertThat(hindi.header[0]).matches("(?s).*\\p{IsDevanagari}.*")
        assertThat(hindi.header[0]).doesNotContain("October")
        assertThat(tamil.header[0]).matches("(?s).*\\p{IsTamil}.*")
        assertThat(tamil.header[0]).doesNotContain("October")
    }

    @Test
    fun `every note code has a sentence in every language`() {
        NoteCode.entries.forEach { code ->
            ReportLanguage.entries.forEach { language ->
                val text = ReportPhrases.of(language).note(TimelineNote(code, count = 7))
                assertWithMessage("%s / %s", language, code).that(text).isNotEmpty()
                assertWithMessage("%s / %s", language, code).that(text).doesNotContain("${'$'}{")
            }
        }
    }

    @Test
    fun `a report made from a trace file says so first, in every language`() {
        // The PDF is what leaves the phone. One made from a scripted crash that did not
        // say so on its first line would be a fabricated record.
        val scripted = facts().copy(triggerSource = ReportNarrative.TRACE_SOURCE)

        ReportLanguage.entries.forEach { language ->
            val doc = ReportNarrative.build(scripted, language, zone = ist)
            assertWithMessage("%s", language)
                .that(doc.header.first())
                .isEqualTo(ReportPhrases.of(language).fromTrace)
        }
        assertThat(ReportNarrative.build(scripted, ReportLanguage.ENGLISH, zone = ist).header.first())
            .contains("not a recording of a real event")
    }

    @Test
    fun `a report of a real incident carries no test label`() {
        val doc = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)

        assertThat(doc.header.joinToString(" ")).doesNotContain("TEST REPORT")
    }

    @Test
    fun `the recorded time is rendered in the local zone`() {
        val doc = ReportNarrative.build(facts(), ReportLanguage.ENGLISH, zone = ist)

        // 1791223380000 is 2026-10-10T14:03Z, which is 19:33 in IST.
        assertThat(doc.header[0]).isEqualTo("Recorded on 10 October 2026 at 19:33.")
    }
}
