package com.mayesogo.app.platform.location

import android.location.Location
import android.os.Build
import javax.inject.Inject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GeofenceResult(
    val inside: Boolean,
    val distanceMeters: Double,
    val isMock: Boolean,
)

/**
 * Pure distance and mock-location checks for a venue geofence.
 *
 * The class works on API 26 through 35. `Location.isMock` exists from API 31;
 * older releases must use the deprecated `isFromMockProvider`.
 */
class GeofenceChecker @Inject constructor() {
    fun check(
        location: Location,
        venueLat: Double,
        venueLng: Double,
        radiusMeters: Int,
    ): GeofenceResult = check(
        latitude = location.latitude,
        longitude = location.longitude,
        isMock = isMockLocation(location),
        venueLat = venueLat,
        venueLng = venueLng,
        radiusMeters = radiusMeters,
    )

    fun check(
        latitude: Double,
        longitude: Double,
        isMock: Boolean,
        venueLat: Double,
        venueLng: Double,
        radiusMeters: Int,
    ): GeofenceResult {
        val distance = distanceMeters(latitude, longitude, venueLat, venueLng)
        return GeofenceResult(
            inside = distance <= radiusMeters,
            distanceMeters = distance,
            isMock = isMock,
        )
    }

    companion object {
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        fun isMockLocation(location: Location): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                location.isMock
            } else {
                @Suppress("DEPRECATION")
                location.isFromMockProvider
            }

        /** Great-circle distance in metres between two WGS-84 points. */
        fun distanceMeters(
            lat1: Double,
            lng1: Double,
            lat2: Double,
            lng2: Double,
        ): Double {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val deltaPhi = Math.toRadians(lat2 - lat1)
            val deltaLambda = Math.toRadians(lng2 - lng1)

            val a = sin(deltaPhi / 2) * sin(deltaPhi / 2) +
                cos(phi1) * cos(phi2) *
                sin(deltaLambda / 2) * sin(deltaLambda / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return EARTH_RADIUS_METERS * c
        }
    }
}
