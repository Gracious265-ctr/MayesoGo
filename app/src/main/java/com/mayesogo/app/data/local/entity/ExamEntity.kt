package com.mayesogo.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A published exam cached on the phone.
 *
 * The exam package itself is a file in app-private storage. Room only keeps
 * its path, SHA-256 and versions, never the package bytes.
 */
@Entity(
    tableName = "exams",
    indices = [Index(value = ["startAt"])],
)
data class ExamEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val courseCode: String,
    val courseTitle: String,
    val startAt: Long,
    val endAt: Long,
    val durationMinutes: Int,
    val graceMinutes: Int,
    val instructions: String = "",
    val locationMode: String = LocationMode.GEOFENCE_QR,
    val venueLat: Double? = null,
    val venueLng: Double? = null,
    val radiusM: Int? = null,
    val wifiName: String = "",
    /** Absolute path of the verified package file, or null when not downloaded. */
    val packagePath: String? = null,
    val packageSha256: String? = null,
    /** Version of the package actually on disk. Zero means "not downloaded". */
    val packageVersion: Int = 0,
    /** Version currently advertised by the server, used to trigger re-downloads. */
    val serverPackageVersion: Int = 0,
    val downloadedAt: Long? = null,
    val lastFetchedAt: Long = 0,
) {
    val isDownloaded: Boolean
        get() = packagePath != null && packageVersion > 0
}

object LocationMode {
    const val NONE = "NONE"
    const val GEOFENCE = "GEOFENCE"
    const val GEOFENCE_QR = "GEOFENCE_QR"
}
