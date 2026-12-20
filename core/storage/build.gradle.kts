plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.core.storage"
}

dependencies {
    api(projects.core.model)
    api(projects.core.reconstruction)

    implementation(libs.androidx.core.ktx)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Encrypts trace payloads. See docs/decisions.md for why not Jetpack Security.
    implementation(libs.tink.android)
}
