package com.crashreplay.core.sensors.di

import android.content.Context
import com.crashreplay.core.sensors.RecorderConfig
import com.crashreplay.core.sensors.SensorRecorder
import android.os.SystemClock
import com.crashreplay.core.sensors.RecorderSettings
import com.crashreplay.core.sensors.TracePlayer
import com.crashreplay.core.storage.CrashCapture
import com.crashreplay.core.storage.IncidentRepository
import com.crashreplay.core.sensors.TraceExporter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SensorsModule {

    @Provides
    @Singleton
    fun provideRecorderConfig(): RecorderConfig = RecorderConfig()

    /**
     * Singleton on purpose: the foreground service and the Live screen must observe
     * the same ring buffer. Two recorders would mean two sets of sensor listeners
     * and a buffer the UI cannot see.
     */
    @Provides
    @Singleton
    fun provideSensorRecorder(
        @ApplicationContext context: Context,
        config: RecorderConfig,
    ): SensorRecorder = SensorRecorder(context, config)

    /**
     * Singleton so playback state survives navigation, matching the recorder.
     * Provided rather than @Inject-constructed because Dagger cannot see Kotlin
     * default arguments.
     */
    @Provides
    @Singleton
    fun provideTracePlayer(config: RecorderConfig): TracePlayer = TracePlayer(config)

    @Provides
    @Singleton
    fun provideRecorderSettings(
        @ApplicationContext context: Context,
    ): RecorderSettings = RecorderSettings(context)

    /**
     * Built here rather than in :core:storage so that module never has to know what a
     * recorder is: the window arrives as a lambda and the clock as a function.
     */
    @Provides
    @Singleton
    fun provideCrashCapture(
        @ApplicationContext context: Context,
        repository: IncidentRepository,
        recorder: SensorRecorder,
    ): CrashCapture = CrashCapture(
        context = context,
        repository = repository,
        snapshot = { from, to -> recorder.snapshotTrace(from, to) },
        nowNanos = SystemClock::elapsedRealtimeNanos,
    )

    @Provides
    @Singleton
    fun provideTraceExporter(
        @ApplicationContext context: Context,
    ): TraceExporter = TraceExporter(context, Dispatchers.IO)
}
