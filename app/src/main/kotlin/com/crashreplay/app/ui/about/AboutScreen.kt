package com.crashreplay.app.ui.about

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.AirplanemodeInactive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.crashreplay.ai.llm.LlmStatus
import com.crashreplay.ai.stt.SttStatus
import com.crashreplay.app.R

/**
 * About / Privacy.
 *
 * This screen is a demo proof point, not decoration: it reads the app's own
 * permission list back from [PackageManager] at runtime, so what is shown is the
 * MERGED manifest of the installed APK -- including anything a library dragged in.
 * See DESIGN.md, constraint #1.
 *
 * The same rule holds for everything else here. Airplane mode is read live from the
 * system, not assumed. The AI cards show the model actually installed, the
 * accelerator it actually loaded on, and times actually measured on this phone this
 * session -- a blank until it has happened, never a figure from a spec sheet.
 */
@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    viewModel: AboutViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val info = remember(context) { context.readPermissionInfo() }
    val airplaneMode = rememberAirplaneMode()
    val ai by viewModel.ai.collectAsState()
    val importMessage by viewModel.importMessage.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.importModels(uris) }

    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.about_title),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        item {
            Text(
                text = stringResource(R.string.about_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item { InternetProofCard(hasInternet = info.hasInternetPermission) }
        item { AirplaneModeCard(on = airplaneMode) }

        item { SectionHeader(R.string.about_ai_header) }
        ai?.let { status ->
            item { LanguageModelCard(status.llm, loading, onLoad = viewModel::loadModelNow) }
            item { SpeechModelCard(status.stt) }
            item {
                ModelImportCard(
                    message = importMessage,
                    onPick = { importLauncher.launch(arrayOf("*/*")) },
                )
            }
        }
        item {
            Text(
                text = stringResource(R.string.about_ai_role),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { SectionHeader(R.string.about_storage_header) }
        item {
            InfoCard(
                icon = Icons.Filled.Lock,
                title = stringResource(R.string.about_storage_title),
                lines = listOf(stringResource(R.string.about_storage_body)),
            )
        }

        item { SectionHeader(R.string.about_permissions_header) }

        if (info.permissions.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.about_permissions_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(info.permissions) { permission ->
                Column {
                    Text(text = permission, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.about_version, info.versionName),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun AirplaneModeCard(on: Boolean) {
    InfoCard(
        icon = if (on) Icons.Filled.AirplanemodeActive else Icons.Filled.AirplanemodeInactive,
        title = stringResource(if (on) R.string.about_airplane_on else R.string.about_airplane_off),
        lines = listOf(stringResource(R.string.about_airplane_body)),
        highlighted = on,
    )
}

/**
 * Installs model files without adb: send them to the phone any way (vivo Office Kit
 * file transfer, a USB copy), then pick them here.
 */
@Composable
private fun ModelImportCard(message: String?, onPick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.about_import_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onPick) { Text(stringResource(R.string.about_import_button)) }
            message?.let { Text(text = it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun LanguageModelCard(status: LlmStatus, loading: Boolean, onLoad: () -> Unit) {
    val model = status.installedModel
    val lines = if (model == null) {
        listOf(
            stringResource(R.string.about_model_missing),
            stringResource(R.string.about_model_dir, status.modelDir.orEmpty()),
        )
    } else {
        listOfNotNull(
            stringResource(R.string.about_model_name, model, status.runtime),
            status.accelerator?.let { stringResource(R.string.about_llm_runs_on, it.name) }
                ?: stringResource(R.string.about_model_not_loaded),
            status.loadMs?.let { stringResource(R.string.about_model_load, it / 1000f) },
            status.lastGenerateMs?.let { stringResource(R.string.about_llm_last, it / 1000f) },
        ) + status.failedAttempts.map { stringResource(R.string.about_llm_tried, it) }
    }
    InfoCard(
        icon = Icons.Filled.Memory,
        title = stringResource(R.string.about_llm_title),
        lines = lines,
        action = if (model != null && status.accelerator == null) {
            {
                Button(onClick = onLoad, enabled = !loading) {
                    Text(stringResource(if (loading) R.string.about_llm_loading else R.string.about_llm_load))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun SpeechModelCard(status: SttStatus) {
    val model = status.installedModel
    val lastAudio = status.lastAudioSeconds
    val lastMs = status.lastTranscribeMs
    val lines = if (model == null) {
        listOf(
            stringResource(R.string.about_model_missing),
            stringResource(R.string.about_model_dir, status.modelDir.orEmpty()),
        )
    } else {
        listOfNotNull(
            stringResource(R.string.about_model_name, model, status.runtime),
            // whisper.cpp is built CPU-only (docs/decisions.md, Phase 7); said plainly.
            stringResource(R.string.about_stt_runs_on),
            status.loadMs?.let { stringResource(R.string.about_model_load, it / 1000f) },
            if (lastAudio != null && lastMs != null) {
                stringResource(R.string.about_stt_last, lastAudio, lastMs / 1000f)
            } else {
                null
            },
        )
    }
    InfoCard(
        icon = Icons.Filled.Mic,
        title = stringResource(R.string.about_stt_title),
        lines = lines,
    )
}

@Composable
private fun InfoCard(
    icon: ImageVector,
    title: String,
    lines: List<String>,
    highlighted: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                lines.forEach {
                    Text(text = it, style = MaterialTheme.typography.bodySmall)
                }
                action?.invoke()
            }
        }
    }
}

/**
 * Airplane mode as the system reports it, updated live: flipping it from the quick
 * settings during the demo changes this card while the audience watches.
 */
@Composable
private fun rememberAirplaneMode(): Boolean {
    val context = LocalContext.current
    val state = remember { mutableStateOf(context.isAirplaneModeOn()) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                state.value = context.isAirplaneModeOn()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state.value
}

private fun Context.isAirplaneModeOn(): Boolean =
    Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

@Composable
private fun InternetProofCard(hasInternet: Boolean) {
    val ok = !hasInternet
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            // Either state is by design now: no network at all, or network only on the
            // rider's explicit Send.
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
            )
            Text(
                text = stringResource(
                    if (ok) R.string.about_no_internet_yes else R.string.about_no_internet_no,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private data class PermissionInfo(
    val permissions: List<String>,
    val hasInternetPermission: Boolean,
    val versionName: String,
)

private fun Context.readPermissionInfo(): PermissionInfo {
    val flags = PackageManager.GET_PERMISSIONS
    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageInfo(
            packageName,
            PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, flags)
    }

    val requested = packageInfo.requestedPermissions?.toList().orEmpty().sorted()
    return PermissionInfo(
        permissions = requested,
        hasInternetPermission = requested.any { it == Manifest.permission.INTERNET },
        versionName = packageInfo.versionName.orEmpty(),
    )
}
