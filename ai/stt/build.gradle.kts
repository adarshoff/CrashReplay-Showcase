plugins {
    id("crashreplay.android.library")
}

android {
    namespace = "com.crashreplay.ai.stt"

    // whisper.cpp is C++: built here from the third_party/whisper.cpp submodule,
    // pinned to a release tag. See ai/stt/src/main/cpp/CMakeLists.txt.
    ndkVersion = "27.0.12077973"

    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DWHISPER_DIR=${rootProject.file("third_party/whisper.cpp").absolutePath.replace('\\', '/')}",
                    // Align LOAD segments to 16 KB. Android 16 flags libcrwhisper.so
                    // ("LOAD segment not aligned") on launch otherwise, and 16 KB-page
                    // devices refuse to load it. NDK 27 still defaults to 4 KB.
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
