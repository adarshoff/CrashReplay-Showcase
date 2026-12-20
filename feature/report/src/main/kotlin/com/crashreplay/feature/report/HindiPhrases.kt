package com.crashreplay.feature.report

import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.NoteCode
import com.crashreplay.core.reconstruction.TimelineNote

/**
 * The Hindi report.
 *
 * Written by hand rather than produced by the model, for the reason set out in
 * [ReportPhrases]. Neutral by construction: only numbers vary.
 *
 * NOTE: reviewed against the English source for meaning, but not yet read by a native
 * speaker. That review is on the pre-demo list in docs/decisions.md.
 */
object HindiPhrases : ReportPhrases {

    override val language = ReportLanguage.HINDI

    override val title = "घटना रिपोर्ट"
    override val subtitle = "इसी डिवाइस पर दर्ज सेंसर साक्ष्य"

    override val sectionSummary = "सारांश"
    override val sectionEvents = "सेंसर ने क्या दर्ज किया"
    override val sectionStatement = "चालक का बयान"
    override val sectionEvidence = "संलग्न साक्ष्य"
    override val sectionLimits = "इस रिकॉर्ड की सीमाएँ"
    override val sectionSensors = "सेंसर रिकॉर्ड"
    override val columnMeasurement = "माप"
    override val columnValue = "मान"
    override fun sensorRow(row: SensorRow) = when (row) {
        SensorRow.WINDOW -> "रिकॉर्डिंग अवधि"
        SensorRow.MOTION_SAMPLES -> "गति नमूने (एक्सेलेरोमीटर, जाइरोस्कोप, घूर्णन)"
        SensorRow.GPS_FIXES -> "जीपीएस फ़िक्स"
        SensorRow.PEAK_HORIZONTAL -> "अधिकतम क्षैतिज त्वरण"
        SensorRow.PEAK_VERTICAL -> "अधिकतम ऊर्ध्वाधर त्वरण"
        SensorRow.JERK -> "वृद्धि की दर (जर्क)"
        SensorRow.PULSE -> "टक्कर पल्स की अवधि"
        SensorRow.DIRECTION -> "टक्कर की दिशा (0\u00b0 = आगे, दक्षिणावर्त)"
        SensorRow.SPEED_AT_IMPACT -> "टक्कर के समय गति"
        SensorRow.SPEED_CHANGE -> "टक्कर में गति परिवर्तन"
        SensorRow.ROTATION -> "अधिकतम घूर्णन दर (जाइरोस्कोप)"
        SensorRow.TILT -> "टक्कर के बाद झुकाव परिवर्तन"
        SensorRow.LIGHT -> "परिवेश प्रकाश (लाइट सेंसर)"
        SensorRow.CONFIDENCE -> "डिटेक्टर विश्वास (0 से 1)"
    }

    override val dateFormat: java.time.format.DateTimeFormatter =
        java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", java.util.Locale.forLanguageTag("hi-IN"))

    override val fromTrace =
        "परीक्षण रिपोर्ट। यह घटना एक ट्रेस फ़ाइल को ऐप के डिटेक्टर से चलाकर बनाई गई है। " +
            "यह किसी वास्तविक घटना की रिकॉर्डिंग नहीं है।"

    override fun recordedAt(dateTime: String) = "$dateTime पर दर्ज किया गया।"
    override fun incidentReference(id: String) = "संदर्भ: $id"

    override fun fingerprint(hex: String, status: com.crashreplay.core.storage.FingerprintStatus) =
        "रिकॉर्ड फ़िंगरप्रिंट (कच्चे सेंसर डेटा का SHA-256): $hex. " + when (status) {
            com.crashreplay.core.storage.FingerprintStatus.MATCHES -> "सहेजे जाने के बाद से अपरिवर्तित।"
            com.crashreplay.core.storage.FingerprintStatus.CHANGED -> "मेल नहीं खाता: सहेजे जाने के बाद रिकॉर्ड बदला गया।"
            com.crashreplay.core.storage.FingerprintStatus.NOT_RECORDED -> "इस रिकॉर्ड को सहेजते समय फ़िंगरप्रिंट नहीं लिया गया था।"
        }
    override fun locationApproximate(location: String) =
        "अनुमानित स्थान: $location (लगभग एक किलोमीटर तक पूर्णांकित)।"

    override val locationNone =
        "सैटेलाइट सिग्नल उपलब्ध नहीं था, इसलिए कोई स्थान दर्ज नहीं हुआ।"

