package com.crashreplay.core.storage.di

import android.content.Context
import androidx.room.Room
import com.crashreplay.core.storage.CrashReplayDatabase
import com.crashreplay.core.storage.EncryptedFileStore
import com.crashreplay.core.storage.VideoClipStore
import com.crashreplay.core.storage.EvidenceDao
import com.crashreplay.core.storage.EvidenceRepository
import com.crashreplay.core.storage.IncidentDao
import com.crashreplay.core.storage.IncidentRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CrashReplayDatabase =
        Room.databaseBuilder(context, CrashReplayDatabase::class.java, CrashReplayDatabase.NAME)
            .addMigrations(CrashReplayDatabase.MIGRATION_2_3)
            // Pre-1.0: the schema is still moving and no user data is precious yet.
            // This must become a real migration before anyone relies on the app.
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideIncidentDao(db: CrashReplayDatabase): IncidentDao = db.incidentDao()

    @Provides
    fun provideEvidenceDao(db: CrashReplayDatabase): EvidenceDao = db.evidenceDao()

    @Provides
    @Singleton
    fun provideEncryptedFileStore(
        @ApplicationContext context: Context,
    ): EncryptedFileStore = EncryptedFileStore(context)

    @Provides
    @Singleton
    fun provideEvidenceRepository(
        dao: EvidenceDao,
        store: EncryptedFileStore,
    ): EvidenceRepository = EvidenceRepository(dao, store, Dispatchers.IO)

    @Provides
    @Singleton
    fun provideVideoClipStore(store: EncryptedFileStore): VideoClipStore = VideoClipStore(store)

    @Provides
    @Singleton
    fun provideIncidentRepository(
        dao: IncidentDao,
        store: EncryptedFileStore,
    ): IncidentRepository = IncidentRepository(dao, store, Dispatchers.IO)
}
