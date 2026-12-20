package com.crashreplay.feature.replay.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.crashreplay.core.reconstruction.EventType
import com.crashreplay.core.reconstruction.RideReview
import com.crashreplay.core.reconstruction.TimelineEvent
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.feature.replay.ReplayGraph
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Learn tab, for learners, driving schools and parents.
 *
 * The everyday use of the same black box: after a ride, see how fast, where the hard
 * brakes and swerves were, and what to work on. A crash is rare; learning to ride
 * smoothly happens every day, which is what keeps the recorder running when it counts.
 */
@Composable
fun LearnScreen(
    onOpenRide: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LearnViewModel = hiltViewModel(),
) {
    val rides by viewModel.rides.collectAsState()
    LaunchedEffect(Unit) { viewModel.opened.collect(onOpenRide) }

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier.padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Learn", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "For learners, driving schools and parents. Save a ride on the Live tab " +
                        "(Save last 30 s) and review it here: speed, hard brakes, swerves, " +
                        "and what to work on.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (viewModel.hasSample) {
            item {
                OutlinedButton(onClick = viewModel::trySample, modifier = Modifier.fillMaxWidth()) {
                    Text("Try a sample town ride")
                }
            }
        }
        if (rides.isEmpty()) {
            item {
                Text(
                    "No rides saved yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        items(rides, key = { it.id }) { ride -> RideCard(ride, onClick = { onOpenRide(ride.id) }) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RideCard(ride: IncidentEntity, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(DATE.format(Date(ride.createdUtcMs)), style = MaterialTheme.typography.titleMedium)
            Text(
                "%.0f s recorded · %s".format(
                    ride.durationMs / 1000f,
                    if (ride.hadGps) "speed from GPS" else "no GPS, speed estimated",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (ride.triggerSource == "TRACE") {
                Text(
                    "Sample ride from a trace file, not a real recording",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

/** One ride, read back: numbers first, then the habits, then the speed through it. */
@Composable
fun RideReviewScreen(
    onOpenReplay: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RideReviewViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    when (val s = state) {
        RideUiState.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is RideUiState.Failed -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(s.reason, modifier = Modifier.padding(24.dp))
        }
        is RideUiState.Ready -> RideReviewContent(s, onOpenReplay, modifier)
    }
}

@Composable
private fun RideReviewContent(
    state: RideUiState.Ready,
    onOpenReplay: (String) -> Unit,
    modifier: Modifier,
) {
    val review = state.review
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Ride review", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(DATE.format(Date(state.entity.createdUtcMs)), style = MaterialTheme.typography.bodyMedium)

        ScoreCard(review)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Top speed", review.topSpeedKmh?.let { "%.0f km/h".format(it) } ?: "—", Modifier.weight(1f))
            Stat("Average", review.averageSpeedKmh?.let { "%.0f km/h".format(it) } ?: "—", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Distance", "%.2f km".format(review.distanceKm), Modifier.weight(1f))
            Stat("Duration", "%.0f s".format(review.durationSeconds), Modifier.weight(1f))
        }
        if (!review.speedMeasured) {
            Text(
                "No GPS fix: speed and distance are estimated from motion sensors.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        ReplayGraph(
            series = state.speed,
            timeline = state.timeline,
            positionMs = state.timeline.speedSeriesKmh.firstOrNull()?.tMs ?: 0L,
            label = "Speed",
            unit = "km/h",
            lineColor = MaterialTheme.colorScheme.primary,
        )

        Text("What to work on", style = MaterialTheme.typography.titleMedium)
        review.tips.forEach { tip ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tip.title, style = MaterialTheme.typography.titleSmall)
                    Text(tip.advice, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        val moments = (review.hardBrakes + review.hardAccelerations + review.swerves).sortedBy { it.tMs }
        if (moments.isNotEmpty()) {
            Text("Moments on this ride", style = MaterialTheme.typography.titleMedium)
            moments.forEach { MomentRow(it) }
        }

        Button(onClick = { onOpenReplay(state.entity.id) }, modifier = Modifier.fillMaxWidth()) {
            Text("Watch the full replay")
        }
        Text(
            "Score = 100 − ${RideReview.BRAKE_POINTS} per hard brake − ${RideReview.ACCEL_POINTS} per hard " +
                "acceleration − ${RideReview.SWERVE_POINTS} per sharp swerve. Hard brake or acceleration: " +
                "0.35 g held 250 ms. Sharp swerve: turning 18°/s for 200 ms.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun ScoreCard(review: RideReview) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${review.score}",
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
            )
            Column(Modifier.padding(start = 16.dp)) {
                Text("Smooth-riding score", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${review.hardBrakes.size} hard brake(s) · ${review.hardAccelerations.size} hard " +
                        "acceleration(s) · ${review.swerves.size} sharp swerve(s)",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun MomentRow(event: TimelineEvent) {
    val what = when (event.type) {
        EventType.HARD_BRAKE -> "Hard brake" + (event.peakG?.let { " · %.2f g".format(it) } ?: "")
        EventType.HARD_ACCEL -> "Hard acceleration" + (event.peakG?.let { " · %.2f g".format(it) } ?: "")
        EventType.SWERVE_LEFT -> "Sharp swerve left" + (event.yawRateDps?.let { " · %.0f°/s".format(it) } ?: "")
        EventType.SWERVE_RIGHT -> "Sharp swerve right" + (event.yawRateDps?.let { " · %.0f°/s".format(it) } ?: "")
        else -> event.type.name
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("%.1f s".format(event.tMs / 1000f), style = MaterialTheme.typography.bodyMedium)
        Text(what, style = MaterialTheme.typography.bodyMedium)
    }
}

private val DATE = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
