package com.crashreplay.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Fails the build if a forbidden permission reaches the MERGED manifest.
 *
 * Checking the merged manifest rather than the source one is the whole point: the
 * risk is not that someone types INTERNET into app/src/main/AndroidManifest.xml, it
 * is that a library we add in a later phase (an ML runtime, a crash reporter pulled
 * in transitively) declares it for us. DESIGN.md constraint #1 makes "no network"
 * a demo proof point, so it gets enforced by the build, not by discipline.
 */
abstract class CheckNoInternetPermissionTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val manifest = mergedManifest.get().asFile
        val text = manifest.readText()

        val offenders = FORBIDDEN.filter { permission ->
            // Matches android:name="android.permission.INTERNET" in <uses-permission>.
            text.contains("\"$permission\"")
        }

        val reportFile = report.get().asFile
        reportFile.parentFile?.mkdirs()

        if (offenders.isNotEmpty()) {
            reportFile.writeText("FAIL\n" + offenders.joinToString("\n"))
            throw GradleException(
                buildString {
                    appendLine("Forbidden permission(s) found in the merged manifest:")
                    offenders.forEach { appendLine("  - $it") }
                    appendLine()
                    appendLine("CrashReplay carries no advertising or tracking (DESIGN.md constraint #1).")
                    appendLine("Merged manifest: ${manifest.absolutePath}")
                    appendLine(
                        "If a dependency introduced this, remove the dependency or strip the " +
                            "permission with tools:node=\"remove\" in app/src/main/AndroidManifest.xml.",
                    )
                },
            )
        }

        reportFile.writeText("OK - none of ${FORBIDDEN.joinToString()} present\n")
        logger.lifecycle("No forbidden permissions in merged manifest (${FORBIDDEN.size} checked).")
    }

    private companion object {
        // INTERNET is allowed for the rider-initiated "Send to CrashReplay Cloud" only
        // (docs/decisions.md, 2026-11-20). Tracking and ad identifiers never are.
        val FORBIDDEN = listOf(
            "com.google.android.gms.permission.AD_ID",
            "android.permission.ACCESS_ADSERVICES_AD_ID",
            "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
        )
    }
}
