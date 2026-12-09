package com.mayesogo.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    version = 2,
    exportSchema = true,
)
abstract class MayesoGoDatabase : RoomDatabase() {
    abstract fun examDao(): ExamDao

    abstract fun questionDao(): QuestionDao

    abstract fun sessionDao(): SessionDao

    companion object {
        const val NAME = "mayesogo.db"

        /**
         * Adds the exam-screen state: the attempt's shuffle setting, the last
         * question viewed and the local flag marker. Existing answers and
         * sessions are preserved.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE sessions ADD COLUMN randomize INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "ALTER TABLE sessions ADD COLUMN currentQuestionId INTEGER"
                )
                db.execSQL(
                    "ALTER TABLE answers ADD COLUMN flagged INTEGER NOT NULL DEFAULT 0"
                )
            }
        }
    }
}
