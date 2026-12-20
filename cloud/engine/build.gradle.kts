/**
 * The phone's crash engine as a command-line tool, for CrashReplay Cloud.
 *
 * Reads a trace CSV the rider chose to upload and prints the same reconstruction
 * the phone shows, as JSON. Running the identical :core:reconstruction code on both
 * sides is the point: a shared report reads the same on the dashboard as on the phone.
 */
plugins {
    id("crashreplay.jvm.library")
    application
}

dependencies {
    implementation(projects.core.reconstruction)
}

application {
    mainClass.set("com.crashreplay.cloud.engine.MainKt")
    applicationName = "engine"
}
