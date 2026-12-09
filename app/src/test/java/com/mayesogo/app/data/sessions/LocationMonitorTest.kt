package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.platform.location.LocationSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationMonitorTest {
    @Test
    fun locationCheckIsLoggedAtMostOnceEveryFiveMinutes() {
        val monitor = LocationMonitor()

        assertEquals(
            listOf(EventType.LOCATION_CHECK),
            monitor.onReading(sample(), insideArea = true, at = 0).types(),
        )
        assertTrue(monitor.onReading(sample(), true, at = 30_000).isEmpty())
        assertTrue(monitor.onReading(sample(), true, at = 299_999).isEmpty())

        val fiveMinutes = monitor.onReading(sample(), true, at = 300_000)
        assertEquals(listOf(EventType.LOCATION_CHECK), fiveMinutes.types())
    }

    @Test
    fun leftAreaNeedsThreeConsecutiveOutsideReadings() {
        val monitor = LocationMonitor()

        monitor.onReading(sample(), insideArea = true, at = 0)
        assertTrue(
            monitor.onReading(sample(), false, at = 30_000).none {
                it.type == EventType.LEFT_AREA
            }
        )
        assertTrue(
            monitor.onReading(sample(), false, at = 60_000).none {
                it.type == EventType.LEFT_AREA
            }
        )
        assertEquals(
            listOf(EventType.LEFT_AREA),
            monitor.onReading(sample(), false, at = 90_000).types(),
        )

        monitor.onReading(sample(), true, at = 120_000)
        monitor.onReading(sample(), false, at = 150_000)
        monitor.onReading(sample(), false, at = 180_000)
        assertEquals(
            listOf(EventType.LEFT_AREA),
            monitor.onReading(sample(), false, at = 210_000).types(),
        )
        assertTrue(
            monitor.onReading(sample(), false, at = 240_000).none {
                it.type == EventType.LEFT_AREA
            }
        )
    }

    @Test
    fun noFixIsLoggedOncePerOutageAndAgainAfterRecovery() {
        val monitor = LocationMonitor()

        assertEquals(
            listOf(EventType.NO_FIX, EventType.LOCATION_CHECK),
            monitor.onReading(null, insideArea = null, at = 0).types(),
        )
        assertTrue(monitor.onReading(null, null, at = 30_000).isEmpty())

        monitor.onReading(sample(), insideArea = true, at = 60_000)
        assertEquals(
            listOf(EventType.NO_FIX),
            monitor.onReading(null, null, at = 90_000).types(),
        )
    }

    @Test
    fun mockLocationIsLoggedOncePerContinuousRun() {
        val monitor = LocationMonitor()

        assertEquals(
            listOf(EventType.MOCK_LOCATION, EventType.LOCATION_CHECK),
            monitor.onReading(sample(isMock = true), true, at = 0).types(),
        )
        assertTrue(
            monitor.onReading(sample(isMock = true), true, at = 30_000).isEmpty()
        )

        monitor.onReading(sample(), true, at = 60_000)
        assertEquals(
            listOf(EventType.MOCK_LOCATION),
            monitor.onReading(sample(isMock = true), true, at = 90_000).types(),
        )
    }

    @Test
    fun eventsCarryTheReadingThatProducedThem() {
        val monitor = LocationMonitor()

        val event = monitor
            .onReading(sample(lat = -15.3833, lng = 35.3333), true, at = 0)
            .single()

        assertEquals(EventType.LOCATION_CHECK, event.type)
        assertEquals(-15.3833, event.lat!!, 0.0)
        assertEquals(35.3333, event.lng!!, 0.0)
        assertEquals(5.0, event.accuracyM!!, 0.0)
        assertEquals(true, event.insideArea)
    }

    private fun sample(
        lat: Double = 0.0,
        lng: Double = 0.0,
        isMock: Boolean = false,
    ) = LocationSample(
        lat = lat,
        lng = lng,
        accuracyM = 5.0,
        isMock = isMock,
    )

    private fun List<MonitoredLocationEvent>.types() = map { it.type }
}
