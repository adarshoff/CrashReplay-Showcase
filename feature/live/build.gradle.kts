plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.feature.live"
}

dependencies {
    implementation(projects.core.sensors)
    // Saving an incident found in a trace goes through the same repository as live
    // capture, so it is encrypted and listed exactly like a real one.
    implementation(projects.core.storage)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)
    // Dashcam: the rear camera records the road beside the sensors (docs/decisions.md).
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.camerax.video)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
