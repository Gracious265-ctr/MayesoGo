package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.local.entity.SessionEntity

/** The countdown threshold that the screen should make prominent. */
enum class TimerWarning {
    TEN_MINUTES,
    ONE_MINUTE,
}

data class RemainingTime(
    val millis: Long,
    /** True when the phone rebooted and the wall-clock deadline was used. */
    val usedWallClock: Boolean,
)

/**
 * Countdown maths for one attempt.
 *
 * While the phone has not rebooted, the monotonic elapsed-realtime clock is
 * authoritative: the wall clock can be changed by the student or by the
 * network, but `SystemClock.elapsedRealtime()` only moves forward. After a
 * reboot the anchor is meaningless, so the wall-clock deadline is the fallback
 * and the caller records `CLOCK_ANOMALY`.
 */
object ExamTimer {
    fun remaining(
        session: SessionEntity,
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        currentBootCount: Int,
    ): RemainingTime {
        val duration = (session.deadlineAt - session.startedAt).coerceAtLeast(0)
        return if (currentBootCount == session.bootCount) {
            val elapsed = (nowElapsedMillis - session.elapsedRealtimeAnchor)
                .coerceAtLeast(0)
            RemainingTime(
                millis = (duration - elapsed).coerceIn(0, duration),
                usedWallClock = false,
            )
        } else {
            RemainingTime(
                millis = (session.deadlineAt - nowWallMillis).coerceAtLeast(0),
                usedWallClock = true,
            )
        }
    }

    fun warningFor(remainingMillis: Long): TimerWarning? = when {
        remainingMillis <= 0 -> null
        remainingMillis <= ONE_MINUTE_MILLIS -> TimerWarning.ONE_MINUTE
        remainingMillis <= TEN_MINUTES_MILLIS -> TimerWarning.TEN_MINUTES
        else -> null
    }

    const val ONE_MINUTE_MILLIS = 60_000L
    const val TEN_MINUTES_MILLIS = 600_000L
}
