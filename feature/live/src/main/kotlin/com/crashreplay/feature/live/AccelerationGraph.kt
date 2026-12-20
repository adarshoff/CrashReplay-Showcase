package com.crashreplay.feature.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.max

/**
 * Live |linear acceleration| trace, in g.
 *
 * Drawn straight onto a Canvas from a FloatArray with no intermediate objects: this
 * repaints ~30 times a second, so per-frame allocation would show up as jank on the
 * very screen used to prove the sample rate is healthy.
 */
@Composable
fun AccelerationGraph(
    values: FloatArray,
    modifier: Modifier = Modifier,
    height: Dp = 160.dp,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val peak = values.maxOrNull() ?: 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Autoscale to whole g steps so the axis stays readable; floor of 2 g so a
            // stationary phone does not show noise magnified to full height.
            val ceiling = max(2f, ceil(peak))

            for (g in 1..ceiling.toInt()) {
                val y = size.height * (1f - g / ceiling)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
            }

            drawLine(
                color = gridColor,
                start = Offset(0f, size.height),
                end = Offset(size.width, size.height),
                strokeWidth = 2f,
            )

            if (values.size >= 2) {
                val stepX = size.width / (values.size - 1)
                val path = Path()
                for (i in values.indices) {
                    val x = i * stepX
                    val y = size.height * (1f - (values[i] / ceiling).coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path = path, color = lineColor, style = Stroke(width = 3f))
            }
        }

        if (values.isEmpty()) {
            Text(
                text = stringResource(R.string.live_graph_waiting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            Text(
                text = stringResource(R.string.live_graph_peak, formatG(peak)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            )
        }
    }
}

internal fun formatG(value: Float): String = "%.2f".format(value)
