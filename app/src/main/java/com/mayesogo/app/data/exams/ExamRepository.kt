package com.mayesogo.app.data.exams

import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.data.remote.dto.ExamDto
import java.io.IOException
import java.time.OffsetDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import retrofit2.HttpException

sealed interface ExamRefreshResult {
    data class Success(val count: Int) : ExamRefreshResult

    data object Offline : ExamRefreshResult

    data class Error(val message: String) : ExamRefreshResult
}

/**
 * Exam list data. The UI always reads from Room, so a successful refresh is
 * the only path that touches the network and the list keeps working offline.
 */
interface ExamRepository {
    fun observeExams(): Flow<List<ExamEntity>>

    fun observeSessions(): Flow<List<SessionEntity>>

    suspend fun refresh(): ExamRefreshResult

    suspend fun downloadPackage(
        examId: Long,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): PackageDownloadResult
}

class DefaultExamRepository @Inject constructor(
    private val api: MayesoGoApi,
    private val examDao: ExamDao,
    private val sessionDao: SessionDao,
    private val packageDownloader: PackageDownloader,
) : ExamRepository {
    override fun observeExams(): Flow<List<ExamEntity>> = examDao.observeAll()

    override fun observeSessions(): Flow<List<SessionEntity>> = sessionDao.observeAll()

    override suspend fun downloadPackage(
        examId: Long,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
    ): PackageDownloadResult = packageDownloader.download(examId, onProgress)

    override suspend fun refresh(): ExamRefreshResult = try {
        val remote = api.exams()
        val fetchedAt = System.currentTimeMillis()
        examDao.upsertFetched(remote.map { it.toEntity(fetchedAt) })
        examDao.pruneMissing(remote.map { it.id })
        ExamRefreshResult.Success(remote.size)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: HttpException) {
        ExamRefreshResult.Error(
            if (error.code() == 401 || error.code() == 403) {
                "Your session has expired. Sign in again."
            } else {
                "Could not load exams (HTTP ${error.code()})."
            }
        )
    } catch (error: IOException) {
        ExamRefreshResult.Offline
    } catch (error: RuntimeException) {
        ExamRefreshResult.Error("Unexpected exam data from the server.")
    }
}

/** Parse DRF's ISO-8601 timestamps, which carry an offset such as +02:00. */
internal fun parseServerDateTime(value: String): Long =
    OffsetDateTime.parse(value).toInstant().toEpochMilli()

internal fun ExamDto.toEntity(fetchedAt: Long): ExamEntity = ExamEntity(
    id = id,
    title = title,
    courseCode = course.code,
    courseTitle = course.title,
    startAt = parseServerDateTime(startAt),
    endAt = parseServerDateTime(endAt),
    durationMinutes = durationMinutes,
    graceMinutes = graceMinutes,
    instructions = instructions,
    locationMode = location.mode,
    venueLat = location.centre?.lat,
    venueLng = location.centre?.lng,
    radiusM = location.radiusM,
    wifiName = location.wifiName,
    // The package columns describe what is on disk, so they stay at their
    // "not downloaded" defaults until phase 5.1 stores a verified file.
    packageVersion = 0,
    serverPackageVersion = packageVersion,
    lastFetchedAt = fetchedAt,
)
