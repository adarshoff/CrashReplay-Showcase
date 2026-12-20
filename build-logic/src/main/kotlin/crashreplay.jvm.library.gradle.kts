import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Pure Kotlin/JVM module. Deliberately has NO Android dependency so the algorithm
 * modules (:core:model, :core:reconstruction) unit-test on the desktop in milliseconds.
 * See DESIGN.md -> Module layout.
 */
plugins {
    id("org.jetbrains.kotlin.jvm")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

kotlin {
    jvmToolchain(17)
}

dependencies {
    add("implementation", libs.findLibrary("kotlinx-coroutines-core").get())
    add("testImplementation", libs.findLibrary("junit").get())
    add("testImplementation", libs.findLibrary("truth").get())
    add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
}

tasks.withType<Test>().configureEach {
    useJUnit()
}
