package com.crashreplay.core.storage

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EvidenceDao {

    @Query("SELECT * FROM evidence WHERE incidentId = :incidentId ORDER BY capturedUtcMs")
    fun observeFor(incidentId: String): Flow<List<EvidenceEntity>>

    @Query("SELECT * FROM evidence WHERE incidentId = :incidentId ORDER BY capturedUtcMs")
    suspend fun getFor(incidentId: String): List<EvidenceEntity>

    @Insert
    suspend fun insert(evidence: EvidenceEntity)

    @Delete
    suspend fun delete(evidence: EvidenceEntity)

    @Query("DELETE FROM evidence WHERE incidentId = :incidentId")
    suspend fun deleteFor(incidentId: String)
}
