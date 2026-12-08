package com.mayesogo.app.di

import android.content.Context
import com.mayesogo.app.data.exams.DefaultExamRepository
import com.mayesogo.app.data.exams.DownloadRetryPolicy
import com.mayesogo.app.data.exams.ExamRepository
import com.mayesogo.app.data.exams.ExponentialBackoffRetryPolicy
import com.mayesogo.app.data.exams.PackageMetadataStore
import com.mayesogo.app.data.exams.PackageStore
import com.mayesogo.app.data.exams.RoomPackageMetadataStore
import com.mayesogo.app.platform.time.MinuteTicker
import com.mayesogo.app.platform.time.SystemTimeProvider
import com.mayesogo.app.platform.time.TimeProvider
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
    abstract fun bindTimeProvider(impl: SystemTimeProvider): TimeProvider

    @Binds
    abstract fun bindUiTicker(impl: MinuteTicker): UiTicker

    @Binds
    abstract fun bindPackageMetadataStore(
        impl: RoomPackageMetadataStore,
    ): PackageMetadataStore

    @Binds
    abstract fun bindDownloadRetryPolicy(
        impl: ExponentialBackoffRetryPolicy,
    ): DownloadRetryPolicy

    companion object {
        @Provides
        @Singleton
        fun providePackageStore(@ApplicationContext context: Context): PackageStore =
            PackageStore(File(context.filesDir, "exams"))
    }
}
