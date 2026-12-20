package com.crashreplay.ai.stt

/**
 * The native side of whisper.cpp, compiled from third_party/whisper.cpp by
 * ai/stt/src/main/cpp/CMakeLists.txt into libcrwhisper.so.
 *
 * Handles are raw pointers to a whisper context. Only [WhisperSpeechToText] holds one,
 * and it frees it; nothing else should call these.
 */
internal object WhisperJni {

    init {
        System.loadLibrary("crwhisper")
    }

    /** Loads a ggml model file. Returns 0 if it could not be loaded. */
    external fun nativeInit(modelPath: String): Long

    /**
     * Transcribes 16 kHz mono samples in [-1, 1].
     *
     * Returns raw UTF-8 bytes -- not a String -- because whisper can emit a partial
     * multi-byte character at a token boundary, and building a String from that on the
     * native side aborts the process in debug builds. Null on failure.
     */
    external fun nativeTranscribe(
        handle: Long,
        samples: FloatArray,
        language: String,
        threads: Int,
        translate: Boolean,
    ): ByteArray?

    external fun nativeFree(handle: Long)

    /** CPU features the library was built for and found, e.g. NEON, DOTPROD. */
    external fun nativeSystemInfo(): String
}
