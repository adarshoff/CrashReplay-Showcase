package com.crashreplay.feature.statement.di

import android.content.Context
import com.crashreplay.ai.llm.LiteRtLocalLlm
import com.crashreplay.ai.llm.LocalLlm
import com.crashreplay.ai.stt.SpeechToText
import com.crashreplay.ai.stt.WhisperSpeechToText
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds the AI implementations.
 *
 * Currently the fakes, so the statement flow, the claim pipeline and the report can be
 * built and demonstrated before whisper.cpp and LiteRT-LM are integrated. Swapping in
 * the real implementations is a change to these two functions and nothing else --
 * which is the point of putting AI behind interfaces in the first place (DESIGN.md).
 *
 * The fake deliberately reports CPU rather than pretending to be an NPU: a screen that
 * claimed NPU acceleration while running a canned string would make the app lie about
 * the one thing the submission is judged on.
 */
@Module
@InstallIn(SingletonComponent::class)
object StatementModule {

    /**
     * whisper.cpp on the phone. With no model installed it reports ModelMissing and
     * the statement screen says so. [FakeSpeechToText] remains for tests.
     */
    @Provides
    @Singleton
    fun provideSpeechToText(@ApplicationContext context: Context): SpeechToText =
        WhisperSpeechToText(context)

    /**
     * The real on-device model. With no model file installed it reports ModelMissing
     * and the app says so -- DESIGN.md asks for a clear "model missing" state rather
     * than a stand-in pretending to be one. [FakeLocalLlm] remains for tests.
     */
    @Provides
    @Singleton
    fun provideLocalLlm(@ApplicationContext context: Context): LocalLlm =
        LiteRtLocalLlm(context)
}
