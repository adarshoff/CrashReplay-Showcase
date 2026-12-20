package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.NoteCode
import com.crashreplay.core.reconstruction.TimelineNote

/**
 * The Tamil report.
 *
 * Written by hand rather than produced by the model, for the reason set out in
 * [ReportPhrases]. Neutral by construction: only numbers vary.
 *
 * NOTE: reviewed against the English source for meaning, but not yet read by a native
 * speaker. That review is on the pre-demo list in docs/decisions.md.
 */
object TamilPhrases : ReportPhrases {

    override val language = ReportLanguage.TAMIL

    override val title = "விபத்து அறிக்கை"
    override val subtitle = "இந்தச் சாதனத்தில் பதிவான சென்சார் சான்று"

    override val sectionSummary = "சுருக்கம்"
    override val sectionEvents = "சென்சார்கள் பதிவு செய்தவை"
    override val sectionStatement = "ஓட்டுநரின் வாக்குமூலம்"
    override val sectionEvidence = "இணைக்கப்பட்ட சான்றுகள்"
    override val sectionLimits = "இந்தப் பதிவின் எல்லைகள்"
    override val sectionSensors = "சென்சார் பதிவு"
    override val columnMeasurement = "அளவீடு"
    override val columnValue = "மதிப்பு"
    override fun sensorRow(row: SensorRow) = when (row) {
        SensorRow.WINDOW -> "பதிவு காலம்"
        SensorRow.MOTION_SAMPLES -> "இயக்க மாதிரிகள் (முடுக்கமானி, கைரோஸ்கோப், சுழற்சி)"
        SensorRow.GPS_FIXES -> "ஜிபிஎஸ் நிலைகள்"
        SensorRow.PEAK_HORIZONTAL -> "அதிகபட்ச கிடைமட்ட முடுக்கம்"
        SensorRow.PEAK_VERTICAL -> "அதிகபட்ச செங்குத்து முடுக்கம்"
        SensorRow.JERK -> "உயர்வு வீதம் (ஜெர்க்)"
        SensorRow.PULSE -> "மோதல் துடிப்பு நீளம்"
        SensorRow.DIRECTION -> "மோதல் திசை (0\u00b0 = முன், கடிகாரத் திசை)"
        SensorRow.SPEED_AT_IMPACT -> "மோதலின் போது வேகம்"
        SensorRow.SPEED_CHANGE -> "மோதலில் வேக மாற்றம்"
        SensorRow.ROTATION -> "அதிகபட்ச சுழற்சி வீதம் (கைரோஸ்கோப்)"
        SensorRow.TILT -> "மோதலுக்குப் பின் சாய்வு மாற்றம்"
        SensorRow.LIGHT -> "சுற்றுப்புற ஒளி (ஒளி சென்சார்)"
        SensorRow.CONFIDENCE -> "கண்டறிதல் நம்பிக்கை (0 முதல் 1)"
    }

    override val dateFormat: java.time.format.DateTimeFormatter =
        java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", java.util.Locale.forLanguageTag("ta-IN"))

    override val fromTrace =
        "சோதனை அறிக்கை. இந்த நிகழ்வு ஒரு ட்ரேஸ் கோப்பை செயலியின் கண்டறிவியில் இயக்கி " +
            "உருவாக்கப்பட்டது. இது உண்மையான நிகழ்வின் பதிவு அல்ல."

    override fun recordedAt(dateTime: String) = "$dateTime அன்று பதிவு செய்யப்பட்டது."
    override fun incidentReference(id: String) = "குறிப்பு எண்: $id"

