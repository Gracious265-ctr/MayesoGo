package com.mayesogo.app.di

import android.content.Context
import com.mayesogo.app.data.exams.DefaultExamRepository
import com.mayesogo.app.data.exams.DownloadRetryPolicy
import com.mayesogo.app.data.exams.ExamRepository
import com.mayesogo.app.data.exams.ExponentialBackoffRetryPolicy
import com.mayesogo.app.data.exams.PackageMetadataStore
import com.mayesogo.app.data.exams.PackageStore
import com.mayesogo.app.data.exams.RoomPackageMetadataStore
import com.mayesogo.app.data.results.DefaultResultsRepository
import com.mayesogo.app.data.results.ResultsRepository
import com.mayesogo.app.data.sessions.CryptoExamPackageOpener
import com.mayesogo.app.data.sessions.DefaultExamSessionRepository
import com.mayesogo.app.data.sessions.DefaultStartExamRepository
import com.mayesogo.app.data.sessions.ExamPackageOpener
import com.mayesogo.app.data.sessions.ExamSessionRepository
import com.mayesogo.app.data.sessions.RoomStartExamStore
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sessions.StartExamRepository
import com.mayesogo.app.data.sessions.StartExamStore
import com.mayesogo.app.data.sessions.WorkManagerSessionSyncScheduler
import com.mayesogo.app.data.sync.ApiSessionUploader
import com.mayesogo.app.data.sync.RoomSessionSyncStore
import com.mayesogo.app.data.sync.SessionSyncStore
import com.mayesogo.app.data.sync.SessionUploader
import com.mayesogo.app.platform.device.AndroidSessionClock
import com.mayesogo.app.platform.device.DeviceIdSource
import com.mayesogo.app.platform.device.PersistentDeviceIdSource
import com.mayesogo.app.platform.device.SecureSeedSource
import com.mayesogo.app.platform.device.SeedSource
import com.mayesogo.app.platform.device.SessionClock
import com.mayesogo.app.platform.location.FusedLocationSource
import com.mayesogo.app.platform.location.LocationSource
import com.mayesogo.app.platform.time.MinuteTicker
import com.mayesogo.app.platform.time.SecondTicker
import com.mayesogo.app.platform.time.SystemTimeProvider
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.TimerTicker
import com.mayesogo.app.platform.time.UiTicker
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds
    @Singleton
    abstract fun bindExamRepository(impl: DefaultExamRepository): ExamRepository

    @Binds
    @Singleton
    abstract fun bindResultsRepository(
        impl: DefaultResultsRepository,
    ): ResultsRepository

    @Binds
    abstract fun bindTimeProvider(impl: SystemTimeProvider): TimeProvider

    @Binds
    abstract fun bindUiTicker(impl: MinuteTicker): UiTicker

    @Binds
    abstract fun bindTimerTicker(impl: SecondTicker): TimerTicker

    @Binds
    abstract fun bindPackageMetadataStore(
        impl: RoomPackageMetadataStore,
    ): PackageMetadataStore

    @Binds
    abstract fun bindDownloadRetryPolicy(
        impl: ExponentialBackoffRetryPolicy,
    ): DownloadRetryPolicy

    @Binds
    @Singleton
    abstract fun bindStartExamRepository(
        impl: DefaultStartExamRepository,
    ): StartExamRepository

    @Binds
    abstract fun bindStartExamStore(impl: RoomStartExamStore): StartExamStore

    @Binds
    abstract fun bindExamSessionRepository(
        impl: DefaultExamSessionRepository,
    ): ExamSessionRepository

    @Binds
    @Singleton
    abstract fun bindSessionSyncScheduler(
        impl: WorkManagerSessionSyncScheduler,
    ): SessionSyncScheduler

    @Binds
    abstract fun bindSessionSyncStore(
        impl: RoomSessionSyncStore,
    ): SessionSyncStore

    @Binds
    abstract fun bindSessionUploader(
        impl: ApiSessionUploader,
    ): SessionUploader

    @Binds
    abstract fun bindExamPackageOpener(
        impl: CryptoExamPackageOpener,
    ): ExamPackageOpener

    @Binds
    abstract fun bindLocationSource(impl: FusedLocationSource): LocationSource

    @Binds
    abstract fun bindSessionClock(impl: AndroidSessionClock): SessionClock

    @Binds
    abstract fun bindDeviceIdSource(
        impl: PersistentDeviceIdSource,
    ): DeviceIdSource

    @Binds
    abstract fun bindSeedSource(impl: SecureSeedSource): SeedSource

    companion object {
        @Provides
        @Singleton
        fun providePackageStore(@ApplicationContext context: Context): PackageStore =
            PackageStore(File(context.filesDir, "exams"))
    }
}
