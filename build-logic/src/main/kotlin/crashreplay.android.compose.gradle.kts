import com.android.build.gradle.api.AndroidBasePlugin
import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Adds Compose + Material 3 to an Android module.
 * Apply ON TOP of crashreplay.android.library (or the :app module's own config).
 */
plugins {
    id("org.jetbrains.kotlin.plugin.compose")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

plugins.withType<AndroidBasePlugin> {
    extensions.configure<com.android.build.api.dsl.CommonExtension<*, *, *, *, *, *>>("android") {
        buildFeatures {
            compose = true
        }
    }
}

dependencies {
    val bom = libs.findLibrary("androidx-compose-bom").get()
    add("implementation", platform(bom))
    add("androidTestImplementation", platform(bom))

    add("implementation", libs.findLibrary("androidx-compose-ui").get())
    add("implementation", libs.findLibrary("androidx-compose-ui-graphics").get())
    add("implementation", libs.findLibrary("androidx-compose-ui-tooling-preview").get())
    add("implementation", libs.findLibrary("androidx-compose-material3").get())
    add("implementation", libs.findLibrary("androidx-lifecycle-runtime-ktx").get())
    add("implementation", libs.findLibrary("androidx-lifecycle-viewmodel-compose").get())

    add("debugImplementation", libs.findLibrary("androidx-compose-ui-tooling").get())
}
