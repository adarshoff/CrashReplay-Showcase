package com.crashreplay.feature.replay.cloud

import android.content.Context
import android.util.Log
import com.crashreplay.core.storage.EvidenceKind
import com.crashreplay.core.storage.EvidenceRepository
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.storage.StatementJson
import com.crashreplay.core.storage.VideoClipStore
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.placement
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import javax.inject.Inject

/** Where CrashReplay Cloud runs. Riders reach it only through [CloudSender.send]. */
object CloudConfig {
    const val BASE_URL = "https://crashreplay-cloud-884624654410.asia-south1.run.app"
    const val PASSCODE = "" // set your own; not published
}

/** What was sent, for the confirmation on screen. */
data class CloudReceipt(val recordId: String, val kind: String, val parts: List<String>) {
    val dashboardUrl: String get() = "${CloudConfig.BASE_URL}/#incident=$recordId"
}

/**
 * Sends one incident to CrashReplay Cloud, and only when the rider asks.
 *
 * Detection, the alert, the replay and the report all work without a network; this is
 * the single place the app uses one. Nothing runs in the background and nothing is
 * sent automatically: the rider taps Send, sees what will go, and confirms.
 *
 * The record goes byte for byte as saved, so its SHA-256 on the dashboard equals the
 * fingerprint printed on the report.
 */
class CloudSender @Inject constructor(
    private val incidents: IncidentRepository,
    private val evidence: EvidenceRepository,
    private val videoClips: VideoClipStore,
    @ApplicationContext private val context: Context,
) {

    suspend fun send(incidentId: String, rider: String): Result<CloudReceipt> = withContext(Dispatchers.IO) {
        runCatching {
            val incident = requireNotNull(incidents.get(incidentId)) { "That incident is no longer on this phone." }
            val parts = mutableListOf<String>()
            val form = Multipart()
            val shortId = incidentId.take(8)

            form.field("rider", rider.ifBlank { "Rider" })
            form.field("placement", incident.entity.placement().name)
            form.field("source", "app")
            form.file("trace", "CrashReplay-$shortId.csv", "text/csv", incident.rawRecordText().toByteArray(Charsets.UTF_8))
            parts += "Sensor record"

            // The dashcam chunk that holds the impact, with its offset so the
            // dashboard can play it in step with the replay.
            val impact = incident.entity.impactOrNull()
            val clips = videoClips.list(incidentId)
            val clip = impact?.let { t -> clips.filter { it.startNanos <= t }.maxByOrNull { it.startNanos } } ?: clips.firstOrNull()
            if (clip != null) {
                val tmp = File(context.cacheDir, "cloud_send/$shortId.mp4").apply { parentFile?.mkdirs() }
                try {
                    videoClips.decryptTo(clip, tmp)
                    form.file("video", "CrashReplay-$shortId-dashcam.mp4", "video/mp4", tmp.readBytes())
                    if (impact != null) form.field("videoOffsetMs", ((clip.startNanos - impact) / 1_000_000).toString())
                    parts += "Dashcam clip"
                } finally {
                    tmp.delete()
                }
            }

            val items = evidence.getFor(incidentId)
            items.filter { it.kind == EvidenceKind.STATEMENT.name }.maxByOrNull { it.capturedUtcMs }?.let { s ->
                evidence.readStatement(s).getOrNull()?.let {
                    form.field("statement", StatementJson.write(it))
                    parts += "Statement check"
                }
            }
            val plates = items.filter { it.kind == EvidenceKind.PLATE.name }.mapNotNull { it.text }
            if (plates.isNotEmpty()) {
                form.field("plates", plates.joinToString(","))
                parts += "Number plate"
            }
            items.filter { it.kind == EvidenceKind.PHOTO.name }.forEachIndexed { i, p ->
                evidence.readPhoto(p).getOrNull()?.let { form.file("photos", "photo-${i + 1}.jpg", "image/jpeg", it) }
            }
            if (items.any { it.kind == EvidenceKind.PHOTO.name }) parts += "Photos"

            // The PDF exists only if the rider created it; it is regenerated on demand.
            File(context.cacheDir, "reports/CrashReplay-$shortId.pdf").takeIf { it.exists() }?.let {
                form.file("report", it.name, "application/pdf", it.readBytes())
                parts += "Report PDF"
            }

            val body = form.post("${CloudConfig.BASE_URL}/api/upload")
            val json = JSONObject(body)
            Log.i(TAG, "Sent $incidentId as ${json.optString("id")}: $parts")
            CloudReceipt(json.getString("id"), json.optString("kind"), parts)
        }.onFailure { Log.e(TAG, "Send to CrashReplay Cloud failed", it) }
    }

    /** A small multipart/form-data writer, so the app needs no HTTP library. */
    private class Multipart {
        private val boundary = "CrashReplay" + UUID.randomUUID().toString().replace("-", "")
        private val chunks = mutableListOf<ByteArray>()

        fun field(name: String, value: String) {
            chunks += "--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray()
        }

        fun file(name: String, fileName: String, mime: String, data: ByteArray) {
            chunks += ("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$fileName\"\r\n" +
                "Content-Type: $mime\r\n\r\n").toByteArray()
            chunks += data
            chunks += "\r\n".toByteArray()
        }

        fun post(url: String): String {
            chunks += "--$boundary--\r\n".toByteArray()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 120_000
                setFixedLengthStreamingMode(chunks.sumOf { it.size.toLong() })
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("x-passcode", CloudConfig.PASSCODE)
            }
            try {
                DataOutputStream(conn.outputStream).use { out -> chunks.forEach { out.write(it) } }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                check(code in 200..299) { "CrashReplay Cloud replied $code: ${text.take(200)}" }
                return text
            } finally {
                conn.disconnect()
            }
        }
    }

    private companion object {
        const val TAG = "CR/Cloud"
    }
}
