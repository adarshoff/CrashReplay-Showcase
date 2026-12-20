package com.crashreplay.feature.replay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.ImpactZone
import com.crashreplay.core.reconstruction.PathPoint
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Precomputed screen geometry for one timeline.
 *
 * Built once per timeline rather than per frame. The canvas redraws ~60 times a
 * second while scrubbing, and recomputing bounds and projecting 750 points on every
 * one of those frames is exactly the kind of work that turns a smooth replay into a
 * stuttering one.
 */
class PathGeometry(val timeline: EventTimeline) {
    private val points: List<PathPoint> = timeline.path

    private val minX = points.minOfOrNull { it.x } ?: 0f
    private val maxX = points.maxOfOrNull { it.x } ?: 0f
    private val minY = points.minOfOrNull { it.y } ?: 0f
    private val maxY = points.maxOfOrNull { it.y } ?: 0f

    /** Square extent so the track is never stretched along one axis. */
    private val extent = max(max(maxX - minX, maxY - minY), MIN_EXTENT_M)
    private val centreX = (minX + maxX) / 2f
    private val centreY = (minY + maxY) / 2f

    val isEmpty: Boolean get() = points.isEmpty()
    val metresAcross: Float get() = extent

    /** Maps a track point into canvas coordinates, with north up. */
    fun project(p: PathPoint, size: Size): Offset {
        val scale = (min(size.width, size.height) - PADDING_PX * 2) / extent
        return Offset(
            x = size.width / 2f + (p.x - centreX) * scale,
            // Canvas y grows downwards; north has to grow upwards.
            y = size.height / 2f - (p.y - centreY) * scale,
        )
    }

    fun pointAt(tMs: Long): PathPoint? {
        if (points.isEmpty()) return null
        return points.lastOrNull { it.tMs <= tMs } ?: points.first()
    }

    private fun min(a: Float, b: Float) = if (a < b) a else b

    private companion object {
        const val PADDING_PX = 48f

        /**
         * Smallest view span, metres. Stops a stationary recording being zoomed in
         * until sensor noise looks like a journey, without leaving a short track --
         * a chair pushed a few metres, say -- marooned in the middle of the canvas.
         */
        const val MIN_EXTENT_M = 4f
    }
}

/**
 * Top-down view of the incident: the track, the vehicle at the scrubbed moment, and
 * markers where events occurred.
 *
 * North is up. The vehicle icon rotates with heading, so a swerve reads as a swerve
 * rather than as a wiggle in a line.
 */
@Composable
fun PathCanvas(
    geometry: PathGeometry,
    positionMs: Long,
    modifier: Modifier = Modifier,
    height: Dp = 280.dp,
) {
    val trackColor = MaterialTheme.colorScheme.outline
    val travelledColor = MaterialTheme.colorScheme.primary
    val vehicleColor = MaterialTheme.colorScheme.primary
    val impactColor = MaterialTheme.colorScheme.error
    val markerColor = MaterialTheme.colorScheme.tertiary

    val timeline = geometry.timeline
    // Event markers are fixed for a given timeline; resolve them once.
    val markers = remember(timeline) {
        timeline.events
            .filter { it.type != EventType.STOPPED }
            .mapNotNull { e -> geometry.pointAt(e.tMs)?.let { e.type to it } }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            if (geometry.isEmpty) return@Canvas

            drawTrack(geometry, timeline.path, positionMs, trackColor, travelledColor)

            markers.forEach { (type, point) ->
                val at = geometry.project(point, size)
                val colour = if (type == EventType.IMPACT) impactColor else markerColor
                drawCircle(color = colour, radius = 9f, center = at)
                drawCircle(color = colour.copy(alpha = 0.25f), radius = 20f, center = at)
            }

            geometry.pointAt(positionMs)?.let { here ->
                drawVehicle(geometry.project(here, size), here.headingDeg, vehicleColor)
            }
        }
    }
}

