package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.exams.ExamOrdering
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.StoredExamQuestions
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import javax.inject.Inject

/** Everything the exam screen needs, already in the attempt's display order. */
data class ExamSessionSnapshot(
    val session: SessionEntity,
    val exam: ExamEntity,
    val questions: List<PackageQuestion>,
    val answers: List<AnswerEntity>,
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
}
