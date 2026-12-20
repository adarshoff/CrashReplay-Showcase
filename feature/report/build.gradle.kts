plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.feature.report"
}

dependencies {
    implementation(projects.core.storage)
    implementation(projects.ai.llm)
    api(projects.core.reconstruction)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)
}
