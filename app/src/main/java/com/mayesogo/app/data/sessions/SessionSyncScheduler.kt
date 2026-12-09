package com.mayesogo.app.data.sessions

import javax.inject.Inject

/** Asks the background sync system to upload one submitted attempt. */
fun interface SessionSyncScheduler {
    fun scheduleUpload(sessionId: String)
}

/**
 * Phase 6.4 boundary. The WorkManager implementation arrives in phase 7.1;
 * until then the session stays PENDING and the receipt reports that it is saved
 * on the phone.
 */
class DeferredSessionSyncScheduler @Inject constructor() : SessionSyncScheduler {
    override fun scheduleUpload(sessionId: String) = Unit
}
