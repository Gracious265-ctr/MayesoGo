package com.mayesogo.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.ResultDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.QuestionEntity
import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity

@Database(
    entities = [
        ExamEntity::class,
        QuestionEntity::class,
        SessionEntity::class,
        AnswerEntity::class,
        SessionEventEntity::class,
        ResultEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class MayesoGoDatabase : RoomDatabase() {
    abstract fun examDao(): ExamDao

    abstract fun questionDao(): QuestionDao

    abstract fun sessionDao(): SessionDao

    abstract fun resultDao(): ResultDao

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

        /**
         * Adds the released-results cache. It is independent of the exams and
         * sessions tables, so existing attempts and packages are untouched.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `results` (
                        `id` INTEGER NOT NULL,
                        `examId` INTEGER NOT NULL,
                        `examTitle` TEXT NOT NULL,
                        `courseCode` TEXT NOT NULL,
                        `courseTitle` TEXT NOT NULL,
                        `score` TEXT NOT NULL,
                        `total` TEXT NOT NULL,
                        `releasedAt` INTEGER NOT NULL,
                        `fetchedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_results_examId` " +
                        "ON `results` (`examId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_results_releasedAt` " +
                        "ON `results` (`releasedAt`)"
                )
            }
        }
    }
}
