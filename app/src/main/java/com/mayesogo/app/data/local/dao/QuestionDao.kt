package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.QuestionEntity

@Dao
abstract class QuestionDao {
    @Query("SELECT * FROM questions WHERE examId = :examId ORDER BY position ASC, id ASC")
    abstract suspend fun getForExam(examId: Long): List<QuestionEntity>

    @Upsert
    abstract suspend fun upsertAll(questions: List<QuestionEntity>)

    @Query("DELETE FROM questions WHERE examId = :examId")
    abstract suspend fun deleteForExam(examId: Long)

    @Query("DELETE FROM questions WHERE examId = :examId AND id NOT IN (:keepIds)")
    abstract suspend fun deleteMissing(examId: Long, keepIds: List<Long>)

    /**
     * Replace the cached questions for one exam. Called once, when the package
     * is decrypted at start, so a newer package cannot leave stale questions
     * behind.
     */
    @Transaction
    open suspend fun replaceForExam(examId: Long, questions: List<QuestionEntity>) {
        deleteForExam(examId)
        upsertAll(questions)
    }
}
