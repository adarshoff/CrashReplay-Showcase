plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.core.sensors"
}

dependencies {
    api(projects.core.model)
    // The recorder runs the detector on the sampling thread. :core:reconstruction is
    // pure Kotlin, so this does not pull Android into the algorithm layer.
    api(projects.core.reconstruction)
    // RecorderService persists what it records. The dependency runs this way round so
    // :core:storage stays ignorant of sensors -- CrashCapture takes the window as a
    // lambda, and SensorsModule supplies the recorder's snapshot.
    implementation(projects.core.storage)

    implementation(libs.androidx.core.ktx)
}