    /** Locative form, which the table label [zoneName] cannot supply. */
    private fun zoneLocative(zone: ImpactZone) = when (zone) {
        ImpactZone.FRONT -> "आगे के हिस्से में"
        ImpactZone.REAR -> "पीछे के हिस्से में"
        ImpactZone.LEFT -> "बाईं ओर"
        ImpactZone.RIGHT -> "दाईं ओर"
        ImpactZone.UNKNOWN -> "एक ऐसे हिस्से में जिसकी दिशा तय नहीं हो सकी"
    }

    override fun impact(peakG: Float, zone: ImpactZone) =
        "डेटा ${peakG.oneDp()} g तक का प्रभाव दिखाता है, जो ${zoneLocative(zone)} " +
            "टक्कर के अनुरूप है।"

    override val impactNone = "इस रिकॉर्डिंग में कोई टक्कर नहीं पाई गई।"

    override fun braking(secondsBefore: Float) =
        "टक्कर से ${secondsBefore.oneDp()} सेकंड पहले ब्रेक लगाना दर्ज हुआ।"

    override fun swerve(secondsBefore: Float, left: Boolean) =
        "टक्कर से ${secondsBefore.oneDp()} सेकंड पहले ${if (left) "बाईं" else "दाईं"} " +
            "ओर दिशा परिवर्तन दर्ज हुआ।"

    override fun stopped(secondsAfter: Float) =
        "वाहन टक्कर के ${secondsAfter.oneDp()} सेकंड बाद रुक गया।"

    override fun brakingAt(seconds: Float) =
        "रिकॉर्डिंग के ${seconds.oneDp()} सेकंड पर ब्रेक लगाना दर्ज हुआ।"

    override fun swerveAt(seconds: Float, left: Boolean) =
        "रिकॉर्डिंग के ${seconds.oneDp()} सेकंड पर ${if (left) "बाईं" else "दाईं"} " +
            "ओर दिशा परिवर्तन दर्ज हुआ।"

    override fun stoppedAt(seconds: Float) =
        "रिकॉर्डिंग के ${seconds.oneDp()} सेकंड पर वाहन रुक गया।"

    override fun fellOver(seconds: Float) =
        "${seconds.oneDp()} सेकंड पर स्थिति में बड़ा परिवर्तन दर्ज हुआ, जो वाहन के " +
            "एक ओर गिरने के अनुरूप है।"

    override fun speedMeasured(kmh: Float) =
        "इस अवधि में सैटेलाइट से मापी गई अधिकतम गति ${kmh.zeroDp()} किमी/घंटा थी।"

    override fun lighting(lux: Int, level: LightLevel) =
        "टक्कर से ठीक पहले फ़ोन के प्रकाश सेंसर ने $lux लक्स दर्ज किया" + when (level) {
            LightLevel.DARK -> ", जो अंधेरे की स्थिति के अनुरूप है।"
            LightLevel.DAYLIGHT -> ", जो दिन के उजाले के अनुरूप है।"
            LightLevel.DIM -> "।"
        }

    override fun speedInferred(kmh: Float) =
        "मोशन सेंसर से गति का अनुमान ${kmh.zeroDp()} किमी/घंटा तक लगाया गया। " +
            "सैटेलाइट सिग्नल के बिना यह एक अनुमान है, माप नहीं।"

    override val speedUnknown = "इस रिकॉर्डिंग से गति निर्धारित नहीं की जा सकी।"

    override fun claimsSummary(confirmed: Int, notSupported: Int, unknown: Int) =
        "जाँचे गए कथनों में से $confirmed दर्ज डेटा से समर्थित हैं, $notSupported " +
            "दर्ज डेटा से समर्थित नहीं हैं, और $unknown की जाँच इस डेटा से नहीं की जा सकती।"

    override val statementNone = "इस घटना के लिए कोई मौखिक बयान दर्ज नहीं किया गया।"
    override fun transcriptHeading() = "चालक के अपने शब्दों में"

    override fun photos(count: Int) =
        if (count == 1) "एक तस्वीर इसी डिवाइस पर संलग्न की गई।"
        else "$count तस्वीरें इसी डिवाइस पर संलग्न की गईं।"

    override val photosNone = "कोई तस्वीर संलग्न नहीं की गई।"

    override fun plate(confirmed: String, asRead: String?) = when {
        asRead == null || asRead == confirmed ->
            "नंबर प्लेट इसी डिवाइस पर $confirmed पढ़ी गई और चालक ने इसकी पुष्टि की।"
        else ->
            "नंबर प्लेट इसी डिवाइस पर $asRead पढ़ी गई और चालक ने इसे $confirmed में सुधारा।"
    }

