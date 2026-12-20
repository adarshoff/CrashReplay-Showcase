package com.crashreplay.feature.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.crashreplay.core.sensors.PlaybackState
import com.crashreplay.core.sensors.PlaybackStatus

/**
 * Shown instead of the live controls while a trace is playing.
 *
 * Deliberately loud about the fact that this is a file: everything above it on the
 * screen is rendered from the same code path as live sensors, so without this banner
 * there would be nothing to tell the two apart.
 */
@Composable
fun PlaybackBar(
    playback: PlaybackStatus,
    onToggle: () -> Unit,
    onSpeed: (Float) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggle) {
                    Icon(
                        imageVector = when (playback.state) {
                            PlaybackState.PLAYING -> Icons.Filled.Pause
                            PlaybackState.FINISHED -> Icons.Filled.Replay
                            else -> Icons.Filled.PlayArrow
                        },
                        contentDescription = null,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.playback_title,
                            playback.sourceName.orEmpty(),
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            R.string.playback_position,
                            playback.positionMs / 1000.0,
                            playback.durationMs / 1000.0,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                IconButton(onClick = onExit) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.playback_exit))
                }
            }

            LinearProgressIndicator(
                progress = { playback.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.25f, 0.5f, 1f).forEach { speed ->
                    FilterChip(
                        selected = playback.speed == speed,
                        onClick = { onSpeed(speed) },
                        label = { Text(stringResource(R.string.playback_speed, speed)) },
                    )
                }
            }
        }
    }
}