    override fun fingerprint(hex: String, status: com.crashreplay.core.storage.FingerprintStatus) =
        "பதிவு கைரேகை (மூல சென்சார் தரவின் SHA-256): $hex. " + when (status) {
            com.crashreplay.core.storage.FingerprintStatus.MATCHES -> "சேமிக்கப்பட்டதிலிருந்து மாறவில்லை."
            com.crashreplay.core.storage.FingerprintStatus.CHANGED -> "பொருந்தவில்லை: சேமித்த பிறகு பதிவு மாற்றப்பட்டது."
            com.crashreplay.core.storage.FingerprintStatus.NOT_RECORDED -> "இந்தப் பதிவு சேமிக்கப்பட்டபோது கைரேகை எடுக்கப்படவில்லை."
        }
    override fun locationApproximate(location: String) =
        "தோராயமான இடம்: $location (சுமார் ஒரு கிலோமீட்டர் அளவில் வட்டமிடப்பட்டது)."

    override val locationNone =
        "செயற்கைக்கோள் சமிக்ஞை கிடைக்கவில்லை, எனவே இடம் பதிவாகவில்லை."

    /** Locative form, which the table label [zoneName] cannot supply. */
    private fun zoneLocative(zone: ImpactZone) = when (zone) {
        ImpactZone.FRONT -> "முன்பகுதியில்"
        ImpactZone.REAR -> "பின்பகுதியில்"
        ImpactZone.LEFT -> "இடதுபுறத்தில்"
        ImpactZone.RIGHT -> "வலதுபுறத்தில்"
        ImpactZone.UNKNOWN -> "திசை உறுதிசெய்யப்படாத ஒரு பகுதியில்"
    }

    override fun impact(peakG: Float, zone: ImpactZone) =
        "தரவு ${peakG.oneDp()} g வரை உயர்ந்த தாக்கத்தைக் காட்டுகிறது; இது " +
            "${zoneLocative(zone)} ஏற்பட்ட மோதலுடன் ஒத்துப்போகிறது."

    override val impactNone = "இந்தப் பதிவில் எந்த மோதலும் கண்டறியப்படவில்லை."

    override fun braking(secondsBefore: Float) =
        "மோதலுக்கு ${secondsBefore.oneDp()} வினாடிகளுக்கு முன் பிரேக் " +
            "பயன்படுத்தியது பதிவாகியுள்ளது."

    override fun swerve(secondsBefore: Float, left: Boolean) =
        "மோதலுக்கு ${secondsBefore.oneDp()} வினாடிகளுக்கு முன் " +
            "${if (left) "இடதுபுறமாக" else "வலதுபுறமாக"} திசை மாற்றம் பதிவாகியுள்ளது."

    override fun stopped(secondsAfter: Float) =
        "மோதலுக்கு ${secondsAfter.oneDp()} வினாடிகளுக்குப் பிறகு வாகனம் நின்றது."

    override fun brakingAt(seconds: Float) =
        "பதிவின் ${seconds.oneDp()} வினாடியில் பிரேக் பயன்படுத்தியது பதிவாகியுள்ளது."

    override fun swerveAt(seconds: Float, left: Boolean) =
        "பதிவின் ${seconds.oneDp()} வினாடியில் " +
            "${if (left) "இடதுபுறமாக" else "வலதுபுறமாக"} திசை மாற்றம் பதிவாகியுள்ளது."

    override fun stoppedAt(seconds: Float) =
        "பதிவின் ${seconds.oneDp()} வினாடியில் வாகனம் நின்றது."

    override fun fellOver(seconds: Float) =
        "${seconds.oneDp()} வினாடியில் நிலையில் பெரிய மாற்றம் பதிவானது; இது வாகனம் " +
            "ஒருபக்கமாகச் சாய்ந்ததுடன் ஒத்துப்போகிறது."

    override fun speedMeasured(kmh: Float) =
        "இந்தக் காலஅளவில் செயற்கைக்கோள் மூலம் அளவிடப்பட்ட அதிகபட்ச வேகம் " +
            "${kmh.zeroDp()} கி.மீ/மணி."

    override fun lighting(lux: Int, level: LightLevel) =
        "மோதலுக்கு சற்று முன் தொலைபேசியின் ஒளி உணரி $lux லக்ஸ் பதிவு செய்தது" + when (level) {
            LightLevel.DARK -> ", இது இருண்ட சூழலுடன் ஒத்துப்போகிறது."
            LightLevel.DAYLIGHT -> ", இது பகல் வெளிச்சத்துடன் ஒத்துப்போகிறது."
            LightLevel.DIM -> "."
        }

