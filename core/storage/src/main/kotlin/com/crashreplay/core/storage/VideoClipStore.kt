package com.crashreplay.core.storage

import java.io.File

/** One dashcam recording kept with an incident, and where it starts on the sensor clock. */
data class VideoClip(
    val file: File,
    /** First frame, on the same monotonic clock as the sensor samples. */
    val startNanos: Long,
)

/**
 * Dashcam video kept with an incident, encrypted like every other payload.
 *
 * The start time travels in the file name, so syncing video to sensors needs no
 * schema change. Each clip is written under a temporary folder and moved into place
 * only when complete: a replay opened while it is being saved never sees half a file.
 * (The encryption binds the file *name*, not its folder, so the move is safe.)
 */
class VideoClipStore(private val store: EncryptedFileStore) {

    fun save(incidentId: String, source: File, startNanos: Long): File {
        val name = "$PREFIX$startNanos$SUFFIX"
        val staging = File(store.directoryFor(incidentId), STAGING).apply { mkdirs() }
        val partial = File(staging, name)
        store.openWrite(partial).use { out ->
            source.inputStream().use { it.copyTo(out, BUFFER) }
        }
        val dest = store.fileFor(incidentId, name)
        check(partial.renameTo(dest)) { "Could not move $name into place" }
        return dest
    }

    fun list(incidentId: String): List<VideoClip> =
        store.directoryFor(incidentId)
            .listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            .orEmpty()
            .mapNotNull { f ->
                f.name.removePrefix(PREFIX).removeSuffix(SUFFIX).toLongOrNull()?.let { VideoClip(f, it) }
            }
            .sortedBy { it.startNanos }

    /** Decrypts [clip] to [dest] for playback. Call off the main thread. */
    fun decryptTo(clip: VideoClip, dest: File): File {
        dest.parentFile?.mkdirs()
        store.openRead(clip.file).use { input ->
            dest.outputStream().use { input.copyTo(it, BUFFER) }
        }
        return dest
    }

    private companion object {
        const val PREFIX = "video_"
        const val SUFFIX = ".mp4"
        const val STAGING = "staging"
        const val BUFFER = 256 * 1024
    }
}
