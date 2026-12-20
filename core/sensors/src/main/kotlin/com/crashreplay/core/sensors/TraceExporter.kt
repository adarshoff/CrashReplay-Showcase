package com.crashreplay.core.sensors

import android.content.Context
import android.util.Log
import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceCsv
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes a [Trace] to a CSV file in app-private storage.
 *
 * NOT ENCRYPTED YET. Incident payloads are required to be encrypted at rest
 * (DESIGN.md constraint #3); that arrives with :core:storage in Phase 3. These are
 * developer trace artefacts, they never leave app-private storage on their own, and
 * sharing is always an explicit user action.
 */
class TraceExporter(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** Directory holding exported traces; created on demand. */
    val traceDirectory: File
        get() = File(context.filesDir, TRACE_DIR).apply { mkdirs() }

    suspend fun export(trace: Trace, label: String = "trace"): Result<File> =
        withContext(ioDispatcher) {
            runCatching {
                require(!trace.isEmpty) { "Nothing to export: the buffer is empty" }

                val file = File(traceDirectory, fileName(label))
                file.bufferedWriter().use { writer ->
                    writeHeaderComments(trace, writer::append)
                    TraceCsv.write(trace, writer)
                }
                Log.i(
                    TAG,
                    "Exported ${trace.imu.size} IMU + ${trace.gps.size} GPS samples " +
                        "(%.1f s, %.0f Hz) to ${file.name}".format(
                            trace.durationSeconds,
                            trace.imuRateHz,
                        ),
                )
                file
            }.onFailure { Log.e(TAG, "Export failed", it) }
        }

    suspend fun listTraces(): List<File> = withContext(ioDispatcher) {
        traceDirectory.listFiles { f -> f.isFile && f.name.endsWith(".csv") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    suspend fun read(file: File): Result<Trace> = withContext(ioDispatcher) {
        runCatching { file.bufferedReader().use { TraceCsv.read(it) } }
            .onFailure { Log.e(TAG, "Could not read ${file.name}", it) }
    }

    /**
     * Provenance comments above the CSV header. [TraceCsv.read] skips `#` lines, so
     * these are readable by a human without breaking the parser or Phase 2's
     * synthetic-trace comparisons.
     */
    private fun writeHeaderComments(trace: Trace, append: (String) -> Unit) {
        append("# crashreplay-trace v1\n")
        append("# source=LIVE\n")
        append("# device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n")
        append("# android_sdk=${android.os.Build.VERSION.SDK_INT}\n")
        append("# exported_utc=${isoFormat.format(Date())}\n")
        append("# imu_samples=${trace.imu.size}\n")
        append("# gps_samples=${trace.gps.size}\n")
        append("# duration_s=%.3f\n".format(trace.durationSeconds))
        append("# imu_rate_hz_measured=%.1f\n".format(trace.imuRateHz))
    }

    private fun fileName(label: String): String {
        val safe = label.lowercase(Locale.ROOT).replace(NON_FILENAME, "-").trim('-')
        return "${fileFormat.format(Date())}-${safe.ifEmpty { "trace" }}.csv"
    }

    private companion object {
        const val TAG = "CR/Export"
        const val TRACE_DIR = "traces"
        val NON_FILENAME = Regex("[^a-z0-9]+")
        val fileFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)

        // The 'Z' in the pattern is a literal, so the formatter must actually be UTC.
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
    }
}
