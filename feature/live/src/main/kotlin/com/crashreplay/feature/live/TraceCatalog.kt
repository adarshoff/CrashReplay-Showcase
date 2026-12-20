package com.crashreplay.feature.live

import android.content.Context
import android.net.Uri
import com.crashreplay.core.model.CsvTraceSource
import com.crashreplay.core.model.TraceSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A trace the debug menu can offer, without loading it yet. */
data class TraceEntry(
    val id: String,
    val label: String,
    val origin: Origin,
    val source: TraceSource,
) {
    enum class Origin { BUNDLED, SAVED, IMPORTED }
}

/**
 * Finds traces the debug menu can play: the synthetic scenarios bundled into the
 * debug APK, and anything the recorder has already exported.
 *
 * Bundled traces come from `testdata/synthetic/` via the debug source set, so the
 * files in the APK are the same bytes the unit tests assert against.
 */
class TraceCatalog(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun list(): List<TraceEntry> = withContext(ioDispatcher) {
        bundled() + saved()
    }

    private fun bundled(): List<TraceEntry> = runCatching {
        context.assets.list(ASSET_DIR)
            .orEmpty()
            .filter { it.endsWith(".csv") }
            .sorted()
            .map { name ->
                TraceEntry(
                    id = "asset:$name",
                    label = name.removeSuffix(".csv").replace('_', ' '),
                    origin = TraceEntry.Origin.BUNDLED,
                    source = CsvTraceSource(
                        id = name,
                        displayName = name.removeSuffix(".csv").replace('_', ' '),
                        open = { context.assets.open("$ASSET_DIR/$name").reader() },
                    ),
                )
            }
    }.getOrDefault(emptyList())

    private fun saved(): List<TraceEntry> {
        val dir = File(context.filesDir, "traces")
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".csv") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                TraceEntry(
                    id = "file:${file.name}",
                    label = file.nameWithoutExtension,
                    origin = TraceEntry.Origin.SAVED,
                    source = CsvTraceSource.of(file),
                )
            }
            .orEmpty()
    }

    /** Wraps a user-picked document. Read through the resolver, never copied first. */
    fun fromUri(uri: Uri, label: String): TraceEntry = TraceEntry(
        id = "uri:$uri",
        label = label,
        origin = TraceEntry.Origin.IMPORTED,
        source = CsvTraceSource(
            id = uri.toString(),
            displayName = label,
            open = {
                requireNotNull(context.contentResolver.openInputStream(uri)) {
                    "Could not open $uri"
                }.reader()
            },
        ),
    )

    private companion object {
        const val ASSET_DIR = "synthetic"
    }
}
