package com.crashreplay.feature.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Switch
import androidx.compose.runtime.DisposableEffect
import androidx.camera.view.PreviewView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.core.sensors.GpsStatus
import com.crashreplay.core.sensors.LinearAccelSource
import com.crashreplay.core.sensors.PlaybackState
import com.crashreplay.core.sensors.RecorderStatus
import com.crashreplay.core.sensors.TraceSharing

@Composable
fun LiveScreen(
    modifier: Modifier = Modifier,
    /** Opens the replay of an incident this screen just created. */
    onOpenIncident: (String) -> Unit = {},
    viewModel: LiveViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val status by viewModel.status.collectAsState()
    val graph by viewModel.graph.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    val playback by viewModel.playback.collectAsState()
    val traces by viewModel.traces.collectAsState()
    val dashcamOn by viewModel.dashcamOn.collectAsState()
    val dashcamActive by viewModel.dashcam.active.collectAsState()
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) viewModel.setDashcam(true) }

    var permissionsGranted by remember { mutableStateOf(context.hasRequiredPermissions()) }
    var showTracePicker by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            showTracePicker = false
            viewModel.loadTraceFromUri(uri, uri.lastPathSegment ?: "imported.csv")
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        permissionsGranted = context.hasRequiredPermissions()
        // Location is what makes the recording useful; notifications only affect the
        // foreground-service banner. Recording proceeds either way, and the GPS card
        // says plainly when location was refused.
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true || permissionsGranted) {
            viewModel.startRecording()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is LiveEvent.Saved -> {
                    // Sharing is offered, never automatic: this is the only route by
                    // which recorded data leaves app-private storage, and DESIGN.md
                    // requires it to be an explicit user action.
                    val result = snackbarHostState.showSnackbar(
                        message = context.getString(
                            R.string.live_saved,
                            event.file.name,
                            event.imuSamples,
                            event.seconds,
                        ),
                        actionLabel = context.getString(R.string.live_share),
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        context.startActivity(TraceSharing.shareIntent(context, event.file))
                    }
                }

                is LiveEvent.SaveFailed -> snackbarHostState.showSnackbar(
                    context.getString(R.string.live_save_failed, event.reason),
                )

                is LiveEvent.TraceLoaded -> snackbarHostState.showSnackbar(
                    context.getString(
                        R.string.trace_loaded, event.label, event.samples, event.seconds,
                    ),
                )

                is LiveEvent.TraceLoadFailed -> snackbarHostState.showSnackbar(
                    context.getString(R.string.trace_load_failed, event.reason),
                )

                is LiveEvent.IncidentCreated -> onOpenIncident(event.incidentId)

                is LiveEvent.DetectFailed -> snackbarHostState.showSnackbar(
                    context.getString(R.string.trace_detect_failed, event.reason),
                )
            }
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.live_current_g, formatG(status.currentLinearG)),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.padding(top = 16.dp),
            )

            AccelerationGraph(values = graph)

            if (playback.isActive || playback.state == PlaybackState.FINISHED) {
                PlaybackBar(
                    playback = playback,
                    onToggle = viewModel::togglePlayback,
                    onSpeed = viewModel::setPlaybackSpeed,
                    onExit = viewModel::exitPlayback,
                )
            } else {
                RecordingControls(
                    isRecording = status.isRecording,
                    saving = saving,
                    canSave = status.bufferedImuSamples > 0,
                    onStart = {
                        if (context.hasRequiredPermissions()) {
                            viewModel.startRecording()
                        } else {
                            permissionLauncher.launch(requiredPermissions())
                        }
                    },
                    onStop = viewModel::stopRecording,
                    onSave = viewModel::saveLastWindow,
                )
                // Demo Mode pauses after each saved crash, and Samsung and others end
                // recording when the app is swiped away: both looked like "it stopped
                // detecting" in testing, so say so where the Start button is.
                Text(
                    text = stringResource(
                        if (status.isRecording) R.string.live_hint_recording else R.string.live_hint_paused,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            DashcamCard(
                on = dashcamOn,
                recording = status.isRecording && !playback.isActive,
                active = dashcamActive,
                dashcam = viewModel.dashcam,
                onToggle = { want ->
                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (want && !granted) {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    } else {
                        viewModel.setDashcam(want)
                    }
                },
            )

            TextButton(onClick = {
                viewModel.refreshTraces()
                showTracePicker = true
            }) {
                Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null)
                Text(
                    text = stringResource(R.string.live_load_trace),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            NearMissCard(status)
            SampleRateCard(status)
            GpsCard(status.gps)
            BufferCard(status)

            status.clockWarning?.let { warning ->
                WarningCard(warning)
            }

            if (status.isRecording && !playback.isActive &&
                status.linearAccelSource != LinearAccelSource.HARDWARE
            ) {
                WarningCard(
                    stringResource(
                        R.string.live_linear_fallback,
                        status.linearAccelSource.name,
                    ),
                )
            }
        }
    }

    if (showTracePicker) {
        TracePickerSheet(
            traces = traces,
            onPick = {
                showTracePicker = false
                viewModel.loadTrace(it)
            },
            onDetect = {
                showTracePicker = false
                viewModel.detectInTrace(it)
            },
            onPickFile = { filePicker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) },
            onDismiss = { showTracePicker = false },
        )
    }
}

