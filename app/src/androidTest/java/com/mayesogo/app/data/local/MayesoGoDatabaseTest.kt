package com.mayesogo.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.ResultDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.QuestionEntity
import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.data.sessions.DefaultExamSessionRepository
import com.mayesogo.app.data.sync.RoomSessionSyncStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MayesoGoDatabaseTest {
    private lateinit var database: MayesoGoDatabase
    private lateinit var examDao: ExamDao
    private lateinit var sessionDao: SessionDao
    private lateinit var questionDao: QuestionDao
    private lateinit var resultDao: ResultDao

    private val sessionId = "b6f7e6e8-5c0f-4a49-9f1a-3b4c8d2e1f00"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            MayesoGoDatabase::class.java,
        ).allowMainThreadQueries().build()
        examDao = database.examDao()
        sessionDao = database.sessionDao()
        questionDao = database.questionDao()
        resultDao = database.resultDao()

        runBlocking {
            examDao.upsert(
                ExamEntity(
                    id = 1,
                    title = "Mid-term",
                    courseCode = "CS101",
                    courseTitle = "Intro",
                    startAt = 1_000,
                    endAt = 10_000,
                    durationMinutes = 60,
                    graceMinutes = 5,
                    packageVersion = 1,
                    serverPackageVersion = 1,
                )
            )
            sessionDao.upsert(
                SessionEntity(
                    id = sessionId,
                    examId = 1,
                    deviceId = "device-1",
                    seed = 42,
                    packageVersion = 1,
                    startedAt = 1_000,
                    deadlineAt = 4_600,
                    elapsedRealtimeAnchor = 500,
                    bootCount = 3,
                )
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun saveAnswerIncrementsTheRevisionAtomically() = runBlocking {
        val first = sessionDao.getAnswer(sessionId, 7)
        assertNull(first)

        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 7,
            selection = "[21]",
            text = "",
            answeredAt = 1_100,
        )
        val created = sessionDao.getAnswer(sessionId, 7)
        assertNotNull(created)
        assertEquals(0, created!!.revision)
        assertEquals("[21]", created.selection)

        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 7,
            selection = "[21,24]",
            text = "changed",
            answeredAt = 1_200,
        )
        val updated = sessionDao.getAnswer(sessionId, 7)
        assertEquals(1, updated!!.revision)
        assertEquals("[21,24]", updated.selection)
        assertEquals("changed", updated.text)
        assertEquals(1_200L, updated.answeredAt)
    }

    @Test
    fun appendEventAssignsIncreasingSequenceNumbers() = runBlocking {
        val first = sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = "LOCATION_CHECK",
                at = 1_100,
            )
        )
        val second = sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = "APP_BACKGROUND",
                at = 1_200,
            )
        )

        assertEquals(1L, first)
        assertEquals(2L, second)
        assertEquals(
            listOf(1L, 2L),
            sessionDao.getEvents(sessionId).map { it.seq },
        )
    }

    @Test
    fun aReceiptCountsAnsweredRowsAndTracksSyncStatus() = runBlocking {
        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 7,
            selection = "[21]",
            text = "",
            answeredAt = 1_100,
        )
        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 8,
            selection = "[]",
            text = "Essay text",
            answeredAt = 1_200,
        )
        sessionDao.setQuestionFlag(sessionId, 9, true)
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.SUBMITTED,
            submittedAt = 4_500,
            syncStatus = SyncStatus.PENDING,
        )

        val repository =
            DefaultExamSessionRepository(sessionDao, examDao, questionDao)
        val pending = repository.observeReceipt(sessionId).first()!!
        assertEquals("Mid-term", pending.examTitle)
        assertEquals(4_500L, pending.submittedAt)
        assertEquals(2, pending.answeredCount)
        assertEquals(SyncStatus.PENDING, pending.syncStatus)

        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.SYNCED,
            syncedAt = 5_000,
        )
        val synced = repository.observeReceipt(sessionId).first()!!
        assertEquals(SyncStatus.SYNCED, synced.syncStatus)
        assertEquals(5_000L, synced.syncedAt)
    }

    @Test
    fun appendEventKeepsTheLocationPayload() = runBlocking {
        sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = "LEFT_AREA",
                at = 1_300,
                lat = -15.3833,
                lng = 35.3333,
                accuracyM = 4.5,
                isMock = true,
                insideArea = false,
            )
        )

        val event = sessionDao.getEvents(sessionId).single()
        assertEquals("LEFT_AREA", event.type)
        assertEquals(-15.3833, event.lat!!, 0.0)
        assertEquals(35.3333, event.lng!!, 0.0)
        assertEquals(4.5, event.accuracyM!!, 0.0)
        assertTrue(event.isMock)
        assertEquals(false, event.insideArea)
    }

    @Test
    fun createSessionWithEventsWritesTheSessionAndSequencesItsEvents() = runBlocking {
        val newSession = SessionEntity(
            id = "new-session",
            examId = 1,
            deviceId = "device-2",
            seed = 99,
            packageVersion = 1,
            startedAt = 2_000,
            deadlineAt = 5_600,
            elapsedRealtimeAnchor = 900,
            bootCount = 4,
        )

        sessionDao.createSessionWithEvents(
            newSession,
            listOf(
                SessionEventEntity(
                    sessionId = "",
                    seq = 0,
                    type = "LOCATION_CHECK",
                    at = 2_000,
                    lat = -15.78,
                    lng = 35.0,
                    insideArea = true,
                ),
                SessionEventEntity(
                    sessionId = "",
                    seq = 0,
                    type = "QR_SCANNED",
                    at = 2_050,
                ),
            ),
        )

        assertEquals(newSession, sessionDao.getById("new-session"))
        val events = sessionDao.getEvents("new-session")
        assertEquals(listOf(1L, 2L), events.map { it.seq })
        assertEquals(
            listOf("LOCATION_CHECK", "QR_SCANNED"),
            events.map { it.type },
        )
        assertEquals("new-session", events.first().sessionId)
    }

    @Test
    fun pendingUploadsOnlyReturnsSubmittedUnsyncedSessions() = runBlocking {
        assertEquals(emptyList<SessionEntity>(), sessionDao.pendingUploads())

        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.SUBMITTED,
            submittedAt = 4_500,
            syncStatus = SyncStatus.PENDING,
        )
        assertEquals(1, sessionDao.pendingUploads().size)

        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.SYNCED,
            syncedAt = 4_600,
        )
        assertEquals(emptyList<SessionEntity>(), sessionDao.pendingUploads())
    }

    @Test
    fun pendingUploadsExcludesFailedAttempts() = runBlocking {
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.SUBMITTED,
            submittedAt = 4_500,
            syncStatus = SyncStatus.PENDING,
        )
        assertEquals(1, sessionDao.pendingUploads().size)

        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.FAILED,
            error = "The server rejected this attempt (HTTP 400).",
        )

        assertEquals(emptyList<SessionEntity>(), sessionDao.pendingUploads())
    }

    @Test
    fun onlyInProgressAttemptsPastTheirDeadlineAreOverdue() = runBlocking {
        assertEquals(
            emptyList<SessionEntity>(),
            sessionDao.inProgressWithDeadlineBefore(4_599),
        )
        assertEquals(
            listOf(sessionId),
            sessionDao.inProgressWithDeadlineBefore(4_600).map { it.id },
        )

        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.AUTO_SUBMITTED,
            submittedAt = 4_600,
            syncStatus = SyncStatus.PENDING,
        )

        assertEquals(
            emptyList<SessionEntity>(),
            sessionDao.inProgressWithDeadlineBefore(9_999),
        )
    }

    @Test
    fun updatePackageKeepsTheMetadataTogether() = runBlocking {
        examDao.updatePackage(
            examId = 1,
            path = "/data/user/0/com.mayesogo.app/files/exams/1.mgp",
            sha256 = "abc123",
            version = 2,
            downloadedAt = 2_000,
        )

        val exam = examDao.getById(1)!!
        assertEquals(2, exam.packageVersion)
        assertEquals("abc123", exam.packageSha256)
        assertEquals(2_000L, exam.downloadedAt)
        assertEquals(true, exam.isDownloaded)
    }

    @Test
    fun anAutoSubmittedSessionIsPendingAndCanBeMarkedAsATimeAnomaly() = runBlocking {
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.AUTO_SUBMITTED,
            submittedAt = 4_500,
            syncStatus = SyncStatus.PENDING,
        )
        sessionDao.markTimeAnomaly(sessionId)

        val session = sessionDao.getById(sessionId)!!
        assertEquals(SessionStatus.AUTO_SUBMITTED, session.status)
        assertTrue(session.timeAnomaly)
        assertEquals(1, sessionDao.pendingUploads().size)
    }

    @Test
    fun flaggingKeepsTheAnswerAndItsRevision() = runBlocking {
        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 7,
            selection = "[21]",
            text = "",
            answeredAt = 1_100,
        )

        sessionDao.setQuestionFlag(sessionId, 7, flagged = true)
        val flagged = sessionDao.getAnswer(sessionId, 7)!!
        assertTrue(flagged.flagged)
        assertEquals("[21]", flagged.selection)
        assertEquals(0, flagged.revision)
        assertEquals(1_100L, flagged.answeredAt)

        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = 7,
            selection = "[21,24]",
            text = "",
            answeredAt = 1_200,
        )
        val updated = sessionDao.getAnswer(sessionId, 7)!!
        assertTrue(updated.flagged)
        assertEquals(1, updated.revision)
    }

    @Test
    fun theCurrentQuestionAndStoredQuestionsRoundTrip() = runBlocking {
        sessionDao.updateCurrentQuestion(sessionId, 7)
        assertEquals(7L, sessionDao.getById(sessionId)!!.currentQuestionId)

        questionDao.replaceForExam(
            examId = 1,
            questions = listOf(question(id = 1, position = 1), question(id = 2, position = 2)),
        )
        assertEquals(
            listOf(1L, 2L),
            questionDao.getForExam(1).map { it.id },
        )

        questionDao.replaceForExam(
            examId = 1,
            questions = listOf(question(id = 2, position = 2)),
        )
        assertEquals(
            listOf(2L),
            questionDao.getForExam(1).map { it.id },
        )
    }

    @Test
    fun resultCacheStoresReleasedScoresAndPrunesMissing() = runBlocking {
        resultDao.replaceAll(
            listOf(
                result(id = 1, releasedAt = 1_000),
                result(id = 2, releasedAt = 2_000),
            )
        )
        assertEquals(
            listOf(2L, 1L),
            resultDao.getAll().map { it.id },
        )

        resultDao.replaceAll(
            listOf(
                result(id = 2, releasedAt = 2_000, score = "15.00"),
                result(id = 3, releasedAt = 3_000),
            )
        )
        val stored = resultDao.getAll()
        assertEquals(listOf(3L, 2L), stored.map { it.id })
        assertEquals("15.00", stored.last().score)

        resultDao.replaceAll(emptyList())
        assertEquals(emptyList<ResultEntity>(), resultDao.getAll())
    }

    @Test
    fun aFailedUploadCanBeResetToPendingForARetry() = runBlocking {
        val store = RoomSessionSyncStore(sessionDao)
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.SUBMITTED,
            submittedAt = 4_500,
            syncStatus = SyncStatus.FAILED,
        )
        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.FAILED,
            error = "The server rejected this attempt (HTTP 400).",
        )
        assertEquals(
            false,
            store.retryFailedUpload("another-session"),
        )

        assertTrue(store.retryFailedUpload(sessionId))
        val retried = sessionDao.getById(sessionId)!!
        assertEquals(SyncStatus.PENDING, retried.syncStatus)
        assertNull(retried.syncError)
        assertEquals(1, sessionDao.pendingUploads().size)

        // A pending attempt is already queued; retrying it is a no-op.
        assertEquals(false, store.retryFailedUpload(sessionId))
    }

    private fun result(
        id: Long,
        releasedAt: Long,
        score: String = "18.00",
    ) = ResultEntity(
        id = id,
        examId = 10,
        examTitle = "Mid-term",
        courseCode = "CS101",
        courseTitle = "Intro",
        score = score,
        total = "20.00",
        releasedAt = releasedAt,
        fetchedAt = 10_000,
    )

    private fun question(id: Long, position: Int) = QuestionEntity(
        examId = 1,
        id = id,
        position = position,
        type = "MCQ",
        text = "Question $id",
        marks = "1.00",
        optionsJson = "[]",
    )
}
