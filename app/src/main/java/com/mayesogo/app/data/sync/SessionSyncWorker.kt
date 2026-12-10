package com.mayesogo.app.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Background upload of submitted attempts.
 *
 * The session UUID is generated on the phone, so a retry after a lost response
 * is safe. The worker asks WorkManager to retry (exponential backoff) while at
 * least one attempt is still waiting. Attempts the server rejected with a 4xx
 * are marked FAILED by the engine and are not picked up again.
 */
@HiltWorker
class SessionSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val engine: SessionSyncEngine,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            // Close attempts whose deadline passed while the app was closed.
            engine.autoSubmitOverdueSessions()
            val focus = inputData.getString(KEY_SESSION_ID)
            val focusOutcome = focus?.let { engine.syncSession(it) }

            // Do not immediately retry the focused attempt in the same run;
            // WorkManager's backoff will schedule the next attempt.
            val skip = if (focusOutcome is UploadOutcome.Retry && focus != null) {
                setOf(focus)
            } else {
                emptySet()
            }
            val summary = engine.syncPending(skip = skip)
            if (summary.shouldRetry || focusOutcome is UploadOutcome.Retry) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "session-upload"
        const val KEY_SESSION_ID = "session_id"
    }
}
