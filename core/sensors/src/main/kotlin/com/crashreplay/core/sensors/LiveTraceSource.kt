package com.crashreplay.core.sensors

import com.crashreplay.core.model.Trace
import com.crashreplay.core.model.TraceSource

/**
 * The live ring buffer as a [TraceSource], so code downstream of the recorder can
 * take the same type whether it is fed by sensors or by a file.
 */
class LiveTraceSource(private val recorder: SensorRecorder) : TraceSource {
    override val id: String = "live"
    override val displayName: String = "Live sensors"

    /** Each read returns a different 30 s window; nothing here is repeatable. */
    override val isReproducible: Boolean = false

    override fun load(): Trace = recorder.snapshotTrace()
}
