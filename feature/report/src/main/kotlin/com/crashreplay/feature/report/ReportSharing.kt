package com.crashreplay.feature.report

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Where generated reports live, and the one route by which they leave the sandbox.
 *
 * **Reports are written to the cache directory, not to files.** The PDF is the only
 * plaintext copy of an incident that exists -- everything else on disk is encrypted --
 * and it can be regenerated from those encrypted sources at any time. Keeping it
 * somewhere the system is free to reclaim, and replacing it rather than accumulating
 * copies, means a rider's worst day is not sitting in the clear on their phone for a
 * year because they once tapped Share.
 */
object ReportSharing {

    private const val AUTHORITY_SUFFIX = ".reports"
    private const val PDF_MIME = "application/pdf"
    private const val DIRECTORY = "reports"

    /** The file a freshly generated report should be written to. */
    fun targetFor(context: Context, incidentId: String): File {
        val dir = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
        return File(dir, "CrashReplay-${incidentId.take(8)}.pdf")
    }

    /** Removes every previously generated report. Call before writing a new one. */
    fun clear(context: Context) {
        File(context.cacheDir, DIRECTORY).listFiles()?.forEach { it.delete() }
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(
        context,
        context.packageName + AUTHORITY_SUFFIX,
        file,
    )

    /** Chooser Intent for [file]. Launch with `startActivity`. */
    fun shareIntent(context: Context, file: File): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = PDF_MIME
            putExtra(Intent.EXTRA_STREAM, uriFor(context, file))
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(send, context.getString(R.string.report_share_title)).apply {
            // The chooser itself must carry the grant, or targets picked from it
            // cannot read the URI.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
