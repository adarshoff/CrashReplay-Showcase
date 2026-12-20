// JNI bridge between WhisperJni.kt and whisper.cpp.
//
// Deliberately thin: load a model, transcribe a buffer of 16 kHz mono float samples,
// free. Recording, threading, cleaning up the text and deciding what to do with it
// all live in Kotlin, where they can be tested.

#include <jni.h>
#include <android/log.h>

#include <string>
#include <vector>

#include "whisper.h"

#define TAG "CR/Whisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_crashreplay_ai_stt_WhisperJni_nativeInit(JNIEnv *env, jobject, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);

    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;  // CPU backend only in this build

    whisper_context *ctx = whisper_init_from_file_with_params(path, params);
    if (ctx == nullptr) {
        LOGW("Could not load model %s", path);
    } else {
        LOGI("Loaded model %s", path);
    }
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(ctx);
}

// Returns raw UTF-8 bytes, not a jstring. whisper can emit an incomplete multi-byte
// sequence at a token boundary (Devanagari and Tamil are three bytes a character),
// and NewStringUTF on invalid UTF-8 aborts the process under CheckJNI -- which is on
// in every debug build. Kotlin decodes the bytes and replaces anything malformed.
JNIEXPORT jbyteArray JNICALL
Java_com_crashreplay_ai_stt_WhisperJni_nativeTranscribe(
        JNIEnv *env, jobject, jlong handle, jfloatArray samples,
        jstring language, jint threads, jboolean translate) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (ctx == nullptr) return nullptr;

    const jsize count = env->GetArrayLength(samples);
    std::vector<float> audio(count);
    env->GetFloatArrayRegion(samples, 0, count, audio.data());

    const char *lang = env->GetStringUTFChars(language, nullptr);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.language = lang;
    params.translate = translate;
    params.n_threads = threads;
    params.no_context = true;
    params.single_segment = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    // A statement is a few sentences; suppressing blank segments keeps "[BLANK_AUDIO]"
    // out of the transcript the rider is asked to confirm.
    params.suppress_blank = true;

    const int rc = whisper_full(ctx, params, audio.data(), count);
    env->ReleaseStringUTFChars(language, lang);

    if (rc != 0) {
        LOGW("whisper_full failed: %d", rc);
        return nullptr;
    }

    std::string text;
    const int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; ++i) {
        text += whisper_full_get_segment_text(ctx, i);
    }
    jbyteArray out = env->NewByteArray(static_cast<jsize>(text.size()));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(text.size()),
                            reinterpret_cast<const jbyte *>(text.data()));
    return out;
}

JNIEXPORT void JNICALL
Java_com_crashreplay_ai_stt_WhisperJni_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (ctx != nullptr) whisper_free(ctx);
}

JNIEXPORT jstring JNICALL
Java_com_crashreplay_ai_stt_WhisperJni_nativeSystemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

}  // extern "C"
