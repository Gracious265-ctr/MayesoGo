package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.exams.ExamOrdering
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.StoredExamQuestions
import com.mayesogo.app.data.local.SelectionCodec
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Everything the exam screen needs, already in the attempt's display order. */
data class ExamSessionSnapshot(
    val session: SessionEntity,
    val exam: ExamEntity,
    val questions: List<PackageQuestion>,
    val answers: List<AnswerEntity>,
)

/** What the receipt screen shows once an attempt is submitted. */
data class ExamReceipt(
    val examTitle: String,
    val submittedAt: Long,
    val answeredCount: Int,
    val syncStatus: String,
    val syncedAt: Long?,
)

/**
 * The exam screen's only data boundary. Answers are written one at a time so
 * the screen never needs to know about Room or the package file.
 */
interface ExamSessionRepository {
    suspend fun load(sessionId: String): ExamSessionSnapshot?

    suspend fun saveAnswer(
        sessionId: String,
        questionId: Long,
        selection: String,
        text: String,
        answeredAt: Long,
    )

    suspend fun setFlag(sessionId: String, questionId: Long, flagged: Boolean)

    suspend fun setCurrentQuestion(sessionId: String, questionId: Long)

    /** Mark an attempt whose time reached zero; it becomes pending upload. */
    suspend fun autoSubmit(sessionId: String, submittedAt: Long)

    /** Record that the monotonic anchor was unusable after a reboot. */
    suspend fun markClockAnomaly(sessionId: String, at: Long)

    /** Append a lifecycle audit event such as APP_BACKGROUND. */
    suspend fun logEvent(sessionId: String, type: String, at: Long)

    /** Append a location-derived audit event with its reading attached. */
    suspend fun logLocationEvent(sessionId: String, event: MonitoredLocationEvent)

    /** Mark a live attempt as submitted by the student. */
    suspend fun submit(sessionId: String, submittedAt: Long)

    /** Observe the receipt fields; updates when the upload status changes. */
    fun observeReceipt(sessionId: String): Flow<ExamReceipt?>
}

class DefaultExamSessionRepository @Inject constructor(
    private val sessionDao: SessionDao,
    private val examDao: ExamDao,
    private val questionDao: QuestionDao,
) : ExamSessionRepository {
    override suspend fun load(sessionId: String): ExamSessionSnapshot? {
        val session = sessionDao.getById(sessionId) ?: return null
        val exam = examDao.getById(session.examId) ?: return null
        val stored = questionDao.getForExam(exam.id)
        val questions = ExamOrdering.order(
            questions = stored.map(StoredExamQuestions::toQuestion),
            randomize = session.randomize,
            seed = session.seed,
        )
        return ExamSessionSnapshot(
            session = session,
            exam = exam,
            questions = questions,
            answers = sessionDao.getAnswers(sessionId),
        )
    }

    override suspend fun saveAnswer(
        sessionId: String,
        questionId: Long,
        selection: String,
        text: String,
        answeredAt: Long,
    ) {
        sessionDao.saveAnswer(
            sessionId = sessionId,
            questionId = questionId,
            selection = selection,
            text = text,
            answeredAt = answeredAt,
        )
    }

    override suspend fun setFlag(
        sessionId: String,
        questionId: Long,
        flagged: Boolean,
    ) {
        sessionDao.setQuestionFlag(
            sessionId = sessionId,
            questionId = questionId,
            flagged = flagged,
        )
    }

    override suspend fun setCurrentQuestion(sessionId: String, questionId: Long) {
        sessionDao.updateCurrentQuestion(sessionId, questionId)
    }

    override suspend fun autoSubmit(sessionId: String, submittedAt: Long) {
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.AUTO_SUBMITTED,
            submittedAt = submittedAt,
            syncStatus = SyncStatus.PENDING,
        )
    }

    override suspend fun markClockAnomaly(sessionId: String, at: Long) {
        sessionDao.markTimeAnomaly(sessionId)
        sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = EventType.CLOCK_ANOMALY,
                at = at,
            )
        )
    }

    override suspend fun logEvent(sessionId: String, type: String, at: Long) {
        sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = type,
                at = at,
            )
        )
    }

    override suspend fun logLocationEvent(
        sessionId: String,
        event: MonitoredLocationEvent,
    ) {
        sessionDao.appendEvent(
            SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = event.type,
                at = event.at,
                lat = event.lat,
                lng = event.lng,
                accuracyM = event.accuracyM,
                isMock = event.isMock,
                insideArea = event.insideArea,
            )
        )
    }

    override suspend fun submit(sessionId: String, submittedAt: Long) {
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.SUBMITTED,
            submittedAt = submittedAt,
            syncStatus = SyncStatus.PENDING,
        )
    }

    override fun observeReceipt(sessionId: String): Flow<ExamReceipt?> =
        sessionDao.observeById(sessionId).map { session ->
            if (session == null) {
                null
            } else {
                val exam = examDao.getById(session.examId)
                if (exam == null) {
                    null
                } else {
                    ExamReceipt(
                        examTitle = exam.title,
                        submittedAt = session.submittedAt ?: session.deadlineAt,
                        answeredCount = sessionDao.getAnswers(sessionId).count {
                            isAnswered(it)
                        },
                        syncStatus = session.syncStatus,
                        syncedAt = session.syncedAt,
                    )
                }
            }
        }

    private fun isAnswered(answer: AnswerEntity): Boolean =
        SelectionCodec.decode(answer.selection).isNotEmpty() ||
            answer.text.isNotBlank()
}
