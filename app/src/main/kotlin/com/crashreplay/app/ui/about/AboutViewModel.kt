package com.crashreplay.app.ui.about

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.ai.llm.LlmStatus
import com.crashreplay.ai.llm.LocalLlm
import com.crashreplay.ai.stt.SpeechToText
import com.crashreplay.ai.stt.SttStatus
import com.crashreplay.app.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Both on-device models, as installed and as measured this session. */
data class AiStatus(val llm: LlmStatus, val stt: SttStatus)

/**
 * Reads the models' status for the About screen.
 *
 * Uses `status()`, never `availability()`: opening a settings screen must not load a
 * language model -- seconds of work and hundreds of megabytes. The screen says "loads
 * when first used" instead, and shows real timings once a statement has been checked.
 */
@HiltViewModel
class AboutViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val llm: LocalLlm,
    private val stt: SpeechToText,
) : ViewModel() {

    private val _ai = MutableStateFlow<AiStatus?>(null)
    val ai: StateFlow<AiStatus?> = _ai.asStateFlow()

    /** Called on every resume: timings change after a statement is recorded. */
    fun refresh() {
        viewModelScope.launch { _ai.value = AiStatus(llm.status(), stt.status()) }
    }

    private val _loading = MutableStateFlow(false)

    /** True while [loadModelNow] is loading the language model. */
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /**
     * Loads the language model on request, so which accelerator it lands on -- and why
     * not the NPU, if not -- shows here without checking a statement first.
     */
    fun loadModelNow() {
        if (_loading.value) return
        _loading.value = true
        viewModelScope.launch {
            llm.availability()
            _loading.value = false
            refresh()
        }
    }

    private val _importMessage = MutableStateFlow<String?>(null)

    /** What the last model import did, in a sentence; null before any import. */
    val importMessage: StateFlow<String?> = _importMessage.asStateFlow()

    /** Copies the picked files into the models folder, then re-reads the status. */
    fun importModels(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _importMessage.value = context.getString(R.string.about_import_busy)
        viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) { ModelImporter.import(context, uris) }
            _importMessage.value = outcomes.joinToString(separator = "\n") { outcome ->
                when (outcome) {
                    is ModelImporter.Outcome.Imported ->
                        context.getString(R.string.about_import_done, outcome.name, outcome.megabytes)
                    is ModelImporter.Outcome.Rejected ->
                        context.getString(R.string.about_import_rejected, outcome.name)
                    is ModelImporter.Outcome.Failed ->
                        context.getString(R.string.about_import_failed, outcome.name, outcome.reason)
                }
            }
            refresh()
        }
    }
}
