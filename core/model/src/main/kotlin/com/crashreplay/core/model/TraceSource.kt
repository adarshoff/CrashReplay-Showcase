package com.crashreplay.core.model

import java.io.File
import java.io.Reader

/**
 * Where a [Trace] comes from.
 *
 * DESIGN.md constraint #4: every pipeline stage must be runnable from a recorded or
 * synthetic trace, not only from live sensors. Anything downstream of the recorder
 * takes a `TraceSource` rather than reaching for a `SensorRecorder`, so the detector,
 * reconstruction and the replay UI can all be driven from a file -- on a desktop JVM,
 * with no phone and nothing to crash.
 *
 * Implementations: `CsvTraceSource` here (pure Kotlin), `LiveTraceSource` in
 * `:core:sensors` (wraps the recorder's ring buffer).
 */
interface TraceSource {
    /** Stable identifier, e.g. a file name or "live". */
    val id: String

    /** Human-readable label for the debug menu. */
    val displayName: String

    /** Whether this source can be re-read to get the same data. Live sources cannot. */
    val isReproducible: Boolean

    fun load(): Trace
}

/** Reads a trace from anything that can supply a [Reader]. */
class CsvTraceSource(
    override val id: String,
    override val displayName: String = id,
    private val open: () -> Reader,
) : TraceSource {

    override val isReproducible: Boolean = true

    override fun load(): Trace = open().use { TraceCsv.read(it) }

    companion object {
        fun of(file: File): CsvTraceSource = CsvTraceSource(
            id = file.name,
            displayName = file.nameWithoutExtension.replace('-', ' ').replace('_', ' '),
            open = { file.bufferedReader() },
        )

        fun of(name: String, csv: String): CsvTraceSource = CsvTraceSource(
            id = name,
            displayName = name,
            open = { csv.reader() },
        )
    }
}
