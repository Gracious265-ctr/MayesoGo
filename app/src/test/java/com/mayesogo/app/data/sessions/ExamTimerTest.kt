package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.local.entity.SessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamTimerTest {
    @Test
    fun aMatchingBootCountUsesTheMonotonicElapsedAnchor() {
        val remaining = ExamTimer.remaining(
            session = session(),
            nowWallMillis = 9_999_999,
            nowElapsedMillis = 1_500,
            currentBootCount = 3,
        )

        assertEquals(2_600L, remaining.millis)
        assertFalse(remaining.usedWallClock)
    }

    @Test
    fun aChangedBootCountFallsBackToTheWallClockDeadline() {
        val remaining = ExamTimer.remaining(
            session = session(),
            nowWallMillis = 3_000,
            nowElapsedMillis = 999_999,
            currentBootCount = 4,
        )

        assertEquals(1_600L, remaining.millis)
        assertTrue(remaining.usedWallClock)
    }

    @Test
    fun anExpiredSessionNeverReportsNegativeTime() {
        val monotonic = ExamTimer.remaining(
            session = session(),
            nowWallMillis = 1,
            nowElapsedMillis = 5_000,
            currentBootCount = 3,
        )
        val wallClock = ExamTimer.remaining(
            session = session(),
            nowWallMillis = 5_000,
            nowElapsedMillis = 1,
            currentBootCount = 9,
        )

        assertEquals(0L, monotonic.millis)
        assertEquals(0L, wallClock.millis)
    }

    @Test
    fun warningsStartAtTenMinutesAndAgainAtOneMinute() {
        assertNull(ExamTimer.warningFor(600_001))
        assertEquals(TimerWarning.TEN_MINUTES, ExamTimer.warningFor(600_000))
        assertEquals(TimerWarning.TEN_MINUTES, ExamTimer.warningFor(60_001))
        assertEquals(TimerWarning.ONE_MINUTE, ExamTimer.warningFor(60_000))
        assertEquals(TimerWarning.ONE_MINUTE, ExamTimer.warningFor(1))
        assertNull(ExamTimer.warningFor(0))
    }

    private fun session() = SessionEntity(
        id = "session-1",
        examId = 1,
        deviceId = "device-1",
        seed = 42,
        packageVersion = 1,
        startedAt = 1_000,
        deadlineAt = 4_600,
        elapsedRealtimeAnchor = 500,
        bootCount = 3,
    )
}
