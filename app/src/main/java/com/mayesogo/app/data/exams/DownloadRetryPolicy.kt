package com.mayesogo.app.data.exams

import javax.inject.Inject
import kotlinx.coroutines.delay

/** Controls how often a package download retries after a network failure. */
interface DownloadRetryPolicy {
    val maxAttempts: Int

    suspend fun waitBefore(attempt: Int)
}

/** Three attempts in total, waiting one second and then two seconds. */
class ExponentialBackoffRetryPolicy @Inject constructor() : DownloadRetryPolicy {
    override val maxAttempts: Int = 3

    override suspend fun waitBefore(attempt: Int) {
        delay(1_000L * attempt)
    }
}
