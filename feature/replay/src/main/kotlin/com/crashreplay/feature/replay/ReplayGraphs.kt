package com.crashreplay.feature.replay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.crashreplay.core.reconstruction.Confidence
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.EventType
import kotlin.math.ceil
import kotlin.math.max

/** One series ready to plot: normalised y in 0..1 against tMs. */
class GraphSeries(
    val times: LongArray,
    val values: FloatArray,
    val maxValue: Float,
) {
    val isEmpty: Boolean get() = times.isEmpty()

    companion object {
        fun of(points: List<Pair<Long, Float>>, floor: Float): GraphSeries {
            val maxV = max(points.maxOfOrNull { it.second } ?: 0f, floor)
            return GraphSeries(
                times = LongArray(points.size) { points[it].first },
                values = FloatArray(points.size) { points[it].second },
                maxValue = ceil(maxV),
            )
        }
    }
}

/**
 * Speed and g-force over the incident window, sharing one time axis with the replay.
 *
 * Both series and their event markers are precomputed per timeline. Only the playhead
 * moves between frames, which is what keeps scrubbing smooth.
 */
@Composable
fun ReplayGraph(
    series: GraphSeries,
    timeline: EventTimeline,
    positionMs: Long,
    label: String,
    unit: String,
    lineColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 110.dp,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val playheadColor = MaterialTheme.colorScheme.onSurface
    val impactColor = MaterialTheme.colorScheme.error
    val markerColor = MaterialTheme.colorScheme.tertiary

    val spanStart = remember(series) { series.times.firstOrNull() ?: 0L }
    val spanEnd = remember(series) { series.times.lastOrNull() ?: 1L }
    val markers = remember(timeline) { timeline.events.map { it.type to it.tMs } }

    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            if (series.isEmpty) return@Canvas
            val span = (spanEnd - spanStart).coerceAtLeast(1L).toFloat()
            fun xOf(tMs: Long) = size.width * ((tMs - spanStart) / span)

            drawLine(
                gridColor,
                Offset(0f, size.height),
                Offset(size.width, size.height),
                strokeWidth = 2f,
            )

            // Event markers behind the trace, so the data stays readable on top.
            markers.forEach { (type, tMs) ->
                val x = xOf(tMs)
                val colour = if (type == EventType.IMPACT) impactColor else markerColor
                drawLine(
                    colour.copy(alpha = 0.5f),
                    Offset(x, 0f),
                    Offset(x, size.height),
                    strokeWidth = if (type == EventType.IMPACT) 4f else 2f,
                )
            }

            val path = Path()
            for (i in series.times.indices) {
                val x = xOf(series.times[i])
                val y = size.height * (1f - (series.values[i] / series.maxValue).coerceIn(0f, 1f))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, lineColor, style = Stroke(width = 4f))

            val playX = xOf(positionMs)
            drawLine(
                playheadColor,
                Offset(playX, 0f),
                Offset(playX, size.height),
                strokeWidth = 3f,
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 4.dp, top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "max ${"%.1f".format(series.maxValue)} $unit",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Builds both series once for a timeline. */
fun speedSeriesOf(timeline: EventTimeline): GraphSeries =
    GraphSeries.of(timeline.speedSeriesKmh.map { it.tMs to it.v }, floor = 10f)

/**
 * Horizontal g over time, taken from the track rather than re-derived.
 *
 * The replay shows what the timeline says; recomputing acceleration here would give
 * the screen its own opinion, and two answers that can disagree is worse than one.
 */
fun gForceSeriesOf(timeline: EventTimeline): GraphSeries {
    val byTime = timeline.events.associate { it.tMs to (it.peakG ?: 0f) }
    val points = timeline.path.map { p ->
        p.tMs to (byTime[p.tMs] ?: 0f)
    }
    // Events are sparse, so interpolate a decaying pulse around each one to give the
    // graph a shape rather than a row of spikes at single samples.
    val values = FloatArray(points.size)
    timeline.events.forEach { e ->
        val peak = e.peakG ?: return@forEach
        points.forEachIndexed { i, (tMs, _) ->
            val dt = kotlin.math.abs(tMs - e.tMs).toFloat()
            val width = (e.durationMs ?: 200L).toFloat().coerceAtLeast(120f)
            if (dt <= width) {
                values[i] = max(values[i], peak * (1f - dt / width))
            }
        }
    }
    return GraphSeries(
        times = LongArray(points.size) { points[it].first },
        values = values,
        maxValue = ceil(max(values.maxOrNull() ?: 0f, 1f)),
    )
}

/** Short label for how much a value can be trusted. */
@Composable
fun confidenceLabel(confidence: Confidence): String = when (confidence) {
    Confidence.HIGH -> "high confidence"
    Confidence.MEDIUM -> "medium confidence"
    Confidence.LOW -> "low confidence"
}
