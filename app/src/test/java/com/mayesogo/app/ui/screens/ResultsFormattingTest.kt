package com.mayesogo.app.ui.screens

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResultsFormattingTest {
    @Test
    fun serverDecimalsAreTrimmedForDisplay() {
        assertEquals("18", formatScore("18.00"))
        assertEquals("18.5", formatScore("18.50"))
        assertEquals("0", formatScore("0.00"))
        assertEquals("100", formatScore("100.00"))
        assertEquals("not-a-number", formatScore("not-a-number"))
    }

    @Test
    fun percentageIsRoundedToAWholeNumber() {
        assertEquals(90, percentageOf("18.00", "20.00"))
        assertEquals(67, percentageOf("2.00", "3.00"))
        assertEquals(100, percentageOf("5.00", "5.00"))
    }

    @Test
    fun percentageNeedsAValidNonZeroTotal() {
        assertNull(percentageOf("1.00", "0.00"))
        assertNull(percentageOf("nope", "20.00"))
        assertNull(percentageOf("1.00", "nope"))
    }

    @Test
    fun releaseTimeIsShownInBlantyreTime() {
        val released = Instant.parse("2026-12-10T06:00:00Z").toEpochMilli()

        assertEquals("Thu 10 Dec 2026, 08:00", formatReleasedAt(released))
    }
}
