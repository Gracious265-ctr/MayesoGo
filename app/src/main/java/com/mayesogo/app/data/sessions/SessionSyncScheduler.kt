package com.mayesogo.app.data.sessions

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mayesogo.app.data.sync.SessionSyncWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Asks the background sync system to upload submitted attempts. */
interface SessionSyncScheduler {
    /** Upload one just-submitted attempt as soon as the phone is online. */
    fun scheduleUpload(sessionId: String)

    /** Sweep every attempt that is still waiting (app start, exam list open). */
    fun schedulePending()
}

/**
 * Enqueues one unique, network-constrained WorkManager job.
 *
 * Unique work keeps the app-start, exam-list and submit triggers from racing.
 * A pending sweep keeps an in-flight retry (and its exponential backoff); a
 * just-submitted attempt replaces it so the new attempt uploads promptly. When
 * no work is pending either trigger starts a new run at once.
 */
class WorkManagerSessionSyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : SessionSyncScheduler {
    override fun scheduleUpload(sessionId: String) = enqueue(sessionId)

    override fun schedulePending() = enqueue(null)

    private fun enqueue(sessionId: String?) {
        val request = OneTimeWorkRequestBuilder<SessionSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                MIN_BACKOFF_SECONDS,
                TimeUnit.SECONDS,
            )
            .apply {
                if (sessionId != null) {
                    setInputData(
                        workDataOf(SessionSyncWorker.KEY_SESSION_ID to sessionId)
                    )
                }
            }
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            SessionSyncWorker.UNIQUE_WORK_NAME,
            if (sessionId == null) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private companion object {
        const val MIN_BACKOFF_SECONDS = 30L
    }
}
