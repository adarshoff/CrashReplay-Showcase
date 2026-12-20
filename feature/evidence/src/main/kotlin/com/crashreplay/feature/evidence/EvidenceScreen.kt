package com.crashreplay.feature.evidence

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.core.storage.EvidenceEntity
import com.crashreplay.core.storage.EvidenceKind
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the camera is being used for on this visit. */
private enum class CaptureIntent { DAMAGE, PLATE }

@Composable
fun EvidenceScreen(
    modifier: Modifier = Modifier,
    viewModel: EvidenceViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val evidence by viewModel.evidence.collectAsState()
    val plate by viewModel.plate.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    val controller = remember { CaptureController() }
    var intent by remember { mutableStateOf<CaptureIntent?>(null) }
    var hasCamera by remember { mutableStateOf(context.hasCameraPermission()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasCamera = granted }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EvidenceEvent.Saved -> snackbar.showSnackbar(event.what)
                is EvidenceEvent.Failed -> snackbar.showSnackbar(event.reason)
            }
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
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
                text = "Evidence",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                text = "Photographs and the number plate are stored encrypted on this " +
                    "phone, alongside the sensor record.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when {
                !hasCamera -> PermissionPrompt {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }

                intent != null -> CameraPane(
                    controller = controller,
                    busy = busy,
                    onCancel = { intent = null },
                    onShutter = {
                        val forWhat = intent
                        scope.launch {
                            controller.capture(context).fold(
                                onSuccess = { jpeg ->
                                    intent = null
                                    when (forWhat) {
                                        CaptureIntent.PLATE -> viewModel.scanPlate(jpeg)
                                        else -> viewModel.savePhoto(jpeg)
                                    }
                                },
                                onFailure = { snackbar.showSnackbar("Could not take the photo") },
                            )
                        }
                    },
                )

                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { intent = CaptureIntent.DAMAGE },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null)
                        Text("Damage photo", Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(
                        onClick = { intent = CaptureIntent.PLATE },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.DirectionsCar, contentDescription = null)
                        Text("Scan plate", Modifier.padding(start = 8.dp))
                    }
                }
            }

            EvidenceList(evidence, onDelete = viewModel::delete)
        }
    }

    when (val p = plate) {
        is PlateState.Scanning -> ScanningDialog()
        is PlateState.Confirming -> PlateConfirmDialog(
            state = p,
            onEdit = viewModel::editPlate,
            onConfirm = viewModel::confirmPlate,
            onDismiss = viewModel::cancelPlate,
        )
        PlateState.Idle -> Unit
    }
}

@Composable
private fun CameraPane(
    controller: CaptureController,
    busy: Boolean,
    onCancel: () -> Unit,
    onShutter: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CameraPreview(
            controller = controller,
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onShutter, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(if (busy) "Saving…" else "Capture")
            }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun ScanningDialog() {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        title = { Text("Reading the plate") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text("Running on this device…", Modifier.padding(start = 16.dp))
            }
        },
    )
}

/**
 * The confirmation step DESIGN.md requires.
 *
 * The reading is always presented as a suggestion in an editable field, never applied
 * silently. Saving is blocked until the text looks like a plate, so an empty or
 * half-read value cannot slip into a report as though the camera had produced it.
 */
@Composable
private fun PlateConfirmDialog(
    state: PlateState.Confirming,
    onEdit: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check the number plate") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = state.candidate.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.candidate.recognised) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                OutlinedTextField(
                    value = state.edited,
                    onValueChange = onEdit,
                    label = { Text("Number plate") },
                    singleLine = true,
                    isError = !state.canSave,
                    supportingText = {
                        Text(
                            if (state.canSave) {
                                "Correct it if the reading is wrong."
                            } else {
                                "Enter a plate such as TN 01 AB 1234."
                            },
                        )
                    },
                )
                if (state.candidate.raw.isNotBlank()) {
                    Text(
                        text = "Device read: ${state.candidate.raw}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = state.canSave) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PermissionPrompt(onRequest: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Camera access is needed to photograph damage and read a number plate. " +
                    "Photos stay on this phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onRequest) { Text("Allow camera") }
        }
    }
}

@Composable
private fun EvidenceList(items: List<EvidenceEntity>, onDelete: (EvidenceEntity) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Attached to this incident", style = MaterialTheme.typography.titleSmall)

            if (items.isEmpty()) {
                Text(
                    "Nothing attached yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }

            items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (item.kind == EvidenceKind.PLATE.name) {
                            Icons.Filled.DirectionsCar
                        } else {
                            Icons.Filled.CameraAlt
                        },
                        contentDescription = null,
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            text = item.text ?: "Damage photograph",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = TIMESTAMP.format(Date(item.capturedUtcMs)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        item.note?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = { onDelete(item) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete")
                    }
                }
            }
        }
    }
}

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private val TIMESTAMP = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
