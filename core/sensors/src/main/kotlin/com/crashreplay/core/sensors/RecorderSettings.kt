package com.crashreplay.core.sensors

import android.content.Context
import com.crashreplay.core.reconstruction.DetectorConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which detector thresholds are armed. */
enum class DetectorPreset(val config: DetectorConfig) {
    /** Realistic road thresholds. */
    ROAD(DetectorConfig.ROAD),

    /** Low enough that an office chair hitting a cushion fires. */
    DEMO(DetectorConfig.DEMO),
}

/**
 * Small persisted settings for the recorder.
 *
 * Demo Mode is deliberately explicit and sticky rather than inferred: shipping with
 * DEMO thresholds active on a real ride would create an incident every time the phone
 * was set down firmly.
 */
class RecorderSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _demoMode = MutableStateFlow(prefs.getBoolean(KEY_DEMO, false))
    val demoMode: StateFlow<Boolean> = _demoMode.asStateFlow()

    fun setDemoMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEMO, enabled).apply()
        _demoMode.value = enabled
    }

    fun detectorPreset(): DetectorPreset =
        if (_demoMode.value) DetectorPreset.DEMO else DetectorPreset.ROAD

    private companion object {
        const val PREFS = "crashreplay_recorder"
        const val KEY_DEMO = "demo_mode"
    }
}
