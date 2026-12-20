package com.crashreplay.core.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** What kind of evidence a row holds. */
enum class EvidenceKind {
    /** A damage photograph, stored encrypted. */
    PHOTO,

    /** A number plate, as confirmed by the user. */
    PLATE,

    /**
     * The rider's spoken statement and its verified claims.
     *
     * Held in an encrypted file, never in the `text` column. A plate is on public
     * display; a spoken account of an accident is the rider's own words about a bad
     * day, and the piece of this app most capable of being used against them.
     */
    STATEMENT,
}

/**
 * One piece of user-supplied evidence attached to an incident.
 *
 * Deleted with its incident: evidence without the sensor record it belongs to is not
 * evidence of anything, and leaving orphaned photographs on disk after the user
 * deletes an incident would be a privacy failure rather than a tidiness one.
 */
@Entity(
    tableName = "evidence",
    foreignKeys = [
        ForeignKey(
            entity = IncidentEntity::class,
            parentColumns = ["id"],
            childColumns = ["incidentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("incidentId")],
)
data class EvidenceEntity(
    @PrimaryKey val id: String,
    val incidentId: String,
    val kind: String,
    val capturedUtcMs: Long,

    /** Encrypted file inside the incident directory. Photos only. */
    val fileName: String? = null,

    /** Confirmed text. Plates only. */
    val text: String? = null,

    /**
     * What OCR originally read, kept alongside what the user confirmed.
     *
     * Retained deliberately: the report must be able to say the plate was read by the
     * device and corrected by a person, rather than presenting an edited value as if
     * the camera had produced it.
     */
    val rawText: String? = null,

    val note: String? = null,
)
