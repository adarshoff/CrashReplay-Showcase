package com.crashreplay.feature.replay

import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.crashreplay.core.sensors.TraceSharing
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import com.crashreplay.core.storage.VideoClip
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.feature.replay3d.Replay3dView

@Composable
fun ReplayScreen(
    modifier: Modifier = Modifier,
    onAddEvidence: (String) -> Unit = {},
    onAddStatement: (String) -> Unit = {},
    onOpenReport: (String) -> Unit = {},
    onOpenMatch: (String) -> Unit = {},
    viewModel: ReplayViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val playback by viewModel.playback.collectAsState()
    val video by viewModel.video.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloud by viewModel.cloud.collectAsState()
    var askCloud by rememberSaveable { mutableStateOf(false) }

    CloudDialogs(
        asking = askCloud,
        state = cloud,
        initialName = viewModel.riderName,
        onConfirm = { name -> askCloud = false; viewModel.sendToCloud(name) },
        onDismiss = { askCloud = false; viewModel.dismissCloud() },
        onOpen = { url -> context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) },
    )

    when (val s = state) {
        is ReplayUiState.Loading -> Centered { CircularProgressIndicator() }

        is ReplayUiState.Failed -> Centered {
            Text(
                text = s.reason,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }

        is ReplayUiState.Ready -> ReplayContent(
            state = s,
            playback = playback,
            video = video,
            onToggle = viewModel::togglePlay,
            onScrub = viewModel::scrubTo,
            onSpeed = viewModel::setSpeed,
            onAddEvidence = { onAddEvidence(s.timeline.incidentId) },
            onAddStatement = { onAddStatement(s.timeline.incidentId) },
            onOpenReport = { onOpenReport(s.timeline.incidentId) },
            onOpenMatch = { onOpenMatch(s.timeline.incidentId) },
            onSendCloud = { askCloud = true },
            onShareRecord = {
                scope.launch {
                    val files = viewModel.exportRecord()
                    if (files.isNotEmpty()) context.startActivity(TraceSharing.shareFilesIntent(context, files))
                }
            },
            modifier = modifier,
        )
    }
}

