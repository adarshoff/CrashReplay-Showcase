# whisper.cpp for CrashReplay: one shared library, crwhisper, holding whisper.cpp,
# ggml's CPU backend and a small JNI bridge. arm64 only -- both the development phone
# and the demo phone are arm64, and every ABI added is minutes of native build.
#
# Source is the whisper.cpp git submodule at third_party/whisper.cpp, pinned to a
# release tag; WHISPER_DIR is passed in from ai/stt/build.gradle.kts.
cmake_minimum_required(VERSION 3.22.1)
project(crwhisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (NOT WHISPER_DIR)
    message(FATAL_ERROR "WHISPER_DIR is not set")
endif ()

# ggml: static, CPU only, no OpenMP. ggml's own thread pool avoids bundling an OpenMP
# runtime into the APK; GGML_NATIVE must be off because this is a cross-compile.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU ON CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

# ARMv8.2 with fp16 and dot-product: every arm64 phone of the last several years,
# including the S24 FE and the iQOO 15. The dot-product instructions are most of the
# speed of quantised (q5_1) matrix multiplies.
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif ()

add_subdirectory(${WHISPER_DIR}/ggml ${CMAKE_BINARY_DIR}/ggml)

add_library(crwhisper SHARED
    ${WHISPER_DIR}/src/whisper.cpp
    whisper_jni.cpp
)

target_include_directories(crwhisper PRIVATE
    ${WHISPER_DIR}/include
    ${WHISPER_DIR}/src
    ${WHISPER_DIR}/ggml/include
)

target_compile_definitions(crwhisper PRIVATE WHISPER_VERSION="1.9.4")

if (NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_compile_options(crwhisper PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections)
    target_link_options(crwhisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
endif ()

# Whisper is unusably slow unoptimised, and debug builds are what runs on the demo
# phone. Optimise even in Debug; the JNI bridge is small enough not to need stepping.
if (CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_compile_options(crwhisper PRIVATE -O2)
    target_compile_options(ggml-base PRIVATE -O2)
    target_compile_options(ggml-cpu PRIVATE -O2)
endif ()

find_library(LOG_LIB log)
target_link_libraries(crwhisper PRIVATE ggml ${LOG_LIB} android)
