package com.crashreplay.feature.statement

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.ai.llm.ClaimExtractor
import com.crashreplay.ai.llm.LlmAvailability
import com.crashreplay.ai.llm.LocalLlm
import com.crashreplay.ai.stt.SpeechToText
import com.crashreplay.ai.stt.SttAvailability
import com.crashreplay.ai.stt.TranscriptionState
import com.crashreplay.core.reconstruction.ClaimResult
import com.crashreplay.core.reconstruction.ClaimVerifier
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.Reconstructor
import com.crashreplay.core.reconstruction.StatementRecord
import com.crashreplay.core.storage.EvidenceKind
import com.crashreplay.core.storage.EvidenceRepository
import com.crashreplay.core.storage.IncidentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.placement

/** What the statement screen is doing. */
enum class StatementPhase { IDLE, LISTENING, TRANSCRIBING, CHECKING, DONE, FAILED }

data class StatementUiState(
    val phase: StatementPhase = StatementPhase.IDLE,
    /** Text recognised so far, updated live while the rider speaks. */
    val transcript: String = "",
    val seconds: Float = 0f,
    val results: List<ClaimResult> = emptyList(),
    val warning: String? = null,
    val error: String? = null,
    /** Null until the models have been checked. */
    val sttAvailability: SttAvailability? = null,
    val llmAvailability: LlmAvailability? = null,
    val latencyMs: Long = 0,
    val accelerator: String? = null,
) {
    val canRecord: Boolean get() = phase == StatementPhase.IDLE || phase == StatementPhase.DONE
    val isBusy: Boolean
        get() = phase == StatementPhase.TRANSCRIBING || phase == StatementPhase.CHECKING

    /** True when either model is missing, so the screen can say which. */
    val modelsMissing: Boolean
        get() = sttAvailability is SttAvailability.ModelMissing ||
            llmAvailability is LlmAvailability.ModelMissing
}

@HiltViewModel
class StatementViewModel @Inject constructor(
    private val speechToText: SpeechToText,
    private val llm: LocalLlm,
    private val incidents: IncidentRepository,
    private val evidence: EvidenceRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val _state = MutableStateFlow(StatementUiState())
    val state: StateFlow<StatementUiState> = _state.asStateFlow()

    private var listenJob: Job? = null
    private var timeline: EventTimeline? = null

    init {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                sttAvailability = speechToText.availability(),
                llmAvailability = llm.availability(),
            )
            loadExistingStatement()
        }
    }

    /** Shows a previously recorded statement so it can be reviewed or replaced. */
    private suspend fun loadExistingStatement() {
        val stored = evidence.getFor(incidentId)
            .firstOrNull { it.kind == EvidenceKind.STATEMENT.name } ?: return

        evidence.readStatement(stored).onSuccess { record ->
            _state.value = _state.value.copy(
                phase = StatementPhase.DONE,
                transcript = record.transcript,
                results = record.results,
                warning = record.extractionWarning,
                latencyMs = record.latencyMs,
                accelerator = record.accelerator,
            )
        }
    }

    fun startRecording() {
        if (!_state.value.canRecord) return
        listenJob?.cancel()

        _state.value = _state.value.copy(
            phase = StatementPhase.LISTENING,
            transcript = "",
            results = emptyList(),
            warning = null,
            error = null,
        )

        listenJob = viewModelScope.launch {
            speechToText.listen().collect { update ->
                when (update) {
                    is TranscriptionState.Listening -> _state.value = _state.value.copy(
                        phase = StatementPhase.LISTENING,
                        transcript = update.partial,
                        seconds = update.seconds,
                    )

                    TranscriptionState.Transcribing ->
                        _state.value = _state.value.copy(phase = StatementPhase.TRANSCRIBING)

                    is TranscriptionState.Done -> check(update.transcript)

                    is TranscriptionState.Failed -> _state.value = _state.value.copy(
                        phase = StatementPhase.FAILED,
                        error = update.reason,
                    )

                    TranscriptionState.Idle -> Unit
                }
            }
        }
    }

    fun stopRecording() = speechToText.stop()

    /**
     * Extracts claims and checks them against the sensor record.
     *
     * The order matters and is the whole design: the model sees only [transcript],
     * then [ClaimVerifier] -- plain Kotlin -- decides what the data supports. The
     * model is never shown the timeline, so it cannot produce claims that flatter it.
     */
    private suspend fun check(transcript: String) {
        if (transcript.isBlank()) {
            _state.value = _state.value.copy(
                phase = StatementPhase.FAILED,
                error = "Nothing was recognised. Please try again.",
            )
            return
        }

        _state.value = _state.value.copy(
            phase = StatementPhase.CHECKING,
            transcript = transcript,
        )

        val outcome = withContext(Dispatchers.Default) {
            runCatching {
                val extraction = ClaimExtractor(llm).extract(transcript)
                val against = timeline ?: loadTimeline() ?: error(
                    "The sensor record for this incident could not be opened.",
                )
                timeline = against

                val results = ClaimVerifier().verifyAll(extraction.claims, against)
                Triple(results, extraction.warning, extraction)
            }
        }

        outcome.fold(
            onSuccess = { (results, warning, extraction) ->
                val record = StatementRecord(
                    transcript = transcript,
                    results = results,
                    recordedUtcMs = System.currentTimeMillis(),
                    extractionWarning = warning,
                    latencyMs = extraction.latencyMs,
                    accelerator = extraction.accelerator.name,
                )
                evidence.saveStatement(incidentId, record)

                _state.value = _state.value.copy(
                    phase = StatementPhase.DONE,
                    results = results,
                    warning = warning,
                    latencyMs = extraction.latencyMs,
                    accelerator = extraction.accelerator.name,
                )
            },
            onFailure = {
                _state.value = _state.value.copy(
                    phase = StatementPhase.FAILED,
                    error = it.message ?: "The statement could not be checked.",
                )
            },
        )
    }

    private suspend fun loadTimeline(): EventTimeline? = withContext(Dispatchers.Default) {
        val incident = incidents.get(incidentId) ?: return@withContext null
        runCatching {
            Reconstructor().reconstruct(
                trace = incident.loadTrace(),
                incidentId = incident.id,
                impactNanos = incident.entity.impactOrNull(),
                placement = incident.entity.placement(),
            )
        }.getOrNull()
    }

    override fun onCleared() {
        listenJob?.cancel()
        speechToText.stop()
        super.onCleared()
    }
}
