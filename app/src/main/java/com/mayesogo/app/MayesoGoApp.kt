package com.mayesogo.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sync.SessionSyncEngine
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class MayesoGoApp : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var syncEngine: SessionSyncEngine

    @Inject
    lateinit var syncScheduler: SessionSyncScheduler

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            // Close attempts that ran out of time while the app was closed.
            // This runs offline; the upload itself waits for connectivity.
            runCatching { syncEngine.autoSubmitOverdueSessions() }
            runCatching { syncScheduler.schedulePending() }
        }
    }
}
