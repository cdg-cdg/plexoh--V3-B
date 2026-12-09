package com.cdgapp.plexoh.di

import com.cdgapp.plexoh.data.engines.CompositeMediaExtractorEngine
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.repository.RoomLibraryRepository
import com.cdgapp.plexoh.data.shield.RealShieldFilterProvider
import com.cdgapp.plexoh.data.sniffer.RealStreamSnifferEngine
import com.cdgapp.plexoh.data.stub.StubScreencastProvider
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.MediaProcessorEngine
import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {

    @Binds
    @Singleton
    abstract fun bindMediaExtractorEngine(impl: CompositeMediaExtractorEngine): MediaExtractorEngine

    @Binds
    @Singleton
    abstract fun bindMediaProcessorEngine(impl: YoutubeDLMediaEngine): MediaProcessorEngine

    @Binds
    @Singleton
    abstract fun bindShieldFilterProvider(impl: RealShieldFilterProvider): ShieldFilterProvider

    @Binds
    @Singleton
    abstract fun bindStreamSnifferEngine(impl: RealStreamSnifferEngine): StreamSnifferEngine

    @Binds
    @Singleton
    abstract fun bindScreencastProvider(impl: StubScreencastProvider): ScreencastProvider

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: RoomLibraryRepository): LibraryRepository
}
