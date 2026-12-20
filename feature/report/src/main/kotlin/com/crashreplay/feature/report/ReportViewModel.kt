package com.crashreplay.feature.report

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.ai.llm.LocalLlm
import com.crashreplay.core.reconstruction.EventTimeline
import com.crashreplay.core.reconstruction.Reconstructor
import com.crashreplay.core.reconstruction.StatementRecord
import com.crashreplay.core.storage.EvidenceEntity
import com.crashreplay.core.storage.EvidenceKind
import com.crashreplay.core.storage.EvidenceRepository
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.core.storage.IncidentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import com.crashreplay.core.storage.impactOrNull
import com.crashreplay.core.storage.placement

enum class ReportPhase { LOADING, READY, WRITING, WRITTEN, FAILED }

data class ReportUiState(
    val phase: ReportPhase = ReportPhase.LOADING,
    /** Which language accompanies English. Null means English only. */
    val regionalLanguage: ReportLanguage? = ReportLanguage.HINDI,
    val document: ReportDocument? = null,
    val regionalDocument: ReportDocument? = null,
    val facts: ReportFacts? = null,
    val prose: ProseResult? = null,
    val pdf: File? = null,
    val error: String? = null,
) {
    val canWrite: Boolean get() = phase == ReportPhase.READY || phase == ReportPhase.WRITTEN
}

/**
 * Assembles the report and, on an explicit tap, writes the PDF.
 *
 * Nothing here decides what the report says. The timeline is reconstructed by
 * [Reconstructor], the claims were verified when the statement was recorded, and
 * [ReportNarrative] turns the two into sentences. This class moves data between them
 * and off the main thread.
 */
@HiltViewModel
class ReportViewModel @Inject constructor(
    private val application: Application,
    private val incidents: IncidentRepository,
    private val evidence: EvidenceRepository,
    private val llm: LocalLlm,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val incidentId: String = savedState.get<String>("incidentId").orEmpty()

    private val _state = MutableStateFlow(ReportUiState())
    val state: StateFlow<ReportUiState> = _state.asStateFlow()

    private var photoRows: List<EvidenceEntity> = emptyList()

    init {
        load()
    }

    fun selectLanguage(language: ReportLanguage?) {
        if (language == _state.value.regionalLanguage) return
        _state.value = _state.value.copy(regionalLanguage = language, pdf = null)
        rebuildRegional()
    }

    private fun load() = viewModelScope.launch {
        _state.value = _state.value.copy(phase = ReportPhase.LOADING, error = null)

        val assembled = runCatching { assemble() }.getOrElse {
            Log.e(TAG, "Could not assemble report facts", it)
            _state.value = _state.value.copy(
                phase = ReportPhase.FAILED,
                error = it.message ?: "The incident could not be opened.",
            )
            return@launch
        }

        // The model is asked for prose only after the facts are settled, and the
        // report stands without it -- see ReportProse.
        val prose = ReportProse(llm).write(assembled)

        _state.value = _state.value.copy(
            phase = ReportPhase.READY,
            facts = assembled,
            prose = prose,
            document = ReportNarrative.build(assembled, ReportLanguage.ENGLISH, prose.text),
            regionalDocument = _state.value.regionalLanguage
                ?.let { ReportNarrative.build(assembled, it) },
        )
    }

    private fun rebuildRegional() {
        val facts = _state.value.facts ?: return
        _state.value = _state.value.copy(
            regionalDocument = _state.value.regionalLanguage
                ?.let { ReportNarrative.build(facts, it) },
        )
    }

    private suspend fun assemble(): ReportFacts = withContext(Dispatchers.Default) {
        val incident = incidents.get(incidentId)
            ?: error("This incident is no longer stored on the device.")

        val trace = incident.loadTrace()
        val timeline: EventTimeline = Reconstructor().reconstruct(
            trace = trace,
            incidentId = incident.id,
            impactNanos = incident.entity.impactOrNull(),
            placement = incident.entity.placement(),
        )

        val rows = evidence.getFor(incidentId)
        photoRows = rows.filter { it.kind == EvidenceKind.PHOTO.name }

        val statement: StatementRecord? = rows
            .firstOrNull { it.kind == EvidenceKind.STATEMENT.name }
            ?.let { evidence.readStatement(it).getOrNull() }

        ReportFacts.from(
            timeline = timeline,
            recordedUtcMs = incident.entity.createdUtcMs,
            detectorPreset = incident.entity.detectorPreset,
            triggerSource = incident.entity.triggerSource,
            approximateLocation = approximateLocation(incident.entity),
            statement = statement,
            plates = rows.filter { it.kind == EvidenceKind.PLATE.name }
                .mapNotNull { row ->
                    row.text?.let { PlateFact(confirmed = it, asRead = row.rawText) }
                },
            photoCount = photoRows.size,
            ambientLux = incident.entity.ambientLux,
            sensorRecord = SensorRecord.from(incident.entity, trace, timeline),
            fingerprint = runCatching { incident.fingerprintCheck() }.getOrNull(),
        )
    }

    /** Coarse by storage design: 2 dp, about 1 km. Printed as such, never as a fix. */
    private fun approximateLocation(entity: IncidentEntity): String? {
        val lat = entity.latRounded ?: return null
        val lon = entity.lonRounded ?: return null
        return "%.2f, %.2f".format(lat, lon)
    }

    fun generatePdf() = viewModelScope.launch {
        val current = _state.value
        val english = current.document ?: return@launch
        val facts = current.facts ?: return@launch
        if (!current.canWrite) return@launch

        _state.value = current.copy(phase = ReportPhase.WRITING, error = null)

        val result = withContext(Dispatchers.IO) {
            // One report on disk at a time. See ReportSharing for why it lives in cache.
            ReportSharing.clear(application)
            ReportPdfWriter().write(
                english = english,
                regional = current.regionalDocument,
                facts = facts,
                photos = loadPhotos(),
                target = ReportSharing.targetFor(application, facts.incidentId),
            )
        }

        result.fold(
            onSuccess = { _state.value = _state.value.copy(phase = ReportPhase.WRITTEN, pdf = it) },
            onFailure = {
                _state.value = _state.value.copy(
                    phase = ReportPhase.FAILED,
                    error = it.message ?: "The report could not be written.",
                )
            },
        )
    }

    private suspend fun loadPhotos(): List<Bitmap> = photoRows.mapNotNull { row ->
        evidence.readPhoto(row).getOrNull()?.let { bytes ->
            // Downsampled on the way in: a full-resolution JPEG per photo is how a
            // three-photo report becomes a 40 MB PDF nobody can send over WhatsApp.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, MAX_PHOTO_PX)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }

    private fun sampleSizeFor(width: Int, target: Int): Int {
        var sample = 1
        while (width / sample > target) sample *= 2
        return sample
    }

    private companion object {
        const val TAG = "CR/Report"
        const val MAX_PHOTO_PX = 1024
    }
}
