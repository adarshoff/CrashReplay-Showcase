package com.crashreplay.feature.statement

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.ai.llm.LlmAvailability
import com.crashreplay.ai.stt.SttAvailability
import com.crashreplay.core.reconstruction.ClaimResult
import com.crashreplay.core.reconstruction.ClaimStatus

@Composable
fun StatementScreen(
    modifier: Modifier = Modifier,
    viewModel: StatementViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    var hasMic by remember { mutableStateOf(context.hasMicPermission()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMic = granted
        if (granted) viewModel.startRecording()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Your statement",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = "Say what happened in your own words. It is transcribed on this " +
                "phone and checked against what the sensors recorded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.modelsMissing) {
            ModelsMissingCard(state.sttAvailability, state.llmAvailability)
        }

        RecordButton(
            state = state,
            onStart = {
                if (hasMic) {
                    viewModel.startRecording()
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStop = viewModel::stopRecording,
        )

        if (state.transcript.isNotBlank()) TranscriptCard(state)

        state.error?.let { NoticeCard(it, MaterialTheme.colorScheme.errorContainer) }
        state.warning?.let { NoticeCard(it, MaterialTheme.colorScheme.tertiaryContainer) }

        if (state.results.isNotEmpty()) {
            ClaimsCard(state.results)
            HowThisWorksCard(state.accelerator, state.latencyMs)
        }
    }
}

@Composable
private fun RecordButton(
    state: StatementUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    when (state.phase) {
        StatementPhase.LISTENING -> Button(
            onClick = onStop,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.Stop, contentDescription = null)
            Text("Stop (%.0f s)".format(state.seconds), Modifier.padding(start = 8.dp))
        }

        StatementPhase.TRANSCRIBING, StatementPhase.CHECKING -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            Text(
                text = if (state.phase == StatementPhase.TRANSCRIBING) {
                    "Transcribing on this device…"
                } else {
                    "Checking against the sensor record…"
                },
                modifier = Modifier.padding(start = 16.dp),
            )
        }

        else -> Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Mic, contentDescription = null)
            Text(
                text = if (state.phase == StatementPhase.DONE) "Record again" else "Record",
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun TranscriptCard(state: StatementUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("What you said", style = MaterialTheme.typography.titleSmall)
            Text(
                text = state.transcript,
                style = MaterialTheme.typography.bodyLarge,
                // Italic while still being recognised, so partial text is visibly
                // provisional rather than looking like a finished transcript.
                fontStyle = if (state.phase == StatementPhase.LISTENING) {
                    FontStyle.Italic
                } else {
                    FontStyle.Normal
                },
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ClaimsCard(results: List<ClaimResult>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Checked against the sensors", style = MaterialTheme.typography.titleSmall)

            results.forEach { result ->
                Row {
                    Icon(
                        imageVector = when (result.status) {
                            ClaimStatus.CONFIRMED -> Icons.Filled.CheckCircle
                            ClaimStatus.NOT_SUPPORTED -> Icons.Filled.Warning
                            ClaimStatus.UNKNOWN -> Icons.AutoMirrored.Filled.HelpOutline
                        },
                        contentDescription = null,
                        tint = statusColour(result.status),
                    )
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(
                            text = result.claim.quote ?: readable(result.claim.type.name),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = statusLabel(result.status),
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColour(result.status),
                        )
                        // The "why" DESIGN.md asks for. A verdict without its reason
                        // is an assertion, which is the thing this app avoids.
                        Text(
                            text = result.evidence,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Says plainly what the AI did and did not do.
 *
 * Worth a permanent place on the screen rather than a line in a pitch: the claim that
 * the model never judges the rider is only credible if the app is willing to state it
 * where the rider can read it.
 */
@Composable
private fun HowThisWorksCard(accelerator: String?, latencyMs: Long) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("How this was checked", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "The language model only sorted your words into claims. Whether " +
                    "each claim matches the sensor record was decided by fixed rules on " +
                    "this phone, not by the model.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (accelerator != null) {
                Text(
                    text = "Ran on $accelerator in $latencyMs ms, entirely offline.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ModelsMissingCard(stt: SttAvailability?, llm: LlmAvailability?) {
    val missing = buildList {
        (stt as? SttAvailability.ModelMissing)?.let { add("Speech model: ${it.expectedPath}") }
        (llm as? LlmAvailability.ModelMissing)?.let { add("Language model: ${it.expectedPath}") }
    }

    NoticeCard(
        text = "On-device models are not installed on this phone, so statements cannot " +
            "be checked yet. Nothing is downloaded automatically.\n\n" +
            missing.joinToString("\n"),
        container = MaterialTheme.colorScheme.errorContainer,
    )
}

@Composable
private fun NoticeCard(text: String, container: Color) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Text(text = text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun statusColour(status: ClaimStatus): Color = when (status) {
    ClaimStatus.CONFIRMED -> MaterialTheme.colorScheme.primary
    ClaimStatus.NOT_SUPPORTED -> MaterialTheme.colorScheme.error
    ClaimStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Deliberately neutral wording. "Not supported by the data", never "false". */
private fun statusLabel(status: ClaimStatus): String = when (status) {
    ClaimStatus.CONFIRMED -> "Consistent with the data"
    ClaimStatus.NOT_SUPPORTED -> "Not supported by the data"
    ClaimStatus.UNKNOWN -> "The data cannot check this"
}

private fun readable(enumName: String): String =
    enumName.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

private fun Context.hasMicPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
