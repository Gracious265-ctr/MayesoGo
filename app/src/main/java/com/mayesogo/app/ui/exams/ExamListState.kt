package com.mayesogo.app.ui.exams

import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ExamUiStatus {
    UPCOMING,
    READY_TO_DOWNLOAD,
    DOWNLOADED,
    IN_PROGRESS,
    SUBMITTED,
    SYNCED,
    CLOSED,
}

data class ExamListItem(
    val exam: ExamEntity,
    val status: ExamUiStatus,
    /** Time until the start, or null once the exam has started. */
    val startsInMillis: Long?,
    /** Upload state of the newest submitted attempt, if there is one. */
    val sync: SessionSyncUi? = null,
)

/** Upload state of a submitted attempt, shown as a badge on the exam list. */
data class SessionSyncUi(
    val sessionId: String,
    val status: String,
    val error: String? = null,
)

/** Per-exam download state shown by the list. */
data class ExamDownloadUi(
    val inProgress: Boolean = false,
    val bytesRead: Long = 0,
    val totalBytes: Long? = null,
    val error: String? = null,
) {
    /** Progress from 0 to 1, or null when the server sent no content length. */
    val fraction: Float?
        get() = totalBytes
            ?.takeIf { it > 0 }
            ?.let { (bytesRead.toFloat() / it).coerceIn(0f, 1f) }
}

/**
 * Packages are offered from 24 hours before the exam. Before that the exam is
 * only "upcoming"; afterwards an undownloaded exam is "ready to download".
 */
const val READY_TO_DOWNLOAD_WINDOW_MILLIS = 24 * 60 * 60 * 1_000L

private val BLANTYRE = ZoneId.of("Africa/Blantyre")
private val START_TIME_FORMAT =
    DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK)

/**
 * Combine cached exams and local sessions into the rows the list shows.
 * A refresh only returns one row per exam, while sessions record attempts, so
 * the newest session for an exam decides its state.
 */
internal fun mapExamItems(
    exams: List<ExamEntity>,
    sessions: List<SessionEntity>,
    now: Long,
): List<ExamListItem> {
    val newestSession = sessions
        .groupBy { it.examId }
        .mapValues { (_, attempts) -> attempts.maxBy { it.startedAt } }

    return exams.map { exam ->
        val session = newestSession[exam.id]
        ExamListItem(
            exam = exam,
            status = statusOf(exam, session, now),
            startsInMillis = (exam.startAt - now).takeIf { it > 0 },
            sync = session?.syncState(),
        )
    }
}

private fun SessionEntity.syncState(): SessionSyncUi? {
    if (status != SessionStatus.SUBMITTED &&
        status != SessionStatus.AUTO_SUBMITTED
    ) {
        return null
    }
    return SessionSyncUi(
        sessionId = id,
        status = syncStatus,
        error = syncError,
    )
}

internal fun statusOf(
    exam: ExamEntity,
    session: SessionEntity?,
    now: Long,
): ExamUiStatus {
    if (session != null) {
        return when {
            session.status == SessionStatus.IN_PROGRESS -> ExamUiStatus.IN_PROGRESS
            session.syncStatus == SyncStatus.SYNCED -> ExamUiStatus.SYNCED
            else -> ExamUiStatus.SUBMITTED
        }
    }
    return when {
        now > exam.endAt -> ExamUiStatus.CLOSED
        exam.isDownloaded -> ExamUiStatus.DOWNLOADED
        now >= exam.startAt - READY_TO_DOWNLOAD_WINDOW_MILLIS ->
            ExamUiStatus.READY_TO_DOWNLOAD
        else -> ExamUiStatus.UPCOMING
    }
}

fun formatStartTime(epochMillis: Long, zone: ZoneId = BLANTYRE): String =
    Instant.ofEpochMilli(epochMillis).atZone(zone).format(START_TIME_FORMAT)

fun formatCountdown(remainingMillis: Long): String {
    val totalMinutes = remainingMillis.coerceAtLeast(0) / 60_000
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m"
        else -> "<1m"
    }
}

fun formatDuration(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours > 0 && rest > 0 -> "${hours}h ${rest}m"
        hours > 0 -> "${hours}h"
        else -> "${rest}m"
    }
}
