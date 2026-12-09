package com.mayesogo.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One exam attempt. The UUID is generated on the phone so uploads are idempotent.
 *
 * [startedAt] is wall-clock time (UTC millis). [elapsedRealtimeAnchor] and
 * [bootCount] let the timer survive clock changes while the phone stays booted.
 * [deadlineAt] is the wall-clock fallback used after a reboot.
 */
@Entity(
    tableName = "sessions",
    foreignKeys = [
        ForeignKey(
            entity = ExamEntity::class,
            parentColumns = ["id"],
            childColumns = ["examId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["examId"]),
        Index(value = ["status", "syncStatus"]),
    ],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val examId: Long,
    val deviceId: String,
    val seed: Long,
    /** Whether this attempt shuffles questions and options with [seed]. */
    @ColumnInfo(defaultValue = "1")
    val randomize: Boolean = true,
    val appVersion: String = "",
    val packageVersion: Int,
    val startedAt: Long,
    val submittedAt: Long? = null,
    val deadlineAt: Long,
    val elapsedRealtimeAnchor: Long,
    val bootCount: Int,
    val extraMinutes: Int = 0,
    val status: String = SessionStatus.IN_PROGRESS,
    val syncStatus: String = SyncStatus.PENDING,
    val syncError: String? = null,
    /** Last question the student was looking at, for an exact restore. */
    val currentQuestionId: Long? = null,
    val startLat: Double? = null,
    val startLng: Double? = null,
    val startAccuracyM: Double? = null,
    val startIsMock: Boolean = false,
    val late: Boolean = false,
    val timeAnomaly: Boolean = false,
    val syncedAt: Long? = null,
)

object SessionStatus {
    const val IN_PROGRESS = "IN_PROGRESS"
    const val SUBMITTED = "SUBMITTED"
    const val AUTO_SUBMITTED = "AUTO_SUBMITTED"
}

object SyncStatus {
    const val PENDING = "PENDING"
    const val SYNCED = "SYNCED"
    const val FAILED = "FAILED"
}
