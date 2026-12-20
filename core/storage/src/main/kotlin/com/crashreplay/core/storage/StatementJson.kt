package com.crashreplay.core.storage

import com.crashreplay.core.reconstruction.Claim
import com.crashreplay.core.reconstruction.ClaimResult
import com.crashreplay.core.reconstruction.ClaimStatus
import com.crashreplay.core.reconstruction.ClaimType
import com.crashreplay.core.reconstruction.StatementRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads and writes [StatementRecord] as JSON.
 *
 * Lives in :core:storage rather than beside the data class because
 * :core:reconstruction is pure Kotlin and stays dependency-free -- org.json is only
 * guaranteed inside an Android module. This is also where the record is persisted.
 */
object StatementJson {

    fun write(record: StatementRecord): String {
        val claims = JSONArray()
        record.results.forEach { result ->
            claims.put(
                JSONObject().apply {
                    put("type", result.claim.type.name)
                    result.claim.speedKmh?.let { put("speedKmh", it.toDouble()) }
                    result.claim.quote?.let { put("quote", it) }
                    put("status", result.status.name)
                    put("evidence", result.evidence)
                },
            )
        }

        return JSONObject().apply {
            put("transcript", record.transcript)
            put("recordedUtcMs", record.recordedUtcMs)
            record.extractionWarning?.let { put("extractionWarning", it) }
            put("latencyMs", record.latencyMs)
            record.accelerator?.let { put("accelerator", it) }
            put("claims", claims)
        }.toString(2)
    }

    fun read(json: String): Result<StatementRecord> = runCatching {
        val obj = JSONObject(json)
        val array = obj.optJSONArray("claims") ?: JSONArray()

        val results = (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            ClaimResult(
                claim = Claim(
                    type = ClaimType.valueOf(item.getString("type")),
                    speedKmh = item.optDouble("speedKmh")
                        .takeIf { !it.isNaN() && it > 0 }?.toFloat(),
                    quote = item.optString("quote").takeIf { it.isNotBlank() },
                ),
                status = ClaimStatus.valueOf(item.getString("status")),
                evidence = item.optString("evidence"),
            )
        }

        StatementRecord(
            transcript = obj.optString("transcript"),
            results = results,
            recordedUtcMs = obj.optLong("recordedUtcMs"),
            extractionWarning = obj.optString("extractionWarning").takeIf { it.isNotBlank() },
            latencyMs = obj.optLong("latencyMs"),
            accelerator = obj.optString("accelerator").takeIf { it.isNotBlank() },
        )
    }
}
