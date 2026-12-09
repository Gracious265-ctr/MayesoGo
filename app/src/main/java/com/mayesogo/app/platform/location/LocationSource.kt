package com.mayesogo.app.platform.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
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
 * Location readings for the start flow and the in-exam monitor.
 *
 * The caller must already hold the location permission; a missing permission
 * or disabled provider yields null, which callers treat as "no fix".
 */
interface LocationSource {
    suspend fun currentLocation(timeoutMillis: Long): LocationSample?

    /**
     * Continuous readings while collecting. A null emission means the provider
     * currently has no usable fix; collectors should not stop on it.
     *
     * The default implementation polls [currentLocation]; the fused provider
     * overrides it with push-based updates.
     */
    fun locationUpdates(intervalMillis: Long): Flow<LocationSample?> = flow {
        while (currentCoroutineContext().isActive) {
            emit(currentLocation(intervalMillis))
            delay(intervalMillis)
        }
    }
}

class FusedLocationSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : LocationSource {
    private val client = LocationServices.getFusedLocationProviderClient(context)

    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(timeoutMillis: Long): LocationSample? {
        requirePermission()
        return withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine { continuation ->
                val token = CancellationTokenSource()
                continuation.invokeOnCancellation { token.cancel() }

                client.getCurrentLocation(
                    Priority.PRIORITY_HIGH_ACCURACY,
                    token.token,
                ).addOnSuccessListener { location ->
                    if (continuation.isActive) {
                        continuation.resume(location?.toSample())
                    }
                }.addOnFailureListener {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun locationUpdates(intervalMillis: Long): Flow<LocationSample?> =
        callbackFlow {
            requirePermission()
            val request = LocationRequest.Builder(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                intervalMillis,
            )
                .setMinUpdateIntervalMillis(intervalMillis)
                .build()
            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let { trySend(it.toSample()) }
                }

                override fun onLocationAvailability(availability: LocationAvailability) {
                    if (!availability.isLocationAvailable) trySend(null)
                }
            }
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            awaitClose { client.removeLocationUpdates(callback) }
        }

    private fun requirePermission() {
        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Fine location permission is required.")
        }
    }

    private fun android.location.Location.toSample() = LocationSample(
        lat = latitude,
        lng = longitude,
        accuracyM = accuracy.toDouble(),
        isMock = GeofenceChecker.isMockLocation(this),
    )
}