@Composable
private fun ReplayContent(
    state: ReplayUiState.Ready,
    playback: PlaybackState,
    video: List<VideoClip>,
    onToggle: () -> Unit,
    onScrub: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onAddEvidence: () -> Unit,
    onAddStatement: () -> Unit,
    onOpenReport: () -> Unit,
    onOpenMatch: () -> Unit,
    onSendCloud: () -> Unit,
    onShareRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeline = state.timeline
    var viewMode by rememberSaveable { mutableStateOf(ReplayViewMode.TOP_DOWN) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Replay",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 16.dp),
        )

        // Said plainly and up front, not buried: without GPS the speed and track are
        // estimates, and the report has to be honest about that.
        if (state.freshCrash) SafetyCheckCard()

        if (!timeline.gpsAvailable) {
            NoticeCard(
                text = "No GPS fix was recorded. Speed and the path shown are estimated " +
                    "from motion sensors and are approximate.",
                container = MaterialTheme.colorScheme.tertiaryContainer,
            )
        }

        ViewModeToggle(selected = viewMode, onSelect = { viewMode = it })

        // Both views render the same reconstruction. The 3D one is a second way of
        // reading it, never a second opinion -- see SceneGeometry.
        val controls: @Composable () -> Unit = {
            PlaybackControls(
                playback = playback,
                startMs = state.startMs,
                endMs = state.endMs,
                onToggle = onToggle,
                onScrub = onScrub,
                onSpeed = onSpeed,
            )
        }

        // The controls sit directly under whichever view is showing. In the first 3D
        // version the legend and vehicle picker pushed them below the fold, so pressing
        // play meant scrolling the replay you were trying to watch off the screen.
        val reconstruction: @Composable () -> Unit = {
            when (viewMode) {
                ReplayViewMode.TOP_DOWN -> {
                    PathCanvas(geometry = state.geometry, positionMs = playback.positionMs)
                    controls()
                }

                ReplayViewMode.THREE_D ->
                    Replay3dView(
                        timeline = timeline,
                        positionMs = playback.positionMs,
                        controls = controls,
                    )
            }
        }
        val dashcam: @Composable () -> Unit = {
            DashcamVideoPanel(
                clips = video,
                referenceNanos = state.referenceNanos,
                positionMs = playback.positionMs,
                playing = playback.playing,
                speed = playback.speed,
                referenceIsImpact = timeline.impact != null,
            )
        }

        // With dashcam video: what the camera saw beside what the sensors measured, at
        // the same instant. Side by side on a wide screen (a phone turned sideways),
        // one above the other in portrait.
        if (video.isEmpty()) {
            reconstruction()
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                if (maxWidth >= SIDE_BY_SIDE_MIN_WIDTH) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(modifier = Modifier.weight(1f)) { dashcam() }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) { reconstruction() }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        dashcam()
                        reconstruction()
                    }
                }
            }
        }

        ReplayGraph(
            series = state.speed,
            timeline = timeline,
            positionMs = playback.positionMs,
            label = "Speed",
            unit = "km/h",
            lineColor = MaterialTheme.colorScheme.primary,
        )
        ReplayGraph(
            series = state.gForce,
            timeline = timeline,
            positionMs = playback.positionMs,
            label = "Horizontal g-force",
            unit = "g",
            lineColor = MaterialTheme.colorScheme.error,
        )

        timeline.impact?.let { ImpactCallout(it.peakG, it.directionDeg, it.zone, it.confidence) }

        Button(onClick = onAddEvidence, modifier = Modifier.fillMaxWidth()) {
            Text("Add photos and number plate")
        }

        Button(onClick = onAddStatement, modifier = Modifier.fillMaxWidth()) {
            Text("Record your statement")
        }

        Button(onClick = onOpenReport, modifier = Modifier.fillMaxWidth()) {
            Text("Create the report")
        }

        // Only a collision has another side to match.
        if (timeline.impact != null) {
            Button(onClick = onOpenMatch, modifier = Modifier.fillMaxWidth()) {
                Text("Crash Match with the other vehicle")
            }
        }

        // The record and dashcam clip, through the share sheet only: the rider picks
        // who receives them, e.g. a fleet or insurer using CrashReplay Cloud.
        Button(onClick = onSendCloud, modifier = Modifier.fillMaxWidth()) {
            Text("Send to CrashReplay Cloud")
        }

        OutlinedButton(onClick = onShareRecord, modifier = Modifier.fillMaxWidth()) {
            Text("Share record with a fleet or insurer")
        }

        EventList(timeline)

        if (timeline.notes.isNotEmpty()) {
            NoticeCard(
                text = timeline.notes.joinToString("\n"),
                container = MaterialTheme.colorScheme.surfaceVariant,
            )
        }

        Text(
            text = "Reconstructed in ${state.reconstructionMs} ms",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }
}

private val SIDE_BY_SIDE_MIN_WIDTH = 600.dp

/** Which way the incident is being looked at. */
enum class ReplayViewMode(val label: String) {
    TOP_DOWN("Top-down"),
    THREE_D("3D"),
}

/**
 * Switches between the two views.
 *
 * Top-down is the default deliberately: it is the format accident diagrams are drawn
 * in, so it is the one a police officer or an assessor reads fastest. The 3D view is
 * for showing someone what the manoeuvre felt like, which is a different question.
 */
@Composable
private fun ViewModeToggle(
    selected: ReplayViewMode,
    onSelect: (ReplayViewMode) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        ReplayViewMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, ReplayViewMode.entries.size),
            ) {
                Text(mode.label)
            }
        }
    }
}

