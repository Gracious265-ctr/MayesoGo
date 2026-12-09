package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.platform.location.LocationSample

/** One audit event produced by [LocationMonitor]. */
data class MonitoredLocationEvent(
    val type: String,
    val at: Long,
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracyM: Double? = null,
    val isMock: Boolean = false,
    val insideArea: Boolean? = null,
)

/**
 * Turns a stream of location readings into the audit events the server wants.
 *
 * The monitor is deliberately pure: the caller decides whether a reading is
 * inside the venue and passes the wall-clock time. It keeps a small amount of
 * state so the log is not spammed every 30 seconds:
 *
 * - `LOCATION_CHECK` at most once per [checkIntervalMillis].
 * - `LEFT_AREA` only after [outsideReadingsBeforeLeftArea] consecutive outside
 *   readings, so a single noisy fix near the boundary is ignored.
 * - `NO_FIX` once per outage, cleared as soon as a usable reading arrives.
 * - `MOCK_LOCATION` once per continuous run of mock readings.
 *
 * Location is advisory during the exam; the monitor never asks the caller to
 * block or end an attempt.
 */
class LocationMonitor(
    private val checkIntervalMillis: Long = FIVE_MINUTES_MILLIS,
    private val outsideReadingsBeforeLeftArea: Int = OUTSIDE_READINGS,
) {
    private var lastCheckAt: Long? = null
    private var outsideStreak = 0
    private var inNoFixOutage = false
    private var inMockRun = false

    fun onReading(
        sample: LocationSample?,
        insideArea: Boolean?,
        at: Long,
    ): List<MonitoredLocationEvent> {
        val events = mutableListOf<MonitoredLocationEvent>()
        val dueForCheck = lastCheckAt == null ||
            at - lastCheckAt!! >= checkIntervalMillis

        if (sample == null) {
            if (!inNoFixOutage) {
                events += MonitoredLocationEvent(
                    type = EventType.NO_FIX,
                    at = at,
                )
                inNoFixOutage = true
            }
            outsideStreak = 0
            inMockRun = false
            if (dueForCheck) {
                events += MonitoredLocationEvent(
                    type = EventType.LOCATION_CHECK,
                    at = at,
                )
                lastCheckAt = at
            }
            return events
        }

        inNoFixOutage = false

        if (sample.isMock) {
            if (!inMockRun) {
                events += MonitoredLocationEvent(
                    type = EventType.MOCK_LOCATION,
                    at = at,
                    lat = sample.lat,
                    lng = sample.lng,
                    accuracyM = sample.accuracyM,
                    isMock = true,
                    insideArea = insideArea,
                )
                inMockRun = true
            }
        } else {
            inMockRun = false
        }

        when (insideArea) {
            false -> {
                outsideStreak += 1
                if (outsideStreak == outsideReadingsBeforeLeftArea) {
                    events += MonitoredLocationEvent(
                        type = EventType.LEFT_AREA,
                        at = at,
                        lat = sample.lat,
                        lng = sample.lng,
                        accuracyM = sample.accuracyM,
                        isMock = sample.isMock,
                        insideArea = false,
                    )
                }
            }

            true -> outsideStreak = 0
            null -> Unit
        }

        if (dueForCheck) {
            events += MonitoredLocationEvent(
                type = EventType.LOCATION_CHECK,
                at = at,
                lat = sample.lat,
                lng = sample.lng,
                accuracyM = sample.accuracyM,
                isMock = sample.isMock,
                insideArea = insideArea,
            )
            lastCheckAt = at
        }

        return events
    }

    companion object {
        const val FIVE_MINUTES_MILLIS = 5L * 60L * 1_000L
        const val OUTSIDE_READINGS = 3
    }
}
