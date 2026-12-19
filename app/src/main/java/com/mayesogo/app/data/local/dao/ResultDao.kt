package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.ResultEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ResultDao {
    @Query("SELECT * FROM results ORDER BY releasedAt DESC, id DESC")
    abstract fun observeAll(): Flow<List<ResultEntity>>

    @Query("SELECT * FROM results ORDER BY releasedAt DESC, id DESC")
    abstract suspend fun getAll(): List<ResultEntity>

    @Upsert
    abstract suspend fun upsertAll(results: List<ResultEntity>)

    /** Replace the cache with exactly the results the server considers released. */
    @Transaction
    open suspend fun replaceAll(results: List<ResultEntity>) {
        if (results.isEmpty()) {
            clear()
        } else {
            upsertAll(results)
            deleteMissing(results.map { it.id })
        }
    }

    @Query("DELETE FROM results WHERE id NOT IN (:keepIds)")
    abstract suspend fun deleteMissing(keepIds: List<Long>)

    @Query("DELETE FROM results")
    abstract suspend fun clear()
}
