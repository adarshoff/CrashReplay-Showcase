package com.crashreplay.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.crashreplay.core.model.TraceCsv
import com.crashreplay.core.storage.IncidentRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * DEBUG BUILDS ONLY: writes the most recent incidents' traces, decrypted, as CSV.
 *
 * For tuning the reconstruction against real rehearsal crashes on a computer:
 *
 *     adb shell am broadcast -a com.crashreplay.app.DEBUG_EXPORT_INCIDENTS \
 *         -n com.crashreplay.app/.debug.ExportIncidentsReceiver --ei count 5
 *     adb exec-out run-as com.crashreplay.app cat files/traces/<name>.csv
 *
 * Files go to the app's private `files/traces`, the same place "Save last 30 s"
 * writes; nothing leaves the device unless pulled with adb. Absent from release.
 */
@AndroidEntryPoint
class ExportIncidentsReceiver : BroadcastReceiver() {

    @Inject
    lateinit var incidents: IncidentRepository

    override fun onReceive(context: Context, intent: Intent) {
        val count = intent.getIntExtra("count", 5).coerceIn(1, 50)
        val dir = File(context.filesDir, "traces").apply { mkdirs() }
        scope.launch {
            runCatching {
                val stamp = SimpleDateFormat("HHmmss", Locale.US)
                incidents.all()
                    .sortedByDescending { it.entity.createdUtcMs }
                    .take(count)
                    .forEach { incident ->
                        val e = incident.entity
                        val name = "incident-${stamp.format(Date(e.createdUtcMs))}-${e.id.take(8)}.csv"
                        File(dir, name).writeText(
                            "# impact_nanos=${e.impactNanos}\n" +
                                "# detector_preset=${e.detectorPreset}\n" +
                                "# peak_g=${e.peakHorizontalG}\n" +
                                TraceCsv.writeToString(incident.loadTrace()),
                        )
                        Log.i(TAG, "Exported $name")
                    }
            }.onFailure { Log.e(TAG, "Export failed", it) }
        }
    }

    private companion object {
        const val TAG = "CR/IncidentDebug"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
