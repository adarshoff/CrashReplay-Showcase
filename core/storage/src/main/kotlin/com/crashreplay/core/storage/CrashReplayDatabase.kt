package com.crashreplay.core.storage

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Incident metadata only. Payloads (traces, and later photos and audio) live as
 * encrypted files -- see [IncidentEntity] for why the database itself is plaintext.
 */
@Database(
    entities = [IncidentEntity::class, EvidenceEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class CrashReplayDatabase : RoomDatabase() {
    abstract fun incidentDao(): IncidentDao

    abstract fun evidenceDao(): EvidenceDao

    companion object {
        const val NAME = "crashreplay.db"

        /** v3 adds the ambient light reading; existing incidents keep everything. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE incidents ADD COLUMN ambientLux REAL")
            }
        }
    }
}
