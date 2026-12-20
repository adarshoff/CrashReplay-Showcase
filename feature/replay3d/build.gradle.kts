plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
}

android {
    namespace = "com.crashreplay.feature.replay3d"
}

dependencies {
    // Only the timeline. The 3D view renders what reconstruction already decided and
    // adds nothing of its own -- see SceneGeometry.
    api(projects.core.reconstruction)

    implementation(libs.androidx.core.ktx)
}
