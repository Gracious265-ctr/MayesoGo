package com.mayesogo.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SessionDao {
    @Query("SELECT * FROM sessions WHERE id = :sessionId")
    abstract suspend fun getById(sessionId: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE id = :sessionId")
    abstract fun observeById(sessionId: String): Flow<SessionEntity?>

    @Query("SELECT * FROM sessions WHERE examId = :examId ORDER BY startedAt DESC LIMIT 1")
    abstract suspend fun getForExam(examId: Long): SessionEntity?

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC")
    abstract fun observeAll(): Flow<List<SessionEntity>>

    @Upsert
    abstract suspend fun upsert(session: SessionEntity)

    @Query(
        """
        SELECT * FROM sessions
        WHERE status IN ('SUBMITTED', 'AUTO_SUBMITTED')
          AND syncStatus = 'PENDING'
        ORDER BY submittedAt ASC
        """
    )
    abstract suspend fun pendingUploads(): List<SessionEntity>

    @Query(
        """
        SELECT * FROM sessions
        WHERE status = 'IN_PROGRESS' AND deadlineAt <= :now
        ORDER BY deadlineAt ASC
        """
    )
    abstract suspend fun inProgressWithDeadlineBefore(
        now: Long,
    ): List<SessionEntity>

    @Query(
        """
        UPDATE sessions SET
            status = :status,
            submittedAt = :submittedAt,
            syncStatus = :syncStatus
        WHERE id = :sessionId
        """
    )
    abstract suspend fun markSubmitted(
        sessionId: String,
        status: String,
        submittedAt: Long,
        syncStatus: String,
    )

    @Query(
        "UPDATE sessions SET syncStatus = :status, syncError = :error, syncedAt = :syncedAt WHERE id = :sessionId"
    )
    abstract suspend fun updateSyncState(
        sessionId: String,
        status: String,
        error: String? = null,
        syncedAt: Long? = null,
    )

    @Query("UPDATE sessions SET timeAnomaly = 1 WHERE id = :sessionId")
    abstract suspend fun markTimeAnomaly(sessionId: String)

    @Query("SELECT * FROM answers WHERE sessionId = :sessionId ORDER BY questionId ASC")
    abstract suspend fun getAnswers(sessionId: String): List<AnswerEntity>

    @Query("SELECT * FROM answers WHERE sessionId = :sessionId AND questionId = :questionId")
    abstract suspend fun getAnswer(sessionId: String, questionId: Long): AnswerEntity?

    @Upsert
    abstract suspend fun upsertAnswer(answer: AnswerEntity)

    @Upsert
    abstract suspend fun upsertAnswers(answers: List<AnswerEntity>)

    /**
     * Save one answer immediately and increment its revision atomically.
     * This is the only write path the exam screen uses.
     */
    @Transaction
    open suspend fun saveAnswer(
        sessionId: String,
        questionId: Long,
        selection: String,
        text: String,
        answeredAt: Long,
    ) {
        val previous = getAnswer(sessionId, questionId)
        upsertAnswer(
            AnswerEntity(
                sessionId = sessionId,
                questionId = questionId,
                selection = selection,
                text = text,
                answeredAt = answeredAt,
                revision = (previous?.revision ?: -1) + 1,
                flagged = previous?.flagged ?: false,
            )
        )
    }

    /**
     * Persist the local "flag for review" marker without changing the answer
     * content or its revision. Flagging an untouched question still creates a
     * row so the marker survives a restart.
     */
    @Transaction
    open suspend fun setQuestionFlag(
        sessionId: String,
        questionId: Long,
        flagged: Boolean,
    ) {
        val previous = getAnswer(sessionId, questionId)
        upsertAnswer(
            AnswerEntity(
                sessionId = sessionId,
                questionId = questionId,
                selection = previous?.selection ?: "[]",
                text = previous?.text.orEmpty(),
                answeredAt = previous?.answeredAt,
                revision = previous?.revision ?: 0,
                flagged = flagged,
            )
        )
    }

    @Query("UPDATE sessions SET currentQuestionId = :questionId WHERE id = :sessionId")
    abstract suspend fun updateCurrentQuestion(sessionId: String, questionId: Long?)

    @Query("SELECT * FROM session_events WHERE sessionId = :sessionId ORDER BY seq ASC")
    abstract suspend fun getEvents(sessionId: String): List<SessionEventEntity>

    @Query("SELECT MAX(seq) FROM session_events WHERE sessionId = :sessionId")
    abstract suspend fun maxEventSeq(sessionId: String): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertEvent(event: SessionEventEntity): Long

    /** Append an event with the next per-session sequence number. */
    @Transaction
    open suspend fun appendEvent(event: SessionEventEntity): Long {
        val seq = (maxEventSeq(event.sessionId) ?: 0L) + 1
        insertEvent(event.copy(seq = seq))
        return seq
    }

    /**
     * Save a new session together with the events that happened before the
     * exam screen opened. Sequences start at 1, matching the upload contract.
     */
    @Transaction
    open suspend fun createSessionWithEvents(
        session: SessionEntity,
        events: List<SessionEventEntity>,
    ) {
        upsert(session)
        var seq = 0L
        for (event in events) {
            seq += 1
            insertEvent(event.copy(sessionId = session.id, seq = seq))
        }
    }
}
