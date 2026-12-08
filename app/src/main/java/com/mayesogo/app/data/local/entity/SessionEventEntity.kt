package com.mayesogo.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * An audit event recorded during an exam.
 *
 * [seq] is a per-session client counter. The composite primary key mirrors the
 * server's UNIQUE(session, seq), so a retried upload cannot duplicate events.
 */
@Entity(
    tableName = "session_events",
    primaryKeys = ["sessionId", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId"])],
)
data class SessionEventEntity(
    val sessionId: String,
    val seq: Long,
    val type: String,
    val at: Long,
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracyM: Double? = null,
    val isMock: Boolean = false,
    val insideArea: Boolean? = null,
)

object EventType {
    const val LOCATION_CHECK = "LOCATION_CHECK"
    const val QR_SCANNED = "QR_SCANNED"
    const val APP_BACKGROUND = "APP_BACKGROUND"
    const val APP_FOREGROUND = "APP_FOREGROUND"
    const val LEFT_AREA = "LEFT_AREA"
    const val MOCK_LOCATION = "MOCK_LOCATION"
    const val NO_FIX = "NO_FIX"
    const val LOCATION_OVERRIDE = "LOCATION_OVERRIDE"
    const val CLOCK_ANOMALY = "CLOCK_ANOMALY"
}