    override fun speedInferred(kmh: Float) =
        "இயக்கச் சென்சார்களில் இருந்து வேகம் ${kmh.zeroDp()} கி.மீ/மணி வரை " +
            "மதிப்பிடப்பட்டது. செயற்கைக்கோள் சமிக்ஞை இல்லாமல் இது ஒரு மதிப்பீடே, " +
            "அளவீடு அல்ல."

    override val speedUnknown = "இந்தப் பதிவிலிருந்து வேகத்தை உறுதிசெய்ய முடியவில்லை."

    override fun claimsSummary(confirmed: Int, notSupported: Int, unknown: Int) =
        "சரிபார்க்கப்பட்ட கூற்றுகளில் $confirmed பதிவான தரவால் ஆதரிக்கப்படுகின்றன, " +
            "$notSupported பதிவான தரவால் ஆதரிக்கப்படவில்லை, $unknown கூற்றுகளை " +
            "இந்தத் தரவைக் கொண்டு சரிபார்க்க முடியாது."

    override val statementNone =
        "இந்த விபத்துக்கு வாய்மொழி வாக்குமூலம் எதுவும் பதிவு செய்யப்படவில்லை."

    override fun transcriptHeading() = "ஓட்டுநரின் சொந்த வார்த்தைகளில்"

    override fun photos(count: Int) =
        if (count == 1) "ஒரு புகைப்படம் இந்தச் சாதனத்தில் இணைக்கப்பட்டது."
        else "$count புகைப்படங்கள் இந்தச் சாதனத்தில் இணைக்கப்பட்டன."

    override val photosNone = "புகைப்படம் எதுவும் இணைக்கப்படவில்லை."

    override fun plate(confirmed: String, asRead: String?) = when {
        asRead == null || asRead == confirmed ->
            "பதிவு எண் இந்தச் சாதனத்தில் $confirmed என வாசிக்கப்பட்டு ஓட்டுநரால் " +
                "உறுதிசெய்யப்பட்டது."
        else ->
            "பதிவு எண் இந்தச் சாதனத்தில் $asRead என வாசிக்கப்பட்டு ஓட்டுநரால் " +
                "$confirmed என திருத்தப்பட்டது."
    }

    override val disclaimer =
        "இந்த அறிக்கை ஒரு தொலைபேசியால் பதிவு செய்யப்பட்ட சென்சார் சான்றுகளை " +
            "முன்வைக்கிறது; யார் மீது தவறு என்பதை இது தீர்மானிக்கவில்லை. மதிப்பீடு எனக் " +
            "குறிக்கப்பட்ட மதிப்புகள் இயக்கச் சென்சார்களிலிருந்து பெறப்பட்டவை; " +
            "அவற்றுடன் குறிப்பிடப்பட்ட நம்பகத்தன்மை பொருந்தும். அனைத்துச் செயலாக்கமும் " +
            "இந்தச் சாதனத்திலேயே நடந்தது; எந்தத் தரவும் வெளியே அனுப்பப்படவில்லை."

    override val columnTime = "நேரம்"
    override val columnEvent = "நிகழ்வு"
    override val columnDetail = "விவரம்"
    override val columnConfidence = "நம்பகத்தன்மை"
    override val columnClaim = "கூற்று"
    override val columnVerdict = "தரவின்படி"
    override val columnEvidence = "காரணம்"

    override fun eventName(type: EventType) = when (type) {
        EventType.HARD_BRAKE -> "பிரேக்"
        EventType.HARD_ACCEL -> "முடுக்கம்"
        EventType.SWERVE_LEFT -> "திசை மாற்றம், இடது"
        EventType.SWERVE_RIGHT -> "திசை மாற்றம், வலது"
        EventType.IMPACT -> "மோதல்"
        EventType.STOPPED -> "நின்றது"
        EventType.FALL_OVER -> "ஒருபக்கமாகச் சாய்ந்தது"
    }

