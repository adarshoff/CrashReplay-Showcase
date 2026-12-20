package com.crashreplay.app.ui.incidents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.app.R
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.core.storage.isMoment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun IncidentsScreen(
    modifier: Modifier = Modifier,
    onOpenIncident: (String) -> Unit = {},
    viewModel: IncidentsViewModel = hiltViewModel(),
) {
    val incidents by viewModel.incidents.collectAsState()
    val demoMode by viewModel.demoMode.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.incidents_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 16.dp),
        )

        DemoModeCard(enabled = demoMode, onChange = viewModel::setDemoMode)

        if (incidents.isEmpty()) {
            Text(
                text = stringResource(R.string.incidents_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 32.dp),
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(incidents, key = { it.id }) {
                    IncidentCard(it, onClick = { onOpenIncident(it.id) })
                }
            }
        }
    }
}

@Composable
private fun DemoModeCard(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (enabled) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.demo_mode_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(
                        if (enabled) R.string.demo_mode_on else R.string.demo_mode_off,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = enabled, onCheckedChange = onChange)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncidentCard(incident: IncidentEntity, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (incident.isMoment) {
                    stringResource(R.string.incident_moment)
                } else {
                    stringResource(R.string.incident_peak, incident.peakHorizontalG)
                },
                style = MaterialTheme.typography.titleMedium,
            )
            // First line under the title, not buried: a scripted crash must never be
            // mistaken for a recorded one.
            if (incident.triggerSource == "TRACE") {
                Text(
                    text = stringResource(R.string.incident_from_trace),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            Text(
                text = TIMESTAMP.format(Date(incident.createdUtcMs)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Neutral wording throughout: this describes what the sensors recorded,
            // never what it means or who is responsible (DESIGN.md constraint #2).
            // A moment has no detector reading to describe, so it shows none.
            if (!incident.isMoment) {
                Text(
                    text = stringResource(
                        R.string.incident_detail,
                        incident.detectorPreset,
                        incident.jerkGPerSec,
                        incident.pulseMs,
                        incident.confidence,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = stringResource(
                    R.string.incident_data,
                    incident.imuSampleCount,
                    incident.gpsFixCount,
                    incident.durationMs / 1000.0,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.incident_open),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private val TIMESTAMP = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault())
