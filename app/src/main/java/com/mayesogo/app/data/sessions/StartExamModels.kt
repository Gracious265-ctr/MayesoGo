package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.QuestionEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity

/** How much of the start window remains for an exam. */
sealed interface StartWindow {
    data class Open(val opensAt: Long, val closesAt: Long) : StartWindow

    data class TooEarly(val opensAt: Long) : StartWindow

    data object Ended : StartWindow
}

/**
 * The server accepts a session that starts from `start_at - grace_minutes`
 * until `end_at`. Mirroring that window here avoids a start the upload would
 * later reject. The phone clock is advisory; the server remains the authority.
 */
fun startWindowFor(exam: ExamEntity, now: Long): StartWindow {
    val opensAt = exam.startAt - exam.graceMinutes * 60_000L
    return when {
        now < opensAt -> StartWindow.TooEarly(opensAt)
        now > exam.endAt -> StartWindow.Ended
        else -> StartWindow.Open(opensAt, exam.endAt)
    }
}

/** One location fix, ready to record as evidence on the session. */
data class StartLocationEvidence(
    val lat: Double,
    val lng: Double,
    val accuracyM: Double?,
    val isMock: Boolean,
    val insideArea: Boolean,
    val at: Long,
)

/**
 * What happened before the QR was scanned. A no-fix start for a
 * `GEOFENCE_QR` exam sets [locationOverride]; the session still records both
 * `NO_FIX` and `LOCATION_OVERRIDE`.
 */
data class StartEvidence(
    val location: StartLocationEvidence?,
    val noFix: Boolean,
    val locationOverride: Boolean,
    val locationAt: Long,
    val qrAt: Long,
)

sealed interface StartResult {
    data class Started(val sessionId: String) : StartResult

    data class AlreadyInProgress(val sessionId: String) : StartResult

    data class Submitted(val sessionId: String) : StartResult

    data class Rejected(val message: String) : StartResult
}

/** The small part of Room that starting a session needs. */
interface StartExamStore {
    suspend fun exam(examId: Long): ExamEntity?

    suspend fun existingSession(examId: Long): SessionEntity?

    /** Cache the decrypted questions so the exam screen can reopen offline. */
    suspend fun saveQuestions(examId: Long, questions: List<QuestionEntity>)

    suspend fun createSession(
        session: SessionEntity,
        events: List<SessionEventEntity>,
    )
}
