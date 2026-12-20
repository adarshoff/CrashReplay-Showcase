package com.crashreplay.app.ui.incidents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crashreplay.core.sensors.RecorderSettings
import com.crashreplay.core.storage.IncidentEntity
import com.crashreplay.core.storage.IncidentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class IncidentsViewModel @Inject constructor(
    private val repository: IncidentRepository,
    private val settings: RecorderSettings,
) : ViewModel() {

    val incidents: StateFlow<List<IncidentEntity>> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val demoMode: StateFlow<Boolean> = settings.demoMode

    /**
     * Demo Mode arms the DEMO detector preset. It only takes effect the next time
     * recording starts, since the recorder reads its config once at start().
     */
    fun setDemoMode(enabled: Boolean) = settings.setDemoMode(enabled)
}