/** The whole track faintly, with the part already travelled picked out. */
private fun DrawScope.drawTrack(
    geometry: PathGeometry,
    points: List<PathPoint>,
    positionMs: Long,
    trackColor: Color,
    travelledColor: Color,
) {
    if (points.size < 2) return

    val full = Path()
    val travelled = Path()
    var startedTravelled = false

    points.forEachIndexed { i, p ->
        val o = geometry.project(p, size)
        if (i == 0) full.moveTo(o.x, o.y) else full.lineTo(o.x, o.y)

        if (p.tMs <= positionMs) {
            if (!startedTravelled) {
                travelled.moveTo(o.x, o.y)
                startedTravelled = true
            } else {
                travelled.lineTo(o.x, o.y)
            }
        }
    }

    drawPath(full, trackColor.copy(alpha = 0.35f), style = Stroke(width = 6f))
    if (startedTravelled) {
        drawPath(travelled, travelledColor, style = Stroke(width = 8f))
    }
}

/** A simple arrowhead, pointing along the heading. */
private fun DrawScope.drawVehicle(at: Offset, headingDeg: Float, color: Color) {
    translate(at.x, at.y) {
        // Heading is a compass bearing; the canvas rotates clockwise from up, which
        // happens to be the same sense, so no sign flip is needed here.
        rotate(degrees = headingDeg, pivot = Offset.Zero) {
            val body = Path().apply {
                moveTo(0f, -22f)
                lineTo(13f, 16f)
                lineTo(0f, 9f)
                lineTo(-13f, 16f)
                close()
            }
            drawPath(body, color)
        }
    }
}

/**
 * Arrow showing where the impact came from, drawn relative to the vehicle.
 *
 * Points inwards at the vehicle, because the force arrived rather than departed --
 * the same distinction the reconstruction is careful about, made visible.
 */
@Composable
fun ImpactArrow(
    directionDeg: Float,
    zone: ImpactZone,
    modifier: Modifier = Modifier,
    size: Dp = 120.dp,
) {
    val vehicleColor = MaterialTheme.colorScheme.onSurfaceVariant
    val arrowColor = MaterialTheme.colorScheme.error

    // size(), not height(): height alone leaves the width unconstrained inside a Row,
    // so the canvas collapses to nothing and the arrow renders as a smudge.
    Canvas(modifier = modifier.size(size)) {
        val centre = Offset(this.size.width / 2f, this.size.height / 2f)
        val radius = (kotlin.math.min(this.size.width, this.size.height) / 2f) - 14f

        // Vehicle outline, nose up.
        val body = Path().apply {
            moveTo(centre.x, centre.y - 26f)
            lineTo(centre.x + 15f, centre.y + 20f)
            lineTo(centre.x, centre.y + 12f)
            lineTo(centre.x - 15f, centre.y + 20f)
            close()
        }
        drawPath(body, vehicleColor.copy(alpha = 0.45f))

        // 0 deg is head-on, so the arrow starts directly ahead and rotates clockwise.
        val rad = Math.toRadians(directionDeg.toDouble())
        val from = Offset(
            centre.x + (radius * sin(rad)).toFloat(),
            centre.y - (radius * cos(rad)).toFloat(),
        )
        val towards = Offset(
            centre.x + (radius * 0.34f * sin(rad)).toFloat(),
            centre.y - (radius * 0.34f * cos(rad)).toFloat(),
        )

        drawLine(arrowColor, from, towards, strokeWidth = 9f)

        // Head, pointing inwards at the vehicle.
        val headAngle = rad + Math.PI
        val spread = Math.toRadians(26.0)
        listOf(headAngle - spread, headAngle + spread).forEach { a ->
            drawLine(
                arrowColor,
                towards,
                Offset(
                    towards.x - (26f * sin(a)).toFloat(),
                    towards.y + (26f * cos(a)).toFloat(),
                ),
                strokeWidth = 9f,
            )
        }
    }
}
