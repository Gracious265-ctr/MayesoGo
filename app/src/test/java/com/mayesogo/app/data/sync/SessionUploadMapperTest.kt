package com.mayesogo.app.data.sync

import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionUploadMapperTest {
    private val startedAt = Instant.parse("2026-12-10T06:00:00Z").toEpochMilli()
    private val submittedAt = Instant.parse("2026-12-10T07:00:00Z").toEpochMilli()

    @Test
    fun mapsTheAttemptAndItsItemsToTheUploadBody() {
        val request = SessionUploadMapper.toRequest(
            session = session(),
            answers = listOf(
                AnswerEntity(
                    sessionId = "session-1",
                    questionId = 7,
                    selection = "[24,21]",
                    text = "",
                    answeredAt = startedAt + 60_000,
                    revision = 2,
                    flagged = true,
                ),
                AnswerEntity(
                    sessionId = "session-1",
                    questionId = 8,
                    selection = "[]",
                    text = "Essay answer",
                    answeredAt = null,
                    revision = 1,
                ),
                AnswerEntity(
                    sessionId = "session-1",
                    questionId = 9,
                    selection = "[]",
                    text = "",
                    answeredAt = null,
                    revision = 0,
                    flagged = true,
                ),
            ),
            events = listOf(
                SessionEventEntity(
                    sessionId = "session-1",
                    seq = 4,
                    type = "LEFT_AREA",
                    at = startedAt + 90_000,
                    lat = -15.3833,
                    lng = 35.3333,
                    accuracyM = 4.5,
                    isMock = true,
                    insideArea = false,
                )
            ),
        )

        assertEquals(1, request.examId)
        assertEquals("device-1", request.deviceId)
        assertEquals("1.0", request.appVersion)
        assertEquals(3, request.packageVersion)
        assertEquals(42, request.seed)
        assertEquals("2026-12-10T06:00:00Z", request.startedAt)
        assertEquals("2026-12-10T07:00:00Z", request.submittedAt)
        assertEquals(SessionStatus.SUBMITTED, request.status)

        assertEquals(-15.3833, request.startLocation!!.lat, 0.0)
        assertEquals(35.3333, request.startLocation!!.lng, 0.0)
        assertEquals(4.5, request.startLocation!!.accuracyM!!, 0.0)
        assertEquals(false, request.startLocation!!.isMock)

        assertEquals(listOf(24L, 21L), request.answers[0].selection)
        assertEquals("2026-12-10T06:01:00Z", request.answers[0].answeredAt)
        assertEquals(2, request.answers[0].revision)
        assertEquals(2, request.answers.size)
        assertEquals("Essay answer", request.answers[1].text)
        assertNull(request.answers[1].answeredAt)

        val event = request.events.single()
        assertEquals(4L, event.seq)
        assertEquals("LEFT_AREA", event.type)
        assertEquals("2026-12-10T06:01:30Z", event.at)
        assertTrue(event.isMock)
        assertEquals(false, event.insideArea)
    }

    @Test
    fun omitsTheStartLocationWhenItWasNotCaptured() {
        val request = SessionUploadMapper.toRequest(
            session = session(startLat = null, startLng = null),
            answers = emptyList(),
            events = emptyList(),
        )

        assertNull(request.startLocation)
        assertTrue(request.answers.isEmpty())
        assertTrue(request.events.isEmpty())
    }

    private fun session(
        startLat: Double? = -15.3833,
        startLng: Double? = 35.3333,
    ) = SessionEntity(
        id = "session-1",
        examId = 1,
        deviceId = "device-1",
        seed = 42,
        appVersion = "1.0",
        packageVersion = 3,
        startedAt = startedAt,
        submittedAt = submittedAt,
        deadlineAt = submittedAt + 30_000,
        elapsedRealtimeAnchor = 0,
        bootCount = 1,
        status = SessionStatus.SUBMITTED,
        startLat = startLat,
        startLng = startLng,
        startAccuracyM = 4.5,
    )
}
