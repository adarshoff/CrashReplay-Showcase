package com.crashreplay.feature.evidence

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.storage.EvidenceEntity
import com.crashreplay.core.storage.EvidenceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What the plate step is currently showing. */
sealed interface PlateState {
    data object Idle : PlateState
    data object Scanning : PlateState

    /**
     * A reading awaiting the user.
     *
     * [edited] starts as the suggestion and is whatever the user has typed since.
     * Nothing is stored until they accept it -- DESIGN.md: never auto-trust.
     */
    data class Confirming(
        val candidate: PlateCandidate,
        val edited: String,
        val jpeg: ByteArray,
    ) : PlateState {
        val canSave: Boolean get() = PlateNormalizer.isPlausible(edited)
    }
}

sealed interface EvidenceEvent {
    data class Saved(val what: String) : EvidenceEvent
    data class Failed(val reason: String) : EvidenceEvent
}

@HiltViewModel
class EvidenceViewModel @Inject constructor(
    private val repository: EvidenceRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val scanner = PlateScanner()

    val evidence: StateFlow<List<EvidenceEntity>> = repository.observeFor(incidentId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _plate = MutableStateFlow<PlateState>(PlateState.Idle)
    val plate: StateFlow<PlateState> = _plate.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _events = Channel<EvidenceEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** Stores a damage photograph, encrypted, against this incident. */
    fun savePhoto(jpeg: ByteArray) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            repository.savePhoto(incidentId, jpeg).fold(
                onSuccess = { _events.send(EvidenceEvent.Saved("Photo saved")) },
                onFailure = {
                    _events.send(EvidenceEvent.Failed(it.message ?: "Could not save photo"))
                },
            )
            _busy.value = false
        }
    }

    /** Runs OCR and presents the result for confirmation. Saves nothing yet. */
    fun scanPlate(jpeg: ByteArray) {
        _plate.value = PlateState.Scanning
        viewModelScope.launch {
            val candidate = withContext(Dispatchers.Default) { scanner.scan(jpeg) }
            _plate.value = PlateState.Confirming(
                candidate = candidate,
                edited = candidate.formatted,
                jpeg = jpeg,
            )
        }
    }

    fun editPlate(text: String) {
        val current = _plate.value as? PlateState.Confirming ?: return
        _plate.value = current.copy(edited = text.uppercase())
    }

    /**
     * Stores the plate the user accepted, and the photograph it was read from.
     *
     * The photo is kept alongside the text so the reading can be checked later
     * against the image it came from, rather than standing on its own.
     */
    fun confirmPlate() {
        val current = _plate.value as? PlateState.Confirming ?: return
        if (!current.canSave) return

        _busy.value = true
        viewModelScope.launch {
            repository.savePhoto(incidentId, current.jpeg, note = "Number plate photograph")
            repository.savePlate(
                incidentId = incidentId,
                confirmedText = current.edited.trim(),
                rawText = current.candidate.raw.takeIf { it.isNotBlank() },
            ).fold(
                onSuccess = {
                    _plate.value = PlateState.Idle
                    _events.send(EvidenceEvent.Saved("Plate saved as ${it.text}"))
                },
                onFailure = {
                    _events.send(EvidenceEvent.Failed(it.message ?: "Could not save plate"))
                },
            )
            _busy.value = false
        }
    }

    fun cancelPlate() {
        _plate.value = PlateState.Idle
    }

    fun delete(evidence: EvidenceEntity) {
        viewModelScope.launch { repository.delete(evidence) }
    }
}