    override val disclaimer =
        "यह रिपोर्ट एक फ़ोन द्वारा दर्ज सेंसर साक्ष्य प्रस्तुत करती है और यह तय नहीं करती " +
            "कि दोष किसका है। जिन मानों को अनुमान बताया गया है वे मोशन सेंसर से प्राप्त " +
            "हुए हैं और उन पर दर्शाया गया विश्वास-स्तर लागू होता है। सारी प्रोसेसिंग इसी " +
            "डिवाइस पर हुई; कोई डेटा कहीं नहीं भेजा गया।"

    override val columnTime = "समय"
    override val columnEvent = "घटना"
    override val columnDetail = "विवरण"
    override val columnConfidence = "विश्वास-स्तर"
    override val columnClaim = "कथन"
    override val columnVerdict = "डेटा के अनुसार"
    override val columnEvidence = "कारण"

    override fun eventName(type: EventType) = when (type) {
        EventType.HARD_BRAKE -> "ब्रेक लगाना"
        EventType.HARD_ACCEL -> "गति बढ़ना"
        EventType.SWERVE_LEFT -> "दिशा परिवर्तन, बाईं"
        EventType.SWERVE_RIGHT -> "दिशा परिवर्तन, दाईं"
        EventType.IMPACT -> "टक्कर"
        EventType.STOPPED -> "रुक गया"
        EventType.FALL_OVER -> "एक ओर गिरना"
    }

    override fun zoneName(zone: ImpactZone) = when (zone) {
        ImpactZone.FRONT -> "आगे"
        ImpactZone.REAR -> "पीछे"
        ImpactZone.LEFT -> "बाईं ओर"
        ImpactZone.RIGHT -> "दाईं ओर"
        ImpactZone.UNKNOWN -> "दिशा तय नहीं"
    }

    override fun confidenceName(confidence: Confidence) = when (confidence) {
        Confidence.HIGH -> "उच्च"
        Confidence.MEDIUM -> "मध्यम"
        Confidence.LOW -> "निम्न"
    }

    override fun statusName(status: ClaimStatus) = when (status) {
        ClaimStatus.CONFIRMED -> "डेटा से समर्थित"
        ClaimStatus.NOT_SUPPORTED -> "डेटा से समर्थित नहीं"
        ClaimStatus.UNKNOWN -> "डेटा कुछ नहीं कह सकता"
    }

    override fun claimName(type: ClaimType) = when (type) {
        ClaimType.BRAKED_BEFORE_IMPACT -> "टक्कर से पहले ब्रेक लगाया"
        ClaimType.WAS_STATIONARY -> "वाहन खड़ा था"
        ClaimType.SPEED_BELOW_X -> "गति बताए गए आँकड़े से कम थी"
        ClaimType.SWERVED_LEFT -> "बाईं ओर गया"
        ClaimType.SWERVED_RIGHT -> "दाईं ओर गया"
        ClaimType.HIT_FROM_REAR -> "पीछे से टक्कर लगी"
        ClaimType.HIT_FROM_FRONT -> "सामने से टक्कर लगी"
        ClaimType.HIT_FROM_SIDE -> "बगल से टक्कर लगी"
        ClaimType.OTHER -> "अन्य कथन"
    }

    override fun note(note: TimelineNote) = when (note.code) {
        NoteCode.NO_MOTION_DATA ->
            "इस घटना के लिए कोई गति डेटा दर्ज नहीं हुआ।"

        NoteCode.BEARING_FROM_GPS ->
            "यात्रा की दिशा GPS बेयरिंग से ली गई।"

        NoteCode.BEARING_FROM_PLACEMENT ->
            "डेमो मोड: यात्रा की दिशा फ़ोन को रखने के तरीके से ली गई " +
                "(सपाट रखा हुआ, ऊपरी किनारा आगे की ओर)।"

        NoteCode.BEARING_FROM_ACCELERATION ->
            "GPS बेयरिंग उपलब्ध नहीं थी; यात्रा की दिशा पहले सतत त्वरण से " +
                "अनुमानित की गई।"

        NoteCode.BEARING_UNKNOWN ->
            "यात्रा की दिशा निर्धारित नहीं की जा सकी, इसलिए टक्कर की दिशा " +
                "नहीं बताई गई है।"

        NoteCode.SPEED_FROM_IMU_NO_FIX ->
            "इस अवधि में GPS सिग्नल नहीं था; गति का अनुमान विराम से शुरू करके " +
                "मोशन सेंसर से लगाया गया।"

        NoteCode.SPEED_ZEROED_WHEN_STILL ->
            "जिन ${note.count ?: 0} बिंदुओं पर डिवाइस स्थिर थी, वहाँ गति को शून्य " +
                "कर दिया गया।"
    }
}
