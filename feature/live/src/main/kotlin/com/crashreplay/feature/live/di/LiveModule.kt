package com.crashreplay.feature.live.di

import android.content.Context
import com.crashreplay.feature.live.TraceCatalog
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LiveModule {

    @Provides
    @Singleton
    fun provideTraceCatalog(
        @ApplicationContext context: Context,
    ): TraceCatalog = TraceCatalog(context, Dispatchers.IO)
}
