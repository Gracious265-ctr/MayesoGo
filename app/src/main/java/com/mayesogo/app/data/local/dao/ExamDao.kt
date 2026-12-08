package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.ExamEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamDao {
    @Query("SELECT * FROM exams ORDER BY startAt ASC")
    fun observeAll(): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE id = :examId")
    fun observeById(examId: Long): Flow<ExamEntity?>

    @Query("SELECT * FROM exams WHERE id = :examId")
    suspend fun getById(examId: Long): ExamEntity?

    @Query("SELECT * FROM exams ORDER BY startAt ASC")
    suspend fun getAll(): List<ExamEntity>

    @Upsert
    suspend fun upsertAll(exams: List<ExamEntity>)

    @Upsert
    suspend fun upsert(exam: ExamEntity)

    @Query(
        """
        UPDATE exams SET
            packagePath = :path,
            packageSha256 = :sha256,
            packageVersion = :version,
            downloadedAt = :downloadedAt
        WHERE id = :examId
        """
    )
    suspend fun updatePackage(
        examId: Long,
        path: String,
        sha256: String,
        version: Int,
        downloadedAt: Long,
    )

    @Query("DELETE FROM exams WHERE id NOT IN (:keepIds)")
    suspend fun deleteMissing(keepIds: List<Long>)

    @Query("DELETE FROM exams")
    suspend fun clear()
}
