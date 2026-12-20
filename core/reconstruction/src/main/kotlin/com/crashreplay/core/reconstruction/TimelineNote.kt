package com.crashreplay.core.reconstruction

/**
 * A limitation the reconstruction records about itself.
 *
 * These are codes rather than sentences because the report is bilingual and these
 * particular sentences are the ones that matter most. A report that says "speed 42
 * km/h" in Hindi while the caveat "this was estimated, not measured" appears only in
 * English is worse than one that omits the number: it presents an inference as a
 * measurement to exactly the reader least able to notice.
 *
 * English text is derived from the code rather than stored beside it, so the two
 * cannot drift apart.
 */
enum class NoteCode {
    NO_MOTION_DATA,
    BEARING_FROM_GPS,
    BEARING_FROM_ACCELERATION,
    BEARING_FROM_PLACEMENT,
    BEARING_UNKNOWN,
    SPEED_FROM_IMU_NO_FIX,
    SPEED_ZEROED_WHEN_STILL,
}

/** One note, with the figure it refers to where it has one. */
data class TimelineNote(val code: NoteCode, val count: Int? = null) {

    /**
     * The English sentence.
     *
     * Lives here, not in `:feature:report`, because the replay screen and the
     * `EventTimeline` JSON contract both need it and neither depends on the report.
     */
    fun english(): String = when (code) {
        NoteCode.NO_MOTION_DATA ->
            "No motion data was recorded for this incident."

        NoteCode.BEARING_FROM_GPS ->
            "Direction of travel taken from GPS bearing."

        NoteCode.BEARING_FROM_ACCELERATION ->
            "No GPS bearing available; direction of travel inferred from the first " +
                "sustained acceleration."

        NoteCode.BEARING_FROM_PLACEMENT ->
            "Demo Mode: direction of travel taken from how the phone was placed " +
                "(lying flat, top edge forward)."

        NoteCode.BEARING_UNKNOWN ->
            "Direction of travel could not be established, so impact direction is " +
                "not reported."

        NoteCode.SPEED_FROM_IMU_NO_FIX ->
            "No GPS fix in this window; speed estimated from motion sensors starting " +
                "from rest."

        NoteCode.SPEED_ZEROED_WHEN_STILL ->
            "Speed corrected to zero at ${count ?: 0} point(s) where the device was " +
                "stationary."
    }
}