    override fun zoneName(zone: ImpactZone) = when (zone) {
        ImpactZone.FRONT -> "முன்பகுதி"
        ImpactZone.REAR -> "பின்பகுதி"
        ImpactZone.LEFT -> "இடதுபுறம்"
        ImpactZone.RIGHT -> "வலதுபுறம்"
        ImpactZone.UNKNOWN -> "திசை உறுதிசெய்யப்படவில்லை"
    }

    override fun confidenceName(confidence: Confidence) = when (confidence) {
        Confidence.HIGH -> "உயர்"
        Confidence.MEDIUM -> "நடுத்தரம்"
        Confidence.LOW -> "குறைவு"
    }

    override fun statusName(status: ClaimStatus) = when (status) {
        ClaimStatus.CONFIRMED -> "தரவால் ஆதரிக்கப்படுகிறது"
        ClaimStatus.NOT_SUPPORTED -> "தரவால் ஆதரிக்கப்படவில்லை"
        ClaimStatus.UNKNOWN -> "தரவு கூற முடியாது"
    }

    override fun claimName(type: ClaimType) = when (type) {
        ClaimType.BRAKED_BEFORE_IMPACT -> "மோதலுக்கு முன் பிரேக் பயன்படுத்தியது"
        ClaimType.WAS_STATIONARY -> "வாகனம் நின்றிருந்தது"
        ClaimType.SPEED_BELOW_X -> "வேகம் கூறப்பட்ட அளவுக்குக் கீழே இருந்தது"
        ClaimType.SWERVED_LEFT -> "இடதுபுறமாக நகர்ந்தது"
        ClaimType.SWERVED_RIGHT -> "வலதுபுறமாக நகர்ந்தது"
        ClaimType.HIT_FROM_REAR -> "பின்னால் இருந்து மோதப்பட்டது"
        ClaimType.HIT_FROM_FRONT -> "முன்னால் இருந்து மோதப்பட்டது"
        ClaimType.HIT_FROM_SIDE -> "பக்கவாட்டில் இருந்து மோதப்பட்டது"
        ClaimType.OTHER -> "பிற கூற்று"
    }

    override fun note(note: TimelineNote) = when (note.code) {
        NoteCode.NO_MOTION_DATA ->
            "இந்த விபத்துக்கு இயக்கத் தரவு எதுவும் பதிவாகவில்லை."

        NoteCode.BEARING_FROM_GPS ->
            "பயண திசை GPS பேரிங்கிலிருந்து பெறப்பட்டது."

        NoteCode.BEARING_FROM_PLACEMENT ->
            "டெமோ பயன்முறை: பயண திசை தொலைபேசி வைக்கப்பட்ட விதத்திலிருந்து " +
                "எடுக்கப்பட்டது (தட்டையாக, மேல் விளிம்பு முன்னோக்கி)."

        NoteCode.BEARING_FROM_ACCELERATION ->
            "GPS பேரிங் கிடைக்கவில்லை; பயண திசை முதல் தொடர்ச்சியான " +
                "முடுக்கத்திலிருந்து மதிப்பிடப்பட்டது."

        NoteCode.BEARING_UNKNOWN ->
            "பயண திசையை உறுதிசெய்ய முடியவில்லை; எனவே மோதல் திசை " +
                "தெரிவிக்கப்படவில்லை."

        NoteCode.SPEED_FROM_IMU_NO_FIX ->
            "இந்தக் காலஅளவில் GPS சமிக்ஞை இல்லை; வேகம் ஓய்வில் இருந்து " +
                "தொடங்கி இயக்கச் சென்சார்களில் இருந்து மதிப்பிடப்பட்டது."

        NoteCode.SPEED_ZEROED_WHEN_STILL ->
            "சாதனம் அசைவின்றி இருந்த ${note.count ?: 0} புள்ளிகளில் வேகம் " +
                "சுப்பியமாக் குறைக்கப்பட்டது."
    }
}
