package com.mayesogo.app.data.sync

import com.google.gson.Gson
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.platform.time.TimeProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * Exercises the full upload path (engine → Retrofit → HTTP) against a local
 * MockWebServer, so duplicate uploads and server error classes are covered the
 * same way the phone sees them.
 */
class SessionSyncEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var engine: SessionSyncEngine
    private lateinit var store: FakeStore

    private val now = 1_790_000_000_000L
    private val sessionId = "11111111-2222-3333-4444-555555555555"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create(Gson()))
            .build()
            .create(MayesoGoApi::class.java)

        store = FakeStore(mutableListOf(session()), now)
        engine = SessionSyncEngine(
            store = store,
            uploader = SessionUploader { id, request ->
                api.uploadSession(id, request)
            },
            timeProvider = TimeProvider { now },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun receivedWithMatchingCountsMarksTheAttemptSynced() = runTest {
        server.enqueue(received(answers = 1, events = 1))

        val summary = engine.syncPending()

        assertEquals(1, summary.synced)
        assertEquals(0, summary.retry)
        assertEquals(listOf(sessionId to now), store.synced)
        assertEquals(
            SyncStatus.SYNCED,
            store.sessions.single().syncStatus,
        )

        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("PUT", request.method)
        assertEquals("/api/sessions/$sessionId/", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"question_id\":7"))
        assertTrue(body.contains("\"revision\":3"))
        assertTrue(body.contains("\"started_at\""))
        assertFalse(body.contains("is_correct"))
        assertFalse(body.contains("flagged"))
    }

    @Test
    fun aServerErrorIsRetriedAndTheNextRunSucceeds() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(received(answers = 1, events = 1))

        val first = engine.syncPending()
        assertEquals(1, first.retry)
        assertTrue(first.shouldRetry)
        assertTrue(store.synced.isEmpty())
        assertEquals(SyncStatus.PENDING, store.sessions.single().syncStatus)

        val second = engine.syncPending()
        assertEquals(1, second.synced)
        assertEquals(listOf(sessionId to now), store.synced)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aClientErrorIsMarkedFailedAndNotRetried() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("{\"detail\":\"invalid payload\"}")
        )

        val summary = engine.syncPending()

        assertEquals(1, summary.failed)
        assertFalse(summary.shouldRetry)
        assertEquals(SyncStatus.FAILED, store.sessions.single().syncStatus)
        assertEquals(1, store.failures.size)

        // The failed attempt left the pending queue, so a later run sends nothing.
        assertEquals(0, engine.syncPending().synced)
        assertEquals(UploadOutcome.Skipped, engine.syncSession(sessionId))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anAuthenticationFailureIsRetriedRatherThanDiscarded() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val summary = engine.syncPending()

        assertEquals(1, summary.retry)
        assertTrue(store.synced.isEmpty())
        assertEquals(SyncStatus.PENDING, store.sessions.single().syncStatus)
    }

    @Test
    fun aDuplicateUploadOfTheSameAttemptIsAcceptedTwice() = runTest {
        server.enqueue(received(answers = 1, events = 1))
        server.enqueue(received(answers = 1, events = 1))
        // Simulate a confirmation lost on the way back: the server stored the
        // attempt but the phone stayed PENDING and uploaded it again.
        store.dropNextSynced = true

        assertEquals(UploadOutcome.Success, engine.syncSession(sessionId))
        assertEquals(SyncStatus.PENDING, store.sessions.single().syncStatus)

        assertEquals(UploadOutcome.Success, engine.syncSession(sessionId))
        assertEquals(SyncStatus.SYNCED, store.sessions.single().syncStatus)

        assertEquals(2, server.requestCount)
        val first = server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()
        val second = server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()
        assertEquals(first, second)
    }

    @Test
    fun aPartialConfirmationKeepsTheAttemptPending() = runTest {
        server.enqueue(received(answers = 0, events = 1))

        val summary = engine.syncPending()

        assertEquals(1, summary.retry)
        assertTrue(store.synced.isEmpty())
        assertEquals(SyncStatus.PENDING, store.sessions.single().syncStatus)
    }

    @Test
    fun overdueInProgressAttemptsAreAutoSubmittedAndQueued() = runTest {
        val overdue = session(
            id = "overdue",
            status = SessionStatus.IN_PROGRESS,
            deadlineAt = now - 1,
        )
        val future = session(
            id = "future",
            status = SessionStatus.IN_PROGRESS,
            deadlineAt = now + 60_000,
        )
        store.sessions.clear()
        store.sessions += overdue
        store.sessions += future
        server.enqueue(received(answers = 1, events = 1, id = "overdue"))

        assertEquals(listOf("overdue"), engine.autoSubmitOverdueSessions())
        assertEquals(1, engine.syncPending().synced)
        assertEquals(
            SyncStatus.SYNCED,
            store.sessions.first { it.id == "overdue" }.syncStatus,
        )
        assertEquals(
            SessionStatus.IN_PROGRESS,
            store.sessions.first { it.id == "future" }.status,
        )
    }

    private fun session(
        id: String = sessionId,
        status: String = SessionStatus.SUBMITTED,
        deadlineAt: Long = now + 60_000,
    ) = SessionEntity(
        id = id,
        examId = 1,
        deviceId = "device-1",
        seed = 42,
        appVersion = "1.0",
        packageVersion = 3,
        startedAt = now - 30_000,
        submittedAt = now - 1_000,
        deadlineAt = deadlineAt,
        elapsedRealtimeAnchor = 0,
        bootCount = 1,
        status = status,
        syncStatus = SyncStatus.PENDING,
        startLat = -15.3833,
        startLng = 35.3333,
        startAccuracyM = 4.5,
        startIsMock = false,
    )

    private fun received(
        answers: Int,
        events: Int,
        id: String = sessionId,
    ) = MockResponse()
        .setResponseCode(200)
        .setBody(
            """
            {
              "session_id": "$id",
              "status": "RECEIVED",
              "session_status": "SUBMITTED",
              "server_time": "2026-12-10T06:00:00Z",
              "late": false,
              "answers_received": $answers,
              "events_received": $events,
              "answers_total": $answers,
              "events_total": $events
            }
            """.trimIndent()
        )

    private class FakeStore(
        val sessions: MutableList<SessionEntity>,
        private val now: Long,
    ) : SessionSyncStore {
        val synced = mutableListOf<Pair<String, Long>>()
        val failures = mutableListOf<Pair<String, String>>()
        var dropNextSynced = false

        override suspend fun retryFailedUpload(sessionId: String): Boolean = false

        override suspend fun session(sessionId: String): SessionEntity? =
            sessions.firstOrNull { it.id == sessionId }

        override suspend fun pendingSessions(): List<SessionEntity> =
            sessions.filter {
                it.status in setOf(
                    SessionStatus.SUBMITTED,
                    SessionStatus.AUTO_SUBMITTED,
                ) && it.syncStatus == SyncStatus.PENDING
            }

        override suspend fun answers(sessionId: String): List<AnswerEntity> =
            listOf(
                AnswerEntity(
                    sessionId = sessionId,
                    questionId = 7,
                    selection = "[21,24]",
                    text = "",
                    answeredAt = now - 2_000,
                    revision = 3,
                )
            )

        override suspend fun events(sessionId: String): List<SessionEventEntity> =
            listOf(
                SessionEventEntity(
                    sessionId = sessionId,
                    seq = 1,
                    type = "LOCATION_CHECK",
                    at = now - 2_000,
                    lat = -15.3833,
                    lng = 35.3333,
                    accuracyM = 4.5,
                    insideArea = true,
                )
            )

        override suspend fun markSynced(sessionId: String, syncedAt: Long) {
            if (dropNextSynced) {
                dropNextSynced = false
                return
            }
            synced += sessionId to syncedAt
            update(sessionId) {
                it.copy(syncStatus = SyncStatus.SYNCED, syncedAt = syncedAt)
            }
        }

        override suspend fun markFailed(sessionId: String, reason: String) {
            failures += sessionId to reason
            update(sessionId) {
                it.copy(syncStatus = SyncStatus.FAILED, syncError = reason)
            }
        }

        override suspend fun overdueInProgress(now: Long): List<SessionEntity> =
            sessions.filter {
                it.status == SessionStatus.IN_PROGRESS && it.deadlineAt <= now
            }

        override suspend fun autoSubmit(sessionId: String, at: Long) {
            update(sessionId) {
                it.copy(
                    status = SessionStatus.AUTO_SUBMITTED,
                    submittedAt = at,
                    syncStatus = SyncStatus.PENDING,
                )
            }
        }

        private fun update(
            sessionId: String,
            change: (SessionEntity) -> SessionEntity,
        ) {
            val index = sessions.indexOfFirst { it.id == sessionId }
            if (index >= 0) sessions[index] = change(sessions[index])
        }
    }
}
