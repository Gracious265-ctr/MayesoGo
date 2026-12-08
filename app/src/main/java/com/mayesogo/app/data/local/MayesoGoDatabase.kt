package com.mayesogo.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.QuestionEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity

@Database(
    entities = [
        ExamEntity::class,
        QuestionEntity::class,
        SessionEntity::class,
        AnswerEntity::class,
        SessionEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class MayesoGoDatabase : RoomDatabase() {
    abstract fun examDao(): ExamDao

    abstract fun questionDao(): QuestionDao

    abstract fun sessionDao(): SessionDao

    companion object {
        const val NAME = "mayesogo.db"
    }
}
