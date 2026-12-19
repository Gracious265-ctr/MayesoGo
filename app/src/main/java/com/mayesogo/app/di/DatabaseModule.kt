package com.mayesogo.app.di

import android.content.Context
import androidx.room.Room
import com.mayesogo.app.data.local.MayesoGoDatabase
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.ResultDao
import com.mayesogo.app.data.local.dao.SessionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
    ): MayesoGoDatabase =
        Room.databaseBuilder(
            context,
            MayesoGoDatabase::class.java,
            MayesoGoDatabase.NAME,
        )
            .addMigrations(
                MayesoGoDatabase.MIGRATION_1_2,
                MayesoGoDatabase.MIGRATION_2_3,
            )
            .build()

    @Provides
    fun provideExamDao(database: MayesoGoDatabase): ExamDao = database.examDao()

    @Provides
    fun provideQuestionDao(database: MayesoGoDatabase): QuestionDao =
        database.questionDao()

    @Provides
    fun provideSessionDao(database: MayesoGoDatabase): SessionDao =
        database.sessionDao()

    @Provides
    fun provideResultDao(database: MayesoGoDatabase): ResultDao =
        database.resultDao()
}
