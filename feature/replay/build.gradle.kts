plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.feature.replay"
}

dependencies {
    // The 3D view. Same timeline, different camera.
    implementation(projects.feature.replay3d)

    implementation(projects.core.storage)
    api(projects.core.reconstruction)
    // TraceSharing: the share sheet route for a record the rider chooses to send.
    implementation(projects.core.sensors)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)
    // Crash Match: show this phone's signed record as a QR code and scan the other
    // vehicle's, offline (docs/decisions.md).
    implementation(libs.zxing.core)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
