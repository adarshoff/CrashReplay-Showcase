import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.crashreplay.gradle.CheckNoInternetPermissionTask

/**
 * Wires [CheckNoInternetPermissionTask] into `check` for every application variant.
 * Apply to the :app module only -- the merged manifest exists there.
 */
extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        val suffix = variant.name.replaceFirstChar { it.uppercase() }
        val verify = tasks.register<CheckNoInternetPermissionTask>("checkNoInternetPermission$suffix") {
            group = "verification"
            description = "Fails if android.permission.INTERNET is in the merged ${variant.name} manifest."
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            report.set(layout.buildDirectory.file("reports/nointernet/${variant.name}.txt"))
        }
        tasks.named("check") { dependsOn(verify) }
    }
}
