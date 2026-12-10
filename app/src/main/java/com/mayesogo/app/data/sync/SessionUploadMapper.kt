package com.mayesogo.app.data.sync

import com.mayesogo.app.data.local.SelectionCodec
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.remote.dto.AnswerUploadDto
import com.mayesogo.app.data.remote.dto.EventUploadDto
import com.mayesogo.app.data.remote.dto.SessionUploadRequest
import com.mayesogo.app.data.remote.dto.StartLocationDto
import java.time.Instant

/**
 * Builds the section 5 upload body from Room rows. Times are UTC ISO-8601; the
 * server accepts the phone's session UUID and applies the highest answer
 * revision, so a retried upload is safe.
 */
object SessionUploadMapper {
    fun toRequest(
        session: SessionEntity,
        answers: List<AnswerEntity>,
        events: List<SessionEventEntity>,
    ): SessionUploadRequest {
        val startLat = session.startLat
        val startLng = session.startLng
        return SessionUploadRequest(
            examId = session.examId,
            deviceId = session.deviceId,
            appVersion = session.appVersion,
            packageVersion = session.packageVersion,
            seed = session.seed,
            startedAt = iso(session.startedAt),
            submittedAt = session.submittedAt?.let(::iso),
            status = session.status,
            startLocation = if (startLat != null && startLng != null) {
                StartLocationDto(
                    lat = startLat,
                    lng = startLng,
                    accuracyM = session.startAccuracyM,
                    isMock = session.startIsMock,
                )
            } else {
                null
            },
            answers = answers
                .filterNot { answer ->
                    // A flag on an untouched question creates a placeholder
                    // row. It must not reach the server as an empty attempt,
                    // or a written question would look like it needs marking.
                    answer.answeredAt == null &&
                        answer.text.isBlank() &&
                        SelectionCodec.decode(answer.selection).isEmpty()
                }
                .map { answer ->
                    AnswerUploadDto(
                        questionId = answer.questionId,
                        selection = SelectionCodec.decode(answer.selection),
                        text = answer.text,
                        answeredAt = answer.answeredAt?.let(::iso),
                        revision = answer.revision,
                    )
                },
            events = events.map { event ->
                EventUploadDto(
                    seq = event.seq,
                    type = event.type,
                    at = iso(event.at),
                    lat = event.lat,
                    lng = event.lng,
                    accuracyM = event.accuracyM,
                    isMock = event.isMock,
                    insideArea = event.insideArea,
                )
            },
        )
    }

    private fun iso(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).toString()
}
