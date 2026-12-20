package com.crashreplay.core.sensors

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands one exported trace to the system share sheet.
 *
 * This is the only route by which recorded data leaves app-private storage, and it
 * exists solely behind an explicit user tap (DESIGN.md constraint #3). The grant is
 * per-Intent and read-only; nothing is copied to shared storage, and no permission
 * is held at rest.
 */
object TraceSharing {

    private const val AUTHORITY_SUFFIX = ".traces"
    private const val CSV_MIME = "text/csv"

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(
        context,
        context.packageName + AUTHORITY_SUFFIX,
        file,
    )

    /** Chooser Intent for [file]. Launch with `startActivity`. */
    fun shareIntent(context: Context, file: File): Intent {
        val uri = uriFor(context, file)

        val send = Intent(Intent.ACTION_SEND).apply {
            type = CSV_MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(send, context.getString(R.string.trace_share_title)).apply {
            // The chooser itself must carry the grant, or targets picked from it
            // cannot read the URI.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Where a record chosen for sharing is staged; must sit under filesDir/traces. */
    fun sharedDir(context: Context): File = File(context.filesDir, "traces/shared")

    /**
     * Chooser Intent for several [files] at once: a saved record and its dashcam
     * clips. Still only the share sheet: the rider picks where they go.
     */
    fun shareFilesIntent(context: Context, files: List<File>): Intent {
        val uris = ArrayList(files.map { uriFor(context, it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "CrashReplay record")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, context.getString(R.string.trace_share_title)).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
