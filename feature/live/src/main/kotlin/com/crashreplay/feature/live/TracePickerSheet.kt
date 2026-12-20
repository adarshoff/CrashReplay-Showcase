package com.crashreplay.feature.live

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * Debug menu for DESIGN.md constraint #4: run the pipeline from a trace instead of
 * live sensors. Bundled synthetic scenarios come first, then anything the recorder
 * has exported, then a file picker for traces pushed onto the device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracePickerSheet(
    traces: List<TraceEntry>,
    onPick: (TraceEntry) -> Unit,
    /** Runs the trace through crash detection and, if it finds one, opens the incident. */
    onDetect: (TraceEntry) -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                text = stringResource(R.string.trace_picker_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = stringResource(R.string.trace_picker_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )

            TextButton(
                onClick = onPickFile,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Text(
                    text = stringResource(R.string.trace_picker_open_file),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            HorizontalDivider()

            LazyColumn {
                items(traces, key = { it.id }) { entry ->
                    TraceRow(
                        entry = entry,
                        onClick = { onPick(entry) },
                        onDetect = { onDetect(entry) },
                    )
                    HorizontalDivider()
                }
            }

            if (traces.isEmpty()) {
                Text(
                    text = stringResource(R.string.trace_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
    }
}

@Composable
private fun TraceRow(entry: TraceEntry, onClick: () -> Unit, onDetect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = when (entry.origin) {
                TraceEntry.Origin.BUNDLED -> Icons.Filled.Science
                TraceEntry.Origin.SAVED -> Icons.Filled.Save
                TraceEntry.Origin.IMPORTED -> Icons.Filled.FolderOpen
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = entry.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(
                    when (entry.origin) {
                        TraceEntry.Origin.BUNDLED -> R.string.trace_origin_bundled
                        TraceEntry.Origin.SAVED -> R.string.trace_origin_saved
                        TraceEntry.Origin.IMPORTED -> R.string.trace_origin_imported
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.origin == TraceEntry.Origin.BUNDLED) {
            AssistChip(
                onClick = onClick,
                label = { Text(stringResource(R.string.trace_play)) },
            )
        }
        // Play only draws the live graph. Detect runs the full pipeline -- detector,
        // capture, encrypted save -- and opens the replay, so a scripted drive can be
        // watched in 3D and a phone drop can be shown being rejected.
        AssistChip(
            onClick = onDetect,
            label = { Text(stringResource(R.string.trace_detect)) },
        )
    }
}
