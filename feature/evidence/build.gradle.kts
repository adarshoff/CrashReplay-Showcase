plugins {
    id("crashreplay.android.library")
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
}

android {
    namespace = "com.crashreplay.feature.evidence"
}

dependencies {
    implementation(projects.core.storage)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)

    // Bundled on-device model.
    //
    // The datatransport exclusion is not cosmetic. ML Kit pulls in
    // com.google.android.datatransport:transport-backend-cct, which is Google's
    // telemetry UPLOAD transport -- it declares android.permission.INTERNET and
    // exists to phone usage data home. DESIGN.md constraint #1 bans analytics SDKs,
    // not merely network calls, and the submission claims the same. Stripping the
    // permission would leave the code in the APK; excluding it means there is
    // nothing there to strip. The recognition model itself is bundled in the AAR and
    // works with no network at all.
    implementation(libs.mlkit.text.recognition) {
        exclude(group = "com.google.android.datatransport")
        exclude(group = "com.google.firebase", module = "firebase-encoders")
        exclude(group = "com.google.firebase", module = "firebase-encoders-json")
    }
}
