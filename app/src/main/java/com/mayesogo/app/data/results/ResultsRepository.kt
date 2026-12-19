package com.mayesogo.app.data.results

import com.mayesogo.app.data.exams.parseServerDateTime
import com.mayesogo.app.data.local.dao.ResultDao
import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.data.remote.dto.ResultDto
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import retrofit2.HttpException

sealed interface ResultsRefreshResult {
    data class Success(val count: Int) : ResultsRefreshResult

    data object Offline : ResultsRefreshResult

    data class Error(val message: String) : ResultsRefreshResult
}

/**
 * Released results. The screen always reads from Room, so the last released
 * results stay visible when the phone is offline.
 */
interface ResultsRepository {
    fun observeResults(): Flow<List<ResultEntity>>

    suspend fun refresh(): ResultsRefreshResult
}

class DefaultResultsRepository @Inject constructor(
    private val api: MayesoGoApi,
    private val resultDao: ResultDao,
) : ResultsRepository {
    override fun observeResults(): Flow<List<ResultEntity>> =
        resultDao.observeAll()

    override suspend fun refresh(): ResultsRefreshResult = try {
        val remote = api.results()
        val fetchedAt = System.currentTimeMillis()
        resultDao.replaceAll(remote.map { it.toEntity(fetchedAt) })
        ResultsRefreshResult.Success(remote.size)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: HttpException) {
        ResultsRefreshResult.Error(
            if (error.code() == 401 || error.code() == 403) {
                "Your session has expired. Sign in again."
            } else {
                "Could not load results (HTTP ${error.code()})."
            }
        )
    } catch (error: IOException) {
        ResultsRefreshResult.Offline
    } catch (error: RuntimeException) {
        ResultsRefreshResult.Error("Unexpected result data from the server.")
    }
}

internal fun ResultDto.toEntity(fetchedAt: Long): ResultEntity = ResultEntity(
    id = id,
    examId = exam.id,
    examTitle = exam.title,
    courseCode = course.code,
    courseTitle = course.title,
    score = score,
    total = total,
    releasedAt = parseServerDateTime(releasedAt),
    fetchedAt = fetchedAt,
)
