plugins {
    id("crashreplay.android.library")
}

android {
    namespace = "com.crashreplay.ai.llm"
}

kotlin {
    compilerOptions {
        // Every LiteRT-LM release since 0.11 is compiled with Kotlin 2.3 (its POM says
        // 2.2.21; its metadata says 2.3.0), and this project is on 2.1.20, which reads
        // at most one version ahead. Confined to this module -- the only one that
        // touches the runtime -- rather than upgrading the whole toolchain twelve days
        // before the finale. The alternative, and the fix if this ever misbehaves, is
        // moving the project to Kotlin 2.2+. See docs/decisions.md.
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    // Claim and ClaimType are the extraction target. :core:reconstruction is pure
    // Kotlin, so this pulls no Android into the AI layer.
    api(projects.core.reconstruction)

    implementation(libs.androidx.core.ktx)

    // On-device LLM runtime (Google AI Edge). Runs .litertlm models on CPU, GPU or
    // NPU with no network; see docs/decisions.md for why this and not MediaPipe.
    implementation(libs.litertlm.android)
    // Snapdragon NPU: LiteRT's Qualcomm dispatch library and Qualcomm's QNN runtime.
    // The app trims these to the libraries one chip generation needs; see :app.
    implementation(libs.litert.npu.qualcomm)
    implementation(libs.qnn.runtime)

    // The android.jar org.json is a stub. Combined with isReturnDefaultValues it
    // returns nulls instead of throwing, so ClaimJson silently parsed nothing and
    // every reply looked malformed. The real implementation shadows it in tests.
    testImplementation(libs.jsontest)
}