@Composable
private fun PlaybackControls(
    playback: PlaybackState,
    startMs: Long,
    endMs: Long,
    onToggle: () -> Unit,
    onScrub: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onToggle) {
                Icon(
                    imageVector = when {
                        playback.playing -> Icons.Filled.Pause
                        playback.positionMs >= endMs -> Icons.Filled.Replay
                        else -> Icons.Filled.PlayArrow
                    },
                    contentDescription = if (playback.playing) "Pause" else "Play",
                )
            }
            Text(
                text = "%+.1f s".format(playback.positionMs / 1000.0),
                style = MaterialTheme.typography.titleMedium,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(0.25f, 0.5f, 1f).forEach { s ->
                    FilterChip(
                        selected = playback.speed == s,
                        onClick = { onSpeed(s) },
                        label = { Text("%.2fx".format(s)) },
                    )
                }
            }
        }

        val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
        Slider(
            value = ((playback.positionMs - startMs) / span).coerceIn(0f, 1f),
            onValueChange = { onScrub(startMs + (it * span).toLong()) },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "%+.0f s".format(startMs / 1000.0),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "impact at 0 s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                "%+.0f s".format(endMs / 1000.0),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ImpactCallout(
    peakG: Float,
    directionDeg: Float,
    zone: ImpactZone,
    confidence: Confidence,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ImpactArrow(directionDeg = directionDeg, zone = zone)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "%.1f g".format(peakG),
                    style = MaterialTheme.typography.headlineMedium,
                )
                // Neutral throughout: what the data shows, never who caused it.
                Text(
                    text = when (zone) {
                        ImpactZone.UNKNOWN ->
                            "Direction of impact could not be established."

                        else -> "Data shows contact at the ${zone.name.lowercase()} " +
                            "of the vehicle."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                ConfidenceChip(confidence)
            }
        }
    }
}

@Composable
private fun EventList(timeline: EventTimeline) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("What the sensors recorded", style = MaterialTheme.typography.titleSmall)

            if (timeline.events.isEmpty()) {
                Text(
                    "No distinct events were detected in this window.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            timeline.events.forEach { e ->
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = e.type.name.replace('_', ' ').lowercase()
                                .replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (e.type == EventType.IMPACT) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = "%+.1f s".format(e.tMs / 1000.0),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    e.note?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ConfidenceChip(e.confidence)
                }
            }
        }
    }
}

/**
 * Every reported value carries one of these.
 *
 * DESIGN.md requires it and the reason is substantive: this app is evidence, and a
 * number presented without its uncertainty invites more weight than it can bear.
 */
@Composable
fun ConfidenceChip(confidence: Confidence) {
    val container = when (confidence) {
        Confidence.HIGH -> MaterialTheme.colorScheme.secondaryContainer
        Confidence.MEDIUM -> MaterialTheme.colorScheme.surfaceVariant
        Confidence.LOW -> MaterialTheme.colorScheme.errorContainer
    }
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(confidenceLabel(confidence), style = MaterialTheme.typography.labelSmall) },
        colors = AssistChipDefaults.assistChipColors(
            disabledContainerColor = container,
            disabledLabelColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}

@Composable
private fun NoticeCard(text: String, container: androidx.compose.ui.graphics.Color) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

/**
 * Consent first: the rider sees exactly what leaves the phone and where, and nothing
 * is sent until they confirm. Then progress, then a receipt with the dashboard link.
 */
@Composable
private fun CloudDialogs(
    asking: Boolean,
    state: CloudState,
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    when {
        asking -> androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Send to CrashReplay Cloud?") },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Text("This sends this incident's sensor record, dashcam clip, statement check, photos, number plate and report (if created) to your fleet's CrashReplay Cloud dashboard.")
                    Text("Nothing else leaves the phone, and nothing is sent unless you tap Send.", style = MaterialTheme.typography.bodySmall)
                    androidx.compose.material3.OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Your name on the dashboard") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = { Button(onClick = { onConfirm(name.trim()) }) { Text("Send") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
        )

        state is CloudState.Sending -> androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text("Sending…") },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )

        state is CloudState.Sent -> androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Sent to CrashReplay Cloud") },
            text = { Text("Sent: " + state.receipt.parts.joinToString(", ") + ".") },
            confirmButton = { Button(onClick = { onOpen(state.receipt.dashboardUrl); onDismiss() }) { Text("Open dashboard") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Done") } },
        )

        state is CloudState.Failed -> androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Not sent") },
            text = { Text(state.reason + " The incident is still saved on this phone.") },
            confirmButton = { Button(onClick = onDismiss) { Text("OK") } },
        )
    }
}
