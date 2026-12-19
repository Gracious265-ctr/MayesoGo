package com.mayesogo.app.data.sync

import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import javax.inject.Inject

/** The Room reads and writes the sync engine needs, kept behind an interface. */
interface SessionSyncStore {
    suspend fun session(sessionId: String): SessionEntity?

    /** Submitted attempts that have not yet been confirmed by the server. */
    suspend fun pendingSessions(): List<SessionEntity>

    suspend fun answers(sessionId: String): List<AnswerEntity>

    suspend fun events(sessionId: String): List<SessionEventEntity>

    suspend fun markSynced(sessionId: String, syncedAt: Long)

    suspend fun markFailed(sessionId: String, reason: String)

    /**
     * Put a FAILED upload back in the queue. Returns true when a failed
     * attempt was found and reset.
     */
    suspend fun retryFailedUpload(sessionId: String): Boolean

    /** In-progress attempts whose wall-clock deadline has already passed. */
    suspend fun overdueInProgress(now: Long): List<SessionEntity>

    suspend fun autoSubmit(sessionId: String, at: Long)
}

class RoomSessionSyncStore @Inject constructor(
    private val sessionDao: SessionDao,
) : SessionSyncStore {
    override suspend fun session(sessionId: String): SessionEntity? =
        sessionDao.getById(sessionId)

    override suspend fun pendingSessions(): List<SessionEntity> =
        sessionDao.pendingUploads()

    override suspend fun answers(sessionId: String): List<AnswerEntity> =
        sessionDao.getAnswers(sessionId)

    override suspend fun events(sessionId: String): List<SessionEventEntity> =
        sessionDao.getEvents(sessionId)

    override suspend fun markSynced(sessionId: String, syncedAt: Long) {
        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.SYNCED,
            error = null,
            syncedAt = syncedAt,
        )
    }

    override suspend fun markFailed(sessionId: String, reason: String) {
        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.FAILED,
            error = reason,
        )
    }

    override suspend fun retryFailedUpload(sessionId: String): Boolean {
        val session = sessionDao.getById(sessionId) ?: return false
        if (session.syncStatus != SyncStatus.FAILED) return false
        sessionDao.updateSyncState(
            sessionId = sessionId,
            status = SyncStatus.PENDING,
            error = null,
            syncedAt = null,
        )
        return true
    }

    override suspend fun overdueInProgress(now: Long): List<SessionEntity> =
        sessionDao.inProgressWithDeadlineBefore(now)

    override suspend fun autoSubmit(sessionId: String, at: Long) {
        sessionDao.markSubmitted(
            sessionId = sessionId,
            status = SessionStatus.AUTO_SUBMITTED,
            submittedAt = at,
            syncStatus = SyncStatus.PENDING,
        )
    }
}
