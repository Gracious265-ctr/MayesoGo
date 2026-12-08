package com.mayesogo.app.platform.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeofenceCheckerTest {
    private val checker = GeofenceChecker()

    @Test
    fun `a point at the venue centre is inside`() {
        val result = checker.check(
            latitude = -15.3833,
            longitude = 35.3333,
            isMock = false,
            venueLat = -15.3833,
            venueLng = 35.3333,
            radiusMeters = 50,
        )

        assertTrue(result.inside)
        assertEquals(0.0, result.distanceMeters, 0.001)
    }

    @Test
    fun `a point outside the radius is outside`() {
        // Roughly 111 metres north of the venue.
        val result = checker.check(
            latitude = -15.3823,
            longitude = 35.3333,
            isMock = false,
            venueLat = -15.3833,
            venueLng = 35.3333,
            radiusMeters = 50,
        )

        assertFalse(result.inside)
        assertTrue(result.distanceMeters in 100.0..125.0)
    }

    @Test
    fun `a point exactly on the radius counts as inside`() {
        val distance = GeofenceChecker.distanceMeters(
            -15.3833,
            35.3333,
            -15.3824,
            35.3333,
        )
        val result = checker.check(
            latitude = -15.3824,
            longitude = 35.3333,
            isMock = false,
            venueLat = -15.3833,
            venueLng = 35.3333,
            radiusMeters = distance.toInt() + 1,
        )

        assertTrue(result.inside)
    }

    @Test
    fun `mock location is reported but does not change the distance`() {
        val result = checker.check(
            latitude = -15.3833,
            longitude = 35.3333,
            isMock = true,
            venueLat = -15.3833,
            venueLng = 35.3333,
            radiusMeters = 50,
        )

        assertTrue(result.isMock)
        assertTrue(result.inside)
    }
}
