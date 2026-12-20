package com.crashreplay.core.storage

import android.util.Log
import com.crashreplay.core.reconstruction.StatementRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.UUID

/** Saves photographs and confirmed plates against an incident. */
class EvidenceRepository(
    private val dao: EvidenceDao,
    private val store: EncryptedFileStore,
    private val ioDispatcher: CoroutineDispatcher,
) {

    fun observeFor(incidentId: String): Flow<List<EvidenceEntity>> = dao.observeFor(incidentId)

    suspend fun getFor(incidentId: String): List<EvidenceEntity> =
        withContext(ioDispatcher) { dao.getFor(incidentId) }

    /**
     * Encrypts [jpeg] into the incident's directory and records it.
     *
     * The bytes are handed in already encoded rather than as a file path, because the
     * camera's output must never touch the disk unencrypted -- writing a JPEG and then
     * encrypting it would leave the plaintext recoverable until something overwrote
     * that block.
     */
    suspend fun savePhoto(
        incidentId: String,
        jpeg: ByteArray,
        capturedUtcMs: Long = System.currentTimeMillis(),
        note: String? = null,
    ): Result<EvidenceEntity> = withContext(ioDispatcher) {
        runCatching {
            require(jpeg.isNotEmpty()) { "Refusing to save an empty photograph" }

            val id = UUID.randomUUID().toString()
            val fileName = "photo-$id.jpg"
            store.openWrite(store.fileFor(incidentId, fileName)).use { it.write(jpeg) }

            val entity = EvidenceEntity(
                id = id,
                incidentId = incidentId,
                kind = EvidenceKind.PHOTO.name,
                capturedUtcMs = capturedUtcMs,
                fileName = fileName,
                note = note,
            )
            dao.insert(entity)
            Log.i(TAG, "Saved photo ${jpeg.size / 1024} KB for incident $incidentId")
            entity
        }.onFailure { Log.e(TAG, "Could not save photo", it) }
    }

    /**
     * Records a plate the user has confirmed.
     *
     * [rawText] is what OCR read and [confirmedText] is what the person accepted. Both
     * are kept so the report can say the plate was read by the device and checked by a
     * human, rather than presenting a corrected value as a machine reading.
     */
    suspend fun savePlate(
        incidentId: String,
        confirmedText: String,
        rawText: String?,
        capturedUtcMs: Long = System.currentTimeMillis(),
    ): Result<EvidenceEntity> = withContext(ioDispatcher) {
        runCatching {
            require(confirmedText.isNotBlank()) { "Refusing to save a blank plate" }

            val entity = EvidenceEntity(
                id = UUID.randomUUID().toString(),
                incidentId = incidentId,
                kind = EvidenceKind.PLATE.name,
                capturedUtcMs = capturedUtcMs,
                text = confirmedText,
                rawText = rawText,
                note = if (rawText != null && rawText != confirmedText) {
                    "Read by the device as \"$rawText\" and corrected by the user."
                } else {
                    "Read by the device and confirmed by the user."
                },
            )
            dao.insert(entity)
            entity
        }.onFailure { Log.e(TAG, "Could not save plate", it) }
    }

    /**
     * Stores the statement and its verdicts, encrypted.
     *
     * The transcript never touches the plaintext database -- only a file reference
     * does. One statement per incident: a second recording replaces the first, so a
     * rider who restarts is not left with two conflicting accounts on file.
     */
    suspend fun saveStatement(
        incidentId: String,
        record: StatementRecord,
    ): Result<EvidenceEntity> = withContext(ioDispatcher) {
        runCatching {
            require(record.transcript.isNotBlank()) { "Refusing to save an empty statement" }

            dao.getFor(incidentId)
                .filter { it.kind == EvidenceKind.STATEMENT.name }
                .forEach { previous ->
                    dao.delete(previous)
                    previous.fileName?.let { store.fileFor(incidentId, it).delete() }
                }

            val id = UUID.randomUUID().toString()
            val fileName = "statement-$id.json"
            store.writeText(store.fileFor(incidentId, fileName), StatementJson.write(record))

            val entity = EvidenceEntity(
                id = id,
                incidentId = incidentId,
                kind = EvidenceKind.STATEMENT.name,
                capturedUtcMs = record.recordedUtcMs,
                fileName = fileName,
                note = "${record.confirmed} confirmed, ${record.notSupported} not " +
                    "supported, ${record.unknown} unknown",
            )
            dao.insert(entity)
            Log.i(TAG, "Saved statement for $incidentId: ${entity.note}")
            entity
        }.onFailure { Log.e(TAG, "Could not save statement", it) }
    }

    /** Reads back a stored statement. Call off the main thread. */
    suspend fun readStatement(evidence: EvidenceEntity): Result<StatementRecord> =
        withContext(ioDispatcher) {
            runCatching {
                val name = requireNotNull(evidence.fileName) { "Not a statement" }
                StatementJson.read(
                    store.readText(store.fileFor(evidence.incidentId, name)),
                ).getOrThrow()
            }
        }

    /** Decrypted JPEG bytes for a stored photo. Call off the main thread. */
    suspend fun readPhoto(evidence: EvidenceEntity): Result<ByteArray> =
        withContext(ioDispatcher) {
            runCatching {
                val name = requireNotNull(evidence.fileName) { "Not a photo" }
                store.openRead(store.fileFor(evidence.incidentId, name)).use { it.readBytes() }
            }
        }

    suspend fun delete(evidence: EvidenceEntity) = withContext(ioDispatcher) {
        dao.delete(evidence)
        evidence.fileName?.let {
            store.fileFor(evidence.incidentId, it).delete()
        }
    }

    private companion object {
        const val TAG = "CR/Evidence"
    }
}
