package com.crashreplay.core.storage

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.crashreplay.core.model.Trace
import com.crashreplay.core.reconstruction.CrashTrigger
import com.crashreplay.core.reconstruction.DetectorConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Turns a [CrashTrigger] into a saved, encrypted incident.
 *
 * Two things have to happen at different times, which is the whole reason this
 * exists rather than being a line in the service:
 *
 *  - **Beep immediately.** The rider needs to know the phone caught it, and a
 *    signal 10 seconds after an impact is useless.
 *  - **Save later.** The trigger surfaces ~1.5 s after the impact (confirmation
 *    needs data from after the peak), but the window runs to impact + 10 s. Snapshotting
 *    at trigger time would silently save a truncated post-roll, so the save waits for
 *    the recorder to buffer the rest.
 */
class CrashCapture(
    private val context: Context,
    private val repository: IncidentRepository,
    /** Supplies the window once it is available. */
    private val snapshot: (fromNanos: Long, toNanos: Long) -> Trace,
    /** Monotonic clock, matching the one sample timestamps use. */
    private val nowNanos: () -> Long,
) {

    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _saved = MutableSharedFlow<Incident>(extraBufferCapacity = 4)
    val saved: SharedFlow<Incident> = _saved.asSharedFlow()

    private val _failures = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val failures: SharedFlow<String> = _failures.asSharedFlow()

    fun onTrigger(
        scope: CoroutineScope,
        trigger: CrashTrigger,
        config: DetectorConfig,
        presetName: String,
        ambientLux: Float? = null,
    ) {
        beep()

        // Not the caller's scope: stopping recording (the Stop button, Demo Mode's
        // auto-stop, the service ending) cancels that, and a detected crash was being
        // lost while its post-roll was still being waited for. The save runs to the end
        // with whatever was recorded. [scope] is kept for callers' compatibility.
        saveScope.launch {
            val windowEnd = trigger.windowEndNanos(config)
            val waitMs = ((windowEnd - nowNanos()) / 1_000_000).coerceAtLeast(0)
            if (waitMs > 0) {
                Log.i(TAG, "Crash at ${trigger.atNanos}; waiting ${waitMs}ms for the post-roll")
                delay(waitMs)
            }

            val trace = snapshot(trigger.windowStartNanos(config), windowEnd)
            repository.save(trigger, trace, config, TriggerSource.AUTO, presetName, ambientLux)
                .fold(
                    onSuccess = { _saved.emit(it) },
                    onFailure = { _failures.emit(it.message ?: "Could not save incident") },
                )
        }
    }

    /**
     * A loud double beep on the alarm stream, so it sounds even with the ringer low.
     *
     * A beep, not a vibration: the rider asked for one, and a vibration is easy to
     * miss on a moving vehicle -- or to mistake for the crash itself on a phone lying
     * on a table. Does nothing when audio is unavailable.
     */
    private fun beep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, BEEP_VOLUME)
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, BEEP_MS)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, BEEP_MS + 200L)
        }.onFailure { Log.w(TAG, "Could not beep", it) }
    }

    private companion object {
        const val TAG = "CR/Capture"

        /** wait, buzz, gap, buzz -- deliberately unlike a notification. */
        const val BEEP_VOLUME = 100
        const val BEEP_MS = 900
    }
}
