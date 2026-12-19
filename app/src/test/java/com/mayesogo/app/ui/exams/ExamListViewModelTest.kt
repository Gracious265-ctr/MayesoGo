package com.mayesogo.app.ui.exams

import com.mayesogo.app.data.exams.ExamRefreshResult
import com.mayesogo.app.data.exams.ExamRepository
import com.mayesogo.app.data.exams.PackageDownloadResult
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sync.SessionSyncStore
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.UiTicker
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExamListViewModelTest {
    private val now = Instant.parse("2026-12-08T06:00:00Z").toEpochMilli()
    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun examBeforeTheDownloadWindowIsUpcoming() = runTest {
        val exam = exam(id = 1, startAt = now + 48 * HOUR)

        val state = viewModelFor(listOf(exam)).uiState.value

        assertEquals(ExamUiStatus.UPCOMING, state.exams.single().status)
        assertEquals(48 * HOUR, state.exams.single().startsInMillis)
    }

    @Test
    fun examInsideTheDownloadWindowIsReadyToDownload() = runTest {
        val exam = exam(id = 1, startAt = now + 2 * HOUR)

        val state = viewModelFor(listOf(exam)).uiState.value

        assertEquals(ExamUiStatus.READY_TO_DOWNLOAD, state.exams.single().status)
    }

    @Test
    fun downloadedExamShowsDownloaded() = runTest {
        val exam = exam(id = 1, startAt = now + 2 * HOUR, downloaded = true)

        val state = viewModelFor(listOf(exam)).uiState.value

        assertEquals(ExamUiStatus.DOWNLOADED, state.exams.single().status)
    }

    @Test
    fun startedExamThatWasNotDownloadedStaysReady() = runTest {
        val exam = exam(
            id = 1,
            startAt = now - 10 * MINUTE,
            endAt = now + 50 * MINUTE,
        )

        val state = viewModelFor(listOf(exam)).uiState.value

        assertEquals(ExamUiStatus.READY_TO_DOWNLOAD, state.exams.single().status)
        assertNull("A started exam has no countdown", state.exams.single().startsInMillis)
    }

    @Test
    fun pastExamWithoutASessionIsClosed() = runTest {
        val exam = exam(
            id = 1,
            startAt = now - 2 * HOUR,
            endAt = now - HOUR,
        )

        val state = viewModelFor(listOf(exam)).uiState.value

        assertEquals(ExamUiStatus.CLOSED, state.exams.single().status)
    }

    @Test
    fun theNewestSessionDecidesTheExamState() = runTest {
        val exams = listOf(
            exam(id = 1, startAt = now - 30 * MINUTE),
            exam(id = 2, startAt = now - 3 * HOUR, endAt = now - HOUR),
            exam(id = 3, startAt = now - 5 * HOUR, endAt = now - 2 * HOUR),
        )
        val sessions = listOf(
            session(examId = 1, status = SessionStatus.IN_PROGRESS),
            session(examId = 2, status = SessionStatus.SUBMITTED),
            session(
                examId = 3,
                status = SessionStatus.SUBMITTED,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val state = viewModelFor(exams, sessions).uiState.value

        val statuses = state.exams.associate { it.exam.id to it.status }
        assertEquals(ExamUiStatus.IN_PROGRESS, statuses[1])
        assertEquals(ExamUiStatus.SUBMITTED, statuses[2])
        assertEquals(ExamUiStatus.SYNCED, statuses[3])
    }

    @Test
    fun offlineRefreshKeepsTheCachedList() = runTest {
        val exam = exam(id = 1, startAt = now + 2 * HOUR)

        val state = viewModelFor(
            exams = listOf(exam),
            refreshResult = ExamRefreshResult.Offline,
        ).uiState.value

        assertEquals(1, state.exams.size)
        assertTrue(state.isOffline)
        assertFalse(state.isInitialLoading)
        assertNull(state.error)
    }

    @Test
    fun failedRefreshSurfacesTheMessage() = runTest {
        val state = viewModelFor(
            refreshResult = ExamRefreshResult.Error("Could not load exams (HTTP 500)."),
        ).uiState.value

        assertTrue(state.exams.isEmpty())
        assertFalse(state.isOffline)
        assertEquals("Could not load exams (HTTP 500).", state.error)
    }

    @Test
    fun failedDownloadShowsTheErrorOnTheExam() = runTest {
        val exam = exam(id = 1, startAt = now + 2 * HOUR)
        val viewModel = viewModelFor(
            exams = listOf(exam),
            downloadResult = PackageDownloadResult.Error(
                "The downloaded package failed its checksum. Try again."
            ),
        )

        viewModel.download(1)
        advanceUntilIdle()

        val download = viewModel.uiState.value.downloads[1]
        assertNotNull(download)
        assertFalse(download!!.inProgress)
        assertEquals(
            "The downloaded package failed its checksum. Try again.",
            download.error,
        )
    }

    @Test
    fun successfulDownloadClearsItsProgressEntry() = runTest {
        val exam = exam(id = 1, startAt = now + 2 * HOUR)
        val viewModel = viewModelFor(
            exams = listOf(exam),
            downloadResult = PackageDownloadResult.Success(
                path = "/files/exams/1-v1.mgp",
                sha256 = "sha-1",
                version = 1,
            ),
        )

        viewModel.download(1)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.downloads.isEmpty())
    }

    @Test
    fun countdownAndDurationAreHumanReadable() {
        assertEquals("2d 3h", formatCountdown(51 * HOUR))
        assertEquals("2h 5m", formatCountdown(2 * HOUR + 5 * MINUTE))
        assertEquals("42m", formatCountdown(42 * MINUTE))
        assertEquals("<1m", formatCountdown(30_000))

        assertEquals("1h 30m", formatDuration(90))
        assertEquals("2h", formatDuration(120))
        assertEquals("45m", formatDuration(45))
    }

    @Test
    fun startTimeIsShownInBlantyreTime() {
        // 06:00 UTC is 08:00 in Malawi (CAT, no daylight saving).
        val startUtc = Instant.parse("2026-12-10T06:00:00Z").toEpochMilli()

        assertEquals("Thu 10 Dec, 08:00", formatStartTime(startUtc))
    }

    @Test
    fun openingTheListSchedulesPendingUploads() = runTest {
        val scheduler = FakeSessionSyncScheduler()

        viewModelFor(
            exams = listOf(exam(id = 1, startAt = now + 2 * HOUR)),
            syncScheduler = scheduler,
        )

        assertEquals(1, scheduler.pendingCalls)
        assertEquals(0, scheduler.uploadCalls)
    }

    @Test
    fun submittedAttemptsCarryTheirSyncBadgeAndFailureReason() = runTest {
        val exams = listOf(
            exam(id = 1, startAt = now - HOUR),
            exam(id = 2, startAt = now - 2 * HOUR),
            exam(id = 3, startAt = now - 3 * HOUR),
        )
        val sessions = listOf(
            session(
                examId = 1,
                status = SessionStatus.SUBMITTED,
                syncStatus = SyncStatus.PENDING,
            ),
            session(
                examId = 2,
                status = SessionStatus.SUBMITTED,
                syncStatus = SyncStatus.FAILED,
                syncError = "The server rejected this attempt (HTTP 400).",
            ),
            session(
                examId = 3,
                status = SessionStatus.AUTO_SUBMITTED,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val state = viewModelFor(exams, sessions).uiState.value

        val sync = state.exams.associate { it.exam.id to it.sync }
        assertEquals(SyncStatus.PENDING, sync[1]?.status)
        assertEquals(SyncStatus.FAILED, sync[2]?.status)
        assertEquals(
            "The server rejected this attempt (HTTP 400).",
            sync[2]?.error,
        )
        assertEquals(SyncStatus.SYNCED, sync[3]?.status)
    }

    @Test
    fun inProgressAttemptHasNoSyncBadge() = runTest {
        val state = viewModelFor(
            exams = listOf(exam(id = 1, startAt = now - HOUR)),
            sessions = listOf(session(examId = 1, status = SessionStatus.IN_PROGRESS)),
        ).uiState.value

        assertNull(state.exams.single().sync)
    }

    @Test
    fun retryingAFailedUploadResetsItAndQueuesIt() = runTest {
        val scheduler = FakeSessionSyncScheduler()
        val store = FakeSessionSyncStore(retryResult = true)
        val viewModel = viewModelFor(
            exams = listOf(exam(id = 1, startAt = now - HOUR)),
            sessions = listOf(
                session(
                    examId = 1,
                    status = SessionStatus.SUBMITTED,
                    syncStatus = SyncStatus.FAILED,
                ),
            ),
            syncScheduler = scheduler,
            syncStore = store,
        )

        viewModel.retrySync("session-1")
        advanceUntilIdle()

        assertEquals(listOf("session-1"), store.retried)
        assertEquals(listOf("session-1"), scheduler.uploaded)
    }

    private class FakeSessionSyncScheduler : SessionSyncScheduler {
        var pendingCalls = 0
        val uploaded = mutableListOf<String>()
        val uploadCalls: Int get() = uploaded.size

        override fun scheduleUpload(sessionId: String) {
            uploaded += sessionId
        }

        override fun schedulePending() {
            pendingCalls += 1
        }
    }

    private class FakeSessionSyncStore(
        private val retryResult: Boolean = false,
    ) : SessionSyncStore {
        val retried = mutableListOf<String>()

        override suspend fun session(sessionId: String): SessionEntity? = null

        override suspend fun pendingSessions(): List<SessionEntity> = emptyList()

        override suspend fun answers(sessionId: String): List<AnswerEntity> =
            emptyList()

        override suspend fun events(sessionId: String): List<SessionEventEntity> =
            emptyList()

        override suspend fun markSynced(sessionId: String, syncedAt: Long) = Unit

        override suspend fun markFailed(sessionId: String, reason: String) = Unit

        override suspend fun retryFailedUpload(sessionId: String): Boolean {
            retried += sessionId
            return retryResult
        }

        override suspend fun overdueInProgress(now: Long): List<SessionEntity> =
            emptyList()

        override suspend fun autoSubmit(sessionId: String, at: Long) = Unit
    }

    private fun TestScope.viewModelFor(
        exams: List<ExamEntity> = emptyList(),
        sessions: List<SessionEntity> = emptyList(),
        refreshResult: ExamRefreshResult = ExamRefreshResult.Success(exams.size),
        downloadResult: PackageDownloadResult = PackageDownloadResult.AlreadyDownloaded(0),
        syncScheduler: SessionSyncScheduler = FakeSessionSyncScheduler(),
        syncStore: SessionSyncStore = FakeSessionSyncStore(),
    ): ExamListViewModel {
        val repository = FakeExamRepository(
            exams = MutableStateFlow(exams),
            sessions = MutableStateFlow(sessions),
            refreshResult = refreshResult,
            downloadResult = downloadResult,
        )
        val viewModel = ExamListViewModel(
            repository = repository,
            timeProvider = TimeProvider { now },
            ticker = UiTicker { flowOf(Unit) },
            syncScheduler = syncScheduler,
            syncStore = syncStore,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()
        return viewModel
    }

    private fun exam(
        id: Long,
        startAt: Long,
        endAt: Long = startAt + HOUR,
        downloaded: Boolean = false,
    ) = ExamEntity(
        id = id,
        title = "Exam $id",
        courseCode = "CS$id",
        courseTitle = "Course $id",
        startAt = startAt,
        endAt = endAt,
        durationMinutes = 60,
        graceMinutes = 10,
        packagePath = if (downloaded) "/files/exams/$id.mgp" else null,
        packageSha256 = if (downloaded) "sha-$id" else null,
        packageVersion = if (downloaded) 1 else 0,
        serverPackageVersion = 1,
    )

    private fun session(
        examId: Long,
        status: String,
        syncStatus: String = SyncStatus.PENDING,
        syncError: String? = null,
    ) = SessionEntity(
        id = "session-$examId",
        examId = examId,
        deviceId = "device-1",
        seed = 7,
        packageVersion = 1,
        startedAt = now - 10 * MINUTE,
        deadlineAt = now + 50 * MINUTE,
        elapsedRealtimeAnchor = 0,
        bootCount = 1,
        status = status,
        syncStatus = syncStatus,
        syncError = syncError,
    )

    private class FakeExamRepository(
        private val exams: MutableStateFlow<List<ExamEntity>>,
        private val sessions: MutableStateFlow<List<SessionEntity>>,
        private val refreshResult: ExamRefreshResult,
        private val downloadResult: PackageDownloadResult,
    ) : ExamRepository {
        override fun observeExams(): Flow<List<ExamEntity>> = exams

        override fun observeSessions(): Flow<List<SessionEntity>> = sessions

        override suspend fun refresh(): ExamRefreshResult = refreshResult

        override suspend fun downloadPackage(
            examId: Long,
            onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
        ): PackageDownloadResult = downloadResult
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
