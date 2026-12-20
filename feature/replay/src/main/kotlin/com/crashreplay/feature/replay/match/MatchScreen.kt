package com.crashreplay.feature.replay.match

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.core.reconstruction.match.CheckStatus
import com.crashreplay.core.reconstruction.match.CrashRecord
import com.crashreplay.core.reconstruction.match.MatchResult
import java.util.Locale

/**
 * Crash Match: two phones, one collision, checked by physics.
 *
 * Show this phone's code to the other rider, scan theirs. Nothing is sent anywhere:
 * the record moves as a picture on one screen read by the other phone's camera.
 */
@Composable
fun MatchScreen(modifier: Modifier = Modifier, viewModel: MatchViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) viewModel.startScan() }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Crash Match", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Two vehicles, two phones. Each phone recorded its own side of the collision. " +
                "Swap codes and the app checks them against each other with physics: the " +
                "same moment, opposite pushes, equal momentum.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when {
            state.loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.error != null -> Text(state.error!!, color = MaterialTheme.colorScheme.error)
            else -> {
                if (state.simulated) {
                    Banner("SIMULATED: this record comes from a simulated trace, not a real collision.")
                }
                state.result?.let { ResultView(it, onAgain = viewModel::clearResult) } ?: run {
                    if (state.scanning) {
                        Text("Point the camera at the other vehicle's code.", style = MaterialTheme.typography.titleMedium)
                        QrScanner(onText = viewModel::onScanned)
                        state.scanProblem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        OutlinedButton(onClick = viewModel::cancelScan) { Text("Cancel") }
                    } else {
                        Text("1. Show this to the other rider", style = MaterialTheme.typography.titleMedium)
                        state.ownQr?.let { QrCode(it, Modifier.padding(horizontal = 24.dp)) }
                        state.own?.let { RecordCard("This vehicle (A)", it) }
                        Text("2. Scan theirs", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (granted) viewModel.startScan() else cameraPermission.launch(Manifest.permission.CAMERA)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Scan the other vehicle's code") }
                    }
                }
                Text(
                    "Each code is signed by the phone that made it, with a key that never leaves that " +
                        "phone. A valid signature shows the record is unchanged since it was signed; it " +
                        "does not show whose phone it was. The code holds measurements only: no name, " +
                        "number plate or location.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun ResultView(result: MatchResult, onAgain: () -> Unit) {
    val ok = result.consistent
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (ok) Color(0xFF1E4D2B) else Color(0xFF5C1E1E),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (ok) "The two records agree" else "The two records do not agree",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (ok) "They are consistent with one collision seen from both vehicles."
                else "At least one check failed: a record was changed, or they describe different events.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
            )
        }
    }
    result.checks.forEach { check ->
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when (check.status) {
                        CheckStatus.PASS -> "PASS"
                        CheckStatus.FAIL -> "FAIL"
                        CheckStatus.UNKNOWN -> "N/A"
                    },
                    color = when (check.status) {
                        CheckStatus.PASS -> Color(0xFF4CAF50)
                        CheckStatus.FAIL -> Color(0xFFEF5350)
                        CheckStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(check.name, style = MaterialTheme.typography.titleSmall)
                    Text(check.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Text(result.contact, style = MaterialTheme.typography.titleMedium)
    RecordCard("Vehicle A (this phone)", result.a)
    RecordCard("Vehicle B (scanned)", result.b)
    Text(
        "These are measurements from each phone. They describe what each vehicle did; " +
            "deciding fault is for the police, insurers and courts.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = onAgain, modifier = Modifier.fillMaxWidth()) { Text("Scan again") }
}

@Composable
private fun RecordCard(title: String, r: CrashRecord) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Line("Vehicle", "${r.vehicle.label} (~${r.vehicle.massKg.toInt()} kg)")
            Line("Struck at the", r.zone.name.lowercase(Locale.ROOT))
            Line("Speed before impact", r.speedBeforeKmh?.let { "%.0f km/h%s".format(it, if (r.gpsSpeed) "" else " (estimated)") } ?: "not recorded")
            Line("Hard braking", r.brakedMsBefore?.let { "began %.1f s before impact".format(it / 1000f) } ?: "none recorded")
            Line("Push from the collision", "%.1f km/h, %.1f g peak".format(r.impulseKmh, r.peakG))
            // The record's seal: SHA-256 of the full sensor record kept on that phone.
            Line("Fingerprint (SHA-256)", r.fingerprint.take(16) + "…")
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Banner(text: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(12.dp))
    }
}
