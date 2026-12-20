package com.crashreplay.app.ui.about

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Copies model files the user picked into the folder the app loads models from.
 *
 * For phones where adb is not available: the files arrive by any route the user
 * chooses (vivo Office Kit file transfer, a USB file copy) and Android's file picker
 * grants access to exactly the files picked. No storage permission, no network. The
 * file keeps its name, because the name says which chip an NPU model was built for.
 */
object ModelImporter {

    sealed interface Outcome {
        val name: String
        data class Imported(override val name: String, val megabytes: Long) : Outcome
        data class Rejected(override val name: String) : Outcome
        data class Failed(override val name: String, val reason: String) : Outcome
    }

    /** Language models end .litertlm; speech models are ggml-*.bin. Nothing else. */
    fun isModelFile(name: String): Boolean =
        name.endsWith(".litertlm", ignoreCase = true) ||
            (name.startsWith("ggml-") && name.endsWith(".bin", ignoreCase = true))

    /** Blocking: call off the main thread. A 700 MB model takes a few seconds. */
    fun import(context: Context, uris: List<Uri>): List<Outcome> {
        val dir = context.getExternalFilesDir(MODELS_DIR) ?: File(context.filesDir, MODELS_DIR)
        dir.mkdirs()
        return uris.map { uri ->
            val name = displayName(context, uri) ?: uri.lastPathSegment.orEmpty()
            if (!isModelFile(name) || name.contains('/') || name.contains("..")) {
                return@map Outcome.Rejected(name)
            }
            runCatching {
                // Copy to a temporary name and rename at the end, so a half-copied
                // model is never picked up and loaded.
                val partial = File(dir, "$name.part")
                context.contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "the file could not be opened" }
                    partial.outputStream().use { input.copyTo(it, BUFFER) }
                }
                val target = File(dir, name)
                target.delete()
                check(partial.renameTo(target)) { "the copied file could not be renamed" }
                Outcome.Imported(name, target.length() / (1024 * 1024))
            }.getOrElse { Outcome.Failed(name, it.message ?: it.javaClass.simpleName) }
        }
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private const val MODELS_DIR = "models"
    private const val BUFFER = 1 shl 20
}
