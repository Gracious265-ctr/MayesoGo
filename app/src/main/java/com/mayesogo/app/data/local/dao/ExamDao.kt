package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.ExamEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ExamDao {
    @Query("SELECT * FROM exams ORDER BY startAt ASC")
    abstract fun observeAll(): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams WHERE id = :examId")
    abstract fun observeById(examId: Long): Flow<ExamEntity?>

    @Query("SELECT * FROM exams WHERE id = :examId")
    abstract suspend fun getById(examId: Long): ExamEntity?

    @Query("SELECT * FROM exams ORDER BY startAt ASC")
    abstract suspend fun getAll(): List<ExamEntity>

    @Upsert
    abstract suspend fun upsertAll(exams: List<ExamEntity>)

    @Upsert
    abstract suspend fun upsert(exam: ExamEntity)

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
    abstract suspend fun updatePackage(
        examId: Long,
        path: String,
        sha256: String,
        version: Int,
        downloadedAt: Long,
    )

    /**
     * Store a server refresh without losing the package already on disk.
     *
     * A refresh replaces the server-owned columns (title, times, versions,
     * location). The local package columns only change through
     * [updatePackage], so they are copied from the existing row.
     */
    @Transaction
    open suspend fun upsertFetched(fetched: List<ExamEntity>) {
        for (exam in fetched) {
            val existing = getById(exam.id)
            upsert(
                if (existing == null) {
                    exam
                } else {
                    exam.copy(
                        packagePath = existing.packagePath,
                        packageSha256 = existing.packageSha256,
                        packageVersion = existing.packageVersion,
                        downloadedAt = existing.downloadedAt,
                    )
                }
            )
        }
    }

    /**
     * Drop exams the server no longer lists. Exams with a local session are
     * kept, because the attempt history must stay readable offline.
     */
    @Transaction
    open suspend fun pruneMissing(keepIds: List<Long>) {
        if (keepIds.isEmpty()) {
            deleteAllWithoutSessions()
        } else {
            deleteMissing(keepIds)
        }
    }

    @Query(
        """
        DELETE FROM exams
        WHERE id NOT IN (:keepIds)
          AND id NOT IN (SELECT examId FROM sessions)
        """
    )
    abstract suspend fun deleteMissing(keepIds: List<Long>)

    @Query(
        """
        DELETE FROM exams
        WHERE id NOT IN (SELECT examId FROM sessions)
        """
    )
    abstract suspend fun deleteAllWithoutSessions()

    @Query("DELETE FROM exams")
    abstract suspend fun clear()
}
