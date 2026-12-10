package com.mayesogo.app.data.sync

import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.platform.time.TimeProvider
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException

/** What one attempt's upload achieved. */
sealed interface UploadOutcome {
    data object Success : UploadOutcome

    /** The attempt is still saved on the phone and should be tried again. */
    data class Retry(val reason: String) : UploadOutcome

    /** The server rejected the attempt; retrying without a change is pointless. */
    data class Failed(val reason: String) : UploadOutcome

    data object Skipped : UploadOutcome
}

data class SyncSummary(
    val synced: Int = 0,
    val failed: Int = 0,
    val retry: Int = 0,
) {
    val shouldRetry: Boolean
        get() = retry > 0
}

/**
 * Uploads submitted attempts, then records the outcome in Room.
 *
 * A retry deliberately leaves the session PENDING: the attempt stays on the
 * phone and the next worker run picks it up. Only a server confirmation of
 * `RECEIVED` with matching item counts marks it SYNCED. A non-retryable 4xx
 * marks it FAILED so it does not block the queue forever.
 */
class SessionSyncEngine @Inject constructor(
    private val store: SessionSyncStore,
    private val uploader: SessionUploader,
    private val timeProvider: TimeProvider,
) {
    /**
     * Close attempts whose deadline passed while the app was not running.
     * They become ordinary submitted attempts and are uploaded immediately.
     */
    suspend fun autoSubmitOverdueSessions(): List<String> {
        val now = timeProvider.nowMillis()
        val overdue = store.overdueInProgress(now)
        val submitted = mutableListOf<String>()
        for (session in overdue) {
            store.autoSubmit(session.id, now)
            submitted += session.id
        }
        return submitted
    }

    /** Upload every attempt waiting in the queue, optionally skipping ids. */
    suspend fun syncPending(skip: Set<String> = emptySet()): SyncSummary {
        var synced = 0
        var failed = 0
        var retry = 0

        for (session in store.pendingSessions()) {
            if (session.id in skip) continue
            when (uploadOutcome(session.id)) {
                UploadOutcome.Success -> synced += 1
                is UploadOutcome.Failed -> failed += 1
                is UploadOutcome.Retry -> retry += 1
                UploadOutcome.Skipped -> Unit
            }
        }

        return SyncSummary(synced = synced, failed = failed, retry = retry)
    }

    /**
     * Upload one attempt even if it is already collected by another run. This
     * is the idempotent path the server expects: the phone-generated UUID and
     * answer revisions make a repeated PUT safe.
     */
    suspend fun syncSession(sessionId: String): UploadOutcome =
        uploadOutcome(sessionId)

    private suspend fun uploadOutcome(sessionId: String): UploadOutcome {
        val session = store.session(sessionId) ?: return UploadOutcome.Skipped
        if (session.status != SessionStatus.SUBMITTED &&
            session.status != SessionStatus.AUTO_SUBMITTED
        ) {
            return UploadOutcome.Skipped
        }
        if (session.syncStatus == SyncStatus.SYNCED ||
            session.syncStatus == SyncStatus.FAILED
        ) {
            // A failed attempt waits for an explicit retry (phase 7.2), which
            // puts it back to PENDING. It is never resent automatically.
            return UploadOutcome.Skipped
        }

        val request = SessionUploadMapper.toRequest(
            session = session,
            answers = store.answers(sessionId),
            events = store.events(sessionId),
        )

        val outcome = try {
            val response = uploader.upload(sessionId, request)
            when {
                response.sessionId != sessionId -> UploadOutcome.Retry(
                    "The server confirmed a different attempt."
                )

                response.status != RECEIVED -> UploadOutcome.Retry(
                    "The server did not confirm the upload yet."
                )

                response.answersReceived != request.answers.size ||
                    response.eventsReceived != request.events.size -> UploadOutcome.Retry(
                    "The server received only part of the attempt."
                )

                else -> UploadOutcome.Success
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (http: HttpException) {
            classifyHttpError(http)
        } catch (io: IOException) {
            UploadOutcome.Retry(io.message ?: "No connection.")
        } catch (unexpected: Exception) {
            // A malformed response is not proof the attempt is invalid, so keep
            // the attempt on the phone rather than losing it.
            UploadOutcome.Retry(unexpected.message ?: "Upload failed.")
        }

        when (outcome) {
            UploadOutcome.Success -> store.markSynced(
                sessionId = sessionId,
                syncedAt = timeProvider.nowMillis(),
            )

            is UploadOutcome.Failed -> store.markFailed(
                sessionId = sessionId,
                reason = outcome.reason,
            )

            is UploadOutcome.Retry,
            UploadOutcome.Skipped,
            -> Unit
        }

        return outcome
    }

    private fun classifyHttpError(http: HttpException): UploadOutcome {
        val code = http.code()
        return when {
            // A failed token refresh can recover after the next sign-in.
            code == 401 || code == 408 || code == 429 ->
                UploadOutcome.Retry("The server asked us to try again ($code).")

            code in 400..499 -> UploadOutcome.Failed(
                "The server rejected this attempt (HTTP $code)."
            )

            else -> UploadOutcome.Retry("The server is busy ($code).")
        }
    }

    private companion object {
        const val RECEIVED = "RECEIVED"
    }
}
