package com.crashreplay.feature.replay3d

import android.opengl.GLSurfaceView
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.crashreplay.core.reconstruction.EventTimeline

/**
 * The 3D replay.
 *
 * Shows the same reconstruction as the 2D view from a camera the viewer can move.
 * Nothing here is new evidence -- the track, the headings, the events and the impact
 * all come from the timeline, and the 3D view is a second way of reading them, not a
 * second opinion.
 */
@Composable
fun Replay3dView(
    timeline: EventTimeline,
    positionMs: Long,
    modifier: Modifier = Modifier,
    height: Dp = 320.dp,
    /** Playback controls, placed directly under the view so both fit on screen. */
    controls: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = remember(context) { VehicleSettings(context.applicationContext) }
    var vehicleType by remember { mutableStateOf(settings.vehicleType) }

    val scene = remember(timeline, vehicleType) { SceneGeometry(timeline, vehicleType) }
    // The viewer owns the angle and zoom; the target is always the vehicle.
    var camera by remember(timeline, vehicleType) { mutableStateOf(OrbitCamera.following(scene)) }

    val renderer = remember(timeline) { ReplayRenderer() }
    var surface by remember { mutableStateOf<GLSurfaceView?>(null) }

    LaunchedEffect(scene) {
        // One line per scene, so a camera that looks wrong on a device can be checked
        // against the numbers rather than argued about.
        android.util.Log.i(
            "CR/Replay3d",
            "scene ${scene.vehicle.type} roadBearing=${scene.roadBearingDeg} " +
                "yaw=${camera.yawDeg} pitch=${camera.pitchDeg} distance=${camera.distance}",
        )
    }

    // The renderer reads these on the GL thread; re-render only when something moved.
    LaunchedEffect(scene, positionMs, camera) {
        val at = scene.vehiclePoseAt(positionMs)?.position ?: scene.centre
        renderer.scene = scene
        renderer.positionMs = positionMs
        renderer.camera = camera.copy(target = at.copy(y = OrbitCamera.TARGET_HEIGHT_M * scene.scale))
        surface?.requestRender()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, surface) {
        val view = surface
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .pointerInput(timeline) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        camera = camera
                            .orbitedBy(
                                deltaYawDeg = -pan.x * DEGREES_PER_PIXEL,
                                deltaPitchDeg = pan.y * DEGREES_PER_PIXEL,
                            )
                            .zoomedBy(1f / zoom)
                    }
                },
        ) {
            AndroidView(
                factory = { context ->
                    GLSurfaceView(context).apply {
                        setEGLContextClientVersion(3)
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        surface = this
                    }
                },
                modifier = Modifier.fillMaxWidth().height(height),
            )

            // Dragging can swing the camera round to the front of the vehicle, where the
            // route appears to run the wrong way. Seen on the device once and not
            // reproduced; either way a viewer needs a way back without leaving the screen.
            FilledTonalButton(
                onClick = { camera = OrbitCamera.following(scene) },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) {
                Text("Reset view", style = MaterialTheme.typography.labelMedium)
            }
        }

        controls()

        // The colour is never the only statement: the same claim, in words, with its
        // confidence -- or the plain statement that no side is being claimed.
        Text(
            text = scene.impactHighlight.caption,
            style = MaterialTheme.typography.bodySmall,
            color = if (scene.impactHighlight.isVisible) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )

        scene.fallCaption?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall)
        }

        Legend(toScale = scene.isToScale)

        // A setting, answered once and remembered; it belongs below the replay, not
        // between the viewer and the controls.
        VehiclePicker(
            selected = vehicleType,
            onSelect = {
                vehicleType = it
                settings.vehicleType = it
            },
        )
    }
}

/**
 * What every colour on the 3D view means.
 *
 * Added after the first version was shown to the person it is for: a red line, a green
 * line and a blue plane, with nothing to say which was which. A view that needs its
 * author standing beside it to explain has not finished being built.
 */
@Composable
private fun Legend(toScale: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LegendItem(SceneGeometry.TRAIL_COLOUR, "Route travelled", LegendShape.LINE)
            LegendItem(SceneGeometry.IMPACT_COLOUR, "Impact", LegendShape.RING)
            LegendItem(SceneGeometry.EVENT_COLOUR, "Braking, swerve, fall", LegendShape.RING)
        }
        Text(
            // Said because it is true and a viewer would otherwise assume the opposite:
            // the phone recorded where the vehicle went, not the road it went along.
            text = "The road is drawn along the recorded route for orientation. " +
                "The real road layout was not recorded." +
                // A short route is drawn with smaller scenery so it is not hidden
                // under the vehicle. Said, because a viewer would assume life size.
                if (toScale) "" else " Vehicle and road are drawn smaller than life " +
                    "so this short route stays visible; the route itself is to scale.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class LegendShape { LINE, RING }

@Composable
private fun LegendItem(colour: Colour, label: String, shape: LegendShape) {
    val swatch = Color(colour.r, colour.g, colour.b, colour.a)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(modifier = Modifier.size(width = 18.dp, height = 12.dp)) {
            when (shape) {
                LegendShape.LINE -> drawLine(
                    color = swatch,
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = size.height / 3f,
                )

                LegendShape.RING -> drawCircle(
                    color = swatch,
                    radius = size.height / 2f - 1.5f,
                    style = Stroke(width = 3f),
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun VehiclePicker(selected: VehicleType, onSelect: (VehicleType) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VehicleType.entries.forEach { type ->
            FilterChip(
                selected = selected == type,
                onClick = { onSelect(type) },
                label = { Text(type.label) },
            )
        }
    }
}

/**
 * Drag sensitivity.
 *
 * Tuned so a full sweep across a phone turns the scene about halfway round: enough to
 * inspect the manoeuvre, not so much that a judge spins past it.
 */
private const val DEGREES_PER_PIXEL = 0.22f
