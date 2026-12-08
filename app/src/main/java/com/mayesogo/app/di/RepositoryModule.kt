package com.mayesogo.app.di

import com.mayesogo.app.data.exams.DefaultExamRepository
import com.mayesogo.app.data.exams.ExamRepository
import com.mayesogo.app.platform.time.MinuteTicker
import com.mayesogo.app.platform.time.SystemTimeProvider
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.UiTicker
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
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
}
