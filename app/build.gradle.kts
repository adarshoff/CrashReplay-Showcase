import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("crashreplay.android.compose")
    id("crashreplay.android.hilt")
    id("crashreplay.android.nointernet")
}

android {
    namespace = "com.crashreplay.app"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.crashreplay.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets {
        // Bundle the synthetic traces for the debug menu WITHOUT copying them:
        // testdata/synthetic/*.csv is served as assets/synthetic/*.csv. Debug only,
        // so the release APK does not carry ~11 MB of test fixtures, and the files
        // live in git exactly once.
        getByName("debug") {
            assets.srcDir(rootProject.file("testdata"))
        }
    }

    lint {
        // PropertyEscape fires on local.properties, which is a per-machine file that
        // is never committed. It is also unsatisfiable here: the escaped form it
        // suggests (and the fully escaped form) are both still reported, so the only
        // options are a permanently red `check` or this line. sdk.dir uses forward
        // slashes, which is the form that actually works -- see docs/decisions.md,
        // Phase 0, where the backslash form silently resolved to F:AndroidSdk.
        disable += "PropertyEscape"
    }

    buildTypes {
        debug {
            // ML Kit ships a ~11 MB OCR native library per ABI, which took the debug
            // APK from 60 MB to 113 MB. Both test devices and the iQOO 15 are arm64,
            // and a smaller APK installs far more reliably over a flaky link. Release
            // keeps every ABI.
            ndk { abiFilters += "arm64-v8a" }
        }

        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            // The NPU loads its libraries by path from the app's native library
            // folder, so they must be unpacked on install rather than mapped from
            // the APK.
            useLegacyPackaging = true
            // QNN ships a runtime for every Snapdragon generation (~150 MB). Keep the
            // V81 Hexagon libraries of the Snapdragon 8 Elite Gen 5 (SM8850, the
            // iQOO 15) and drop the rest, plus the on-device compiler, which a model
            // pre-compiled for the chip does not use. Other phones fall back to GPU.
            excludes += listOf(
                "**/libQnnDsp*.so",
                "**/libQnnGpu.so",
                "**/libQnnHtpPrepare.so",
                "**/libQnnHtpV68*.so",
                "**/libQnnHtpV69*.so",
                "**/libQnnHtpV73*.so",
                "**/libQnnHtpV75*.so",
                "**/libQnnHtpV79*.so",
                "**/libLiteRtCompilerPlugin_Qualcomm.so",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.feature.live)
    implementation(projects.feature.replay)
    implementation(projects.feature.evidence)
    implementation(projects.feature.statement)
    implementation(projects.feature.report)
    implementation(projects.core.storage)
    implementation(projects.core.sensors)
    // The About screen reads both models' status; the debug TranscribeReceiver drives them.
    implementation(projects.ai.stt)
    implementation(projects.ai.llm)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
