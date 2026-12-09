package com.mayesogo.app.platform.time

import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Wall-clock time source, replaceable in tests. */
fun interface TimeProvider {
    fun nowMillis(): Long
}

class SystemTimeProvider @Inject constructor() : TimeProvider {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

/** Emits once immediately and then at a fixed interval, for countdowns. */
fun interface UiTicker {
    fun ticks(): Flow<Unit>
}

class MinuteTicker @Inject constructor() : UiTicker {
    override fun ticks(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(INTERVAL_MILLIS)
        }
    }

    private companion object {
        const val INTERVAL_MILLIS = 60_000L
    }
}

/** A second-resolution ticker for the exam countdown. */
fun interface TimerTicker {
    fun ticks(): Flow<Unit>
}

class SecondTicker @Inject constructor() : TimerTicker {
    override fun ticks(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(INTERVAL_MILLIS)
        }
    }

    private companion object {
        const val INTERVAL_MILLIS = 1_000L
    }
}
