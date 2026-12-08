package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.QuestionEntity

@Dao
interface QuestionDao {
    @Query("SELECT * FROM questions WHERE examId = :examId ORDER BY position ASC")
    suspend fun getForExam(examId: Long): List<QuestionEntity>

    @Upsert
    suspend fun upsertAll(questions: List<QuestionEntity>)

    @Query("DELETE FROM questions WHERE examId = :examId")
    suspend fun deleteForExam(examId: Long)

    @Query("DELETE FROM questions WHERE examId = :examId AND id NOT IN (:keepIds)")
    suspend fun deleteMissing(examId: Long, keepIds: List<Long>)
}
