plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.feature.statement"
}

dependencies {
    implementation(projects.core.storage)
    implementation(projects.ai.stt)
    implementation(projects.ai.llm)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)
}
