package com.crashreplay.feature.replay

import android.media.MediaPlayer
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.crashreplay.core.storage.VideoClip
import kotlin.math.abs

/**
 * The dashcam video at the replay's current moment.
 *
 * The replay's clock leads and the video follows: the scrubber, the 3D view, the graphs
 * and this panel all show one instant. Position maps to video time through the sensor
 * clock -- replay 0 is [referenceNanos], each clip knows its first frame on that clock.
 */
@Composable
fun DashcamVideoPanel(
    clips: List<VideoClip>,
    referenceNanos: Long,
    positionMs: Long,
    playing: Boolean,
    speed: Float,
    modifier: Modifier = Modifier,
    /** True when replay position 0 is an impact (not the start of a saved ride). */
    referenceIsImpact: Boolean = true,
) {
    if (clips.isEmpty()) return
    val targetNanos = referenceNanos + positionMs * 1_000_000
    val clip = clips.lastOrNull { it.startNanos <= targetNanos } ?: clips.first()
    val offsetMs = ((targetNanos - clip.startNanos) / 1_000_000).toInt()

    var player by remember(clip) { mutableStateOf<MediaPlayer?>(null) }
    var seeking by remember(clip) { mutableStateOf(false) }
    val inRange = player?.let { offsetMs in 0..it.duration } ?: false

    Box(modifier = modifier.fillMaxWidth().height(PANEL_HEIGHT).background(Color.Black)) {
        AndroidView(
            factory = { context -> VideoView(context) },
            update = { view ->
                if (view.tag != clip.file.path) {
                    view.tag = clip.file.path
                    player = null
                    view.setOnPreparedListener { mp ->
                        mp.setVolume(0f, 0f)
                        mp.setOnSeekCompleteListener { seeking = false }
                        player = mp
                    }
                    view.setVideoPath(clip.file.path)
                }
            },
            modifier = Modifier.align(Alignment.Center),
        )
        // The moment the sensors put the impact, marked on the picture itself.
        if (inRange && positionMs in -IMPACT_MARK_MS..IMPACT_MARK_MS && referenceIsImpact) {
            Text(
                text = "IMPACT",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCCD32F2F))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        Text(
            text = if (inRange) "Dashcam" else "No video at this moment",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.TopStart)
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }

    // Follow the replay. While playing, the video runs on its own clock after one
    // exact seek: measured on the iQOO 15, re-seeking every time it drifted 250 ms
    // made it stutter and fall behind. It is pulled back only past [DRIFT_MS], and
    // never while a seek is still under way. Paused or scrubbing, it seeks exactly.
    LaunchedEffect(player, positionMs, playing) {
        val mp = player ?: return@LaunchedEffect
        runCatching {
            if (!inRange) {
                if (mp.isPlaying) mp.pause()
                return@runCatching
            }
            if (playing) {
                if (!mp.isPlaying) {
                    seeking = true
                    mp.seekTo(offsetMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                    mp.start()
                } else if (!seeking && abs(mp.currentPosition - offsetMs) > DRIFT_MS) {
                    seeking = true
                    mp.seekTo(offsetMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                }
            } else {
                if (mp.isPlaying) mp.pause()
                if (!seeking) {
                    seeking = true
                    mp.seekTo(offsetMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                }
            }
        }
    }
    LaunchedEffect(player, speed, playing) {
        val mp = player ?: return@LaunchedEffect
        // Setting a speed also starts playback, so only while the replay plays.
        if (playing) runCatching { mp.playbackParams = mp.playbackParams.setSpeed(speed) }
    }
}

private val PANEL_HEIGHT = 240.dp

/** Video drifting further than this from the replay clock is pulled back. */
private const val DRIFT_MS = 1_000

/** How long either side of the impact the IMPACT mark shows. */
private const val IMPACT_MARK_MS = 400L
