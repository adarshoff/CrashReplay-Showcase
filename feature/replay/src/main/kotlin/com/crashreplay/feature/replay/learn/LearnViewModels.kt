package com.crashreplay.feature.replay.learn

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.model.TraceCsv
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.Reconstructor
import com.crashreplay.core.reconstruction.RideReview
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.storage.TriggerSource
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.isMoment
import com.crashreplay.core.storage.placement
import com.crashreplay.feature.replay.GraphSeries
import com.crashreplay.feature.replay.speedSeriesOf
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The Learn tab: saved rides, newest first, and a sample ride to try it with. */
@HiltViewModel
class LearnViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: IncidentRepository,
) : ViewModel() {

    /** Rides are the saved moments: riding kept with no crash in it. */
    val rides: StateFlow<List<IncidentEntity>> = repository.observeAll()
        .map { all -> all.filter { it.isMoment }.sortedByDescending { it.createdUtcMs } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The bundled sample exists in debug builds, where the synthetic traces ship. */
    val hasSample: Boolean =
        runCatching { context.assets.list(SAMPLE_DIR)?.contains(SAMPLE_FILE) == true }.getOrDefault(false)

    private val _opened = Channel<String>(Channel.BUFFERED)
    /** Ride ids to open, once saved. */
    val opened = _opened.receiveAsFlow()

    /** Saves the sample town ride as a ride, marked as a trace, and opens it. */
    fun trySample() {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val trace = context.assets.open("$SAMPLE_DIR/$SAMPLE_FILE").reader()
                        .use { TraceCsv.readFromString(it.readText()) }
                    repository.saveMoment(trace, TriggerSource.TRACE, "ROAD").getOrThrow()
                }.getOrNull()
            }
            saved?.let { _opened.send(it.id) }
        }
    }

    private companion object {
        const val SAMPLE_DIR = "synthetic"
        const val SAMPLE_FILE = "city_ride.csv"
    }
}

sealed interface RideUiState {
    data object Loading : RideUiState
    data class Failed(val reason: String) : RideUiState
    data class Ready(
        val entity: IncidentEntity,
        val timeline: EventTimeline,
        val review: RideReview,
        val speed: GraphSeries,
    ) : RideUiState
}

/** One ride, read back for learning. */
@HiltViewModel
class RideReviewViewModel @Inject constructor(
    private val repository: IncidentRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val _state = MutableStateFlow<RideUiState>(RideUiState.Loading)
    val state: StateFlow<RideUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.value = withContext(Dispatchers.Default) {
                runCatching {
                    val incident = repository.get(incidentId)
                        ?: error("That ride is no longer stored on this device.")
                    val timeline = Reconstructor().reconstruct(
                        trace = incident.loadTrace(),
                        incidentId = incident.id,
                        impactNanos = incident.entity.impactOrNull(),
                        placement = incident.entity.placement(),
                    )
                    RideUiState.Ready(
                        entity = incident.entity,
                        timeline = timeline,
                        review = RideReview.of(timeline),
                        speed = speedSeriesOf(timeline),
                    )
                }.getOrElse { RideUiState.Failed(it.message ?: "Could not open the ride") }
            }
        }
    }
}