/**
 * The dashcam switch and its viewfinder.
 *
 * The camera runs while recording does and this screen is showing -- the phone on
 * the dashboard visibly recording -- and stops with either. The screen is kept on
 * meanwhile, as a dashcam's would be.
 */
@Composable
private fun DashcamCard(
    on: Boolean,
    recording: Boolean,
    active: Boolean,
    dashcam: Dashcam,
    onToggle: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { keepScreenOn = true } }

    InfoCard(title = stringResource(R.string.live_dashcam_title)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(
                    when {
                        !on -> R.string.live_dashcam_off
                        active -> R.string.live_dashcam_recording
                        recording -> R.string.live_dashcam_starting
                        else -> R.string.live_dashcam_ready
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = on, onCheckedChange = onToggle)
        }
        if (on) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxWidth().height(180.dp),
            )
            DisposableEffect(recording, owner) {
                if (recording) dashcam.start(owner, previewView.surfaceProvider)
                onDispose { dashcam.stop() }
            }
        }
    }
}

@Composable
private fun RecordingControls(
    isRecording: Boolean,
    saving: Boolean,
    canSave: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isRecording) {
            Button(onClick = onStop, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Stop, contentDescription = null)
                Text(
                    text = stringResource(R.string.live_stop),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        } else {
            Button(onClick = onStart, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.FiberManualRecord, contentDescription = null)
                Text(
                    text = stringResource(R.string.live_start),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        OutlinedButton(
            onClick = onSave,
            enabled = canSave && !saving,
            modifier = Modifier.weight(1f),
        ) {
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Filled.Save, contentDescription = null)
            }
            Text(
                text = stringResource(R.string.live_save),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun SampleRateCard(status: RecorderStatus) {
    InfoCard(title = stringResource(R.string.live_rates_title)) {
        // The fused rate is the one that matters: it is what actually lands in the
        // ring buffer and what the detector will see.
        RateRow(stringResource(R.string.live_rate_fused), status.rates.fusedImuHz, emphasise = true)
        RateRow(stringResource(R.string.live_rate_accelerometer), status.rates.accelerometerHz)
        RateRow(stringResource(R.string.live_rate_linear), status.rates.linearAccelerationHz)
        RateRow(stringResource(R.string.live_rate_gyroscope), status.rates.gyroscopeHz)
        RateRow(stringResource(R.string.live_rate_rotation), status.rates.rotationVectorHz)
    }
}

@Composable
private fun RateRow(label: String, hz: Float, emphasise: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = if (emphasise) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.bodySmall
            },
        )
        Text(
            text = stringResource(R.string.live_hz, hz),
            style = if (emphasise) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.bodySmall
            },
        )
    }
}

@Composable
private fun GpsCard(gps: GpsStatus) {
    InfoCard(title = stringResource(R.string.live_gps_title)) {
        val state = when {
            !gps.permissionGranted -> stringResource(R.string.live_gps_no_permission)
            !gps.providerEnabled -> stringResource(R.string.live_gps_disabled)
            gps.hasFix -> stringResource(R.string.live_gps_fix)
            else -> stringResource(R.string.live_gps_searching)
        }
        Text(text = state, style = MaterialTheme.typography.bodyMedium)

        gps.satellitesUsed?.let {
            Text(
                text = stringResource(R.string.live_gps_satellites, it),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        gps.accuracyM?.let {
            Text(
                text = stringResource(R.string.live_gps_accuracy, it),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        gps.speedMps?.let {
            Text(
                text = stringResource(R.string.live_gps_speed, it * 3.6f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Near-misses this ride, for fleets: counts only, nothing about where or when. */
@Composable
private fun NearMissCard(status: RecorderStatus) {
    InfoCard(title = stringResource(R.string.live_near_miss_title)) {
        Text(
            text = stringResource(R.string.live_near_miss_harsh, status.harshSpeedChanges),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.live_near_miss_swerves, status.sharpSwerves),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.live_near_miss_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BufferCard(status: RecorderStatus) {
    InfoCard(title = stringResource(R.string.live_buffer_title)) {
        Text(
            text = stringResource(
                R.string.live_buffer_summary,
                status.bufferedSeconds,
                status.bufferedImuSamples,
                status.bufferedGpsFixes,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun WarningCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

private fun requiredPermissions(): Array<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    // Footsteps, so a fall while walking is not saved as a crash.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        add(Manifest.permission.ACTIVITY_RECOGNITION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}.toTypedArray()

private fun Context.hasRequiredPermissions(): Boolean = requiredPermissions().all {
    ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
}
