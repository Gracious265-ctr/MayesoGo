package com.mayesogo.app.platform.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** One location reading, already reduced to what the geofence needs. */
data class LocationSample(
    val lat: Double,
    val lng: Double,
    val accuracyM: Double?,
    val isMock: Boolean,
)

/**
 * A single high-accuracy fix. The caller must already hold the location
 * permission; a missing permission or disabled provider yields null, which the
 * start flow treats as "no fix".
 */
interface LocationSource {
    suspend fun currentLocation(timeoutMillis: Long): LocationSample?
}

class FusedLocationSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : LocationSource {
    private val client = LocationServices.getFusedLocationProviderClient(context)

    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(timeoutMillis: Long): LocationSample? {
        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Fine location permission is required.")
        }
        return withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine { continuation ->
                val token = CancellationTokenSource()
                continuation.invokeOnCancellation { token.cancel() }

                client.getCurrentLocation(
                    Priority.PRIORITY_HIGH_ACCURACY,
                    token.token,
                ).addOnSuccessListener { location ->
                    if (continuation.isActive) {
                        continuation.resume(
                            location?.let {
                                LocationSample(
                                    lat = it.latitude,
                                    lng = it.longitude,
                                    accuracyM = it.accuracy.toDouble(),
                                    isMock = GeofenceChecker.isMockLocation(it),
                                )
                            }
                        )
                    }
                }.addOnFailureListener {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }
}
