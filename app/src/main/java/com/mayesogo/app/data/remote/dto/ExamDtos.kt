package com.mayesogo.app.data.remote.dto

import com.google.gson.annotations.SerializedName

data class CourseDto(
    val code: String,
    val title: String,
)

data class CentreDto(
    val lat: Double,
    val lng: Double,
)

data class LocationDto(
    val mode: String,
    val centre: CentreDto? = null,
    @SerializedName("radius_m") val radiusM: Int? = null,
    @SerializedName("wifi_name") val wifiName: String = "",
)

data class ExamDto(
    val id: Long,
    val title: String,
    val course: CourseDto,
    @SerializedName("start_at") val startAt: String,
    @SerializedName("end_at") val endAt: String,
    @SerializedName("duration_minutes") val durationMinutes: Int,
    @SerializedName("grace_minutes") val graceMinutes: Int,
    @SerializedName("package_version") val packageVersion: Int,
    val instructions: String = "",
    val location: LocationDto,
)

data class StartLocationDto(
    val lat: Double,
    val lng: Double,
    @SerializedName("accuracy_m") val accuracyM: Double? = null,
    @SerializedName("is_mock") val isMock: Boolean = false,
)

data class AnswerUploadDto(
    @SerializedName("question_id") val questionId: Long,
    val selection: List<Long> = emptyList(),
    val text: String = "",
    @SerializedName("answered_at") val answeredAt: String? = null,
    val revision: Int = 0,
)

data class EventUploadDto(
    val seq: Long,
    val type: String,
    val at: String,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerializedName("accuracy_m") val accuracyM: Double? = null,
    @SerializedName("is_mock") val isMock: Boolean = false,
    @SerializedName("inside_area") val insideArea: Boolean? = null,
)

data class SessionUploadRequest(
    @SerializedName("exam_id") val examId: Long,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("app_version") val appVersion: String = "",
    @SerializedName("package_version") val packageVersion: Int,
    val seed: Long,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("submitted_at") val submittedAt: String? = null,
    val status: String,
    @SerializedName("start_location") val startLocation: StartLocationDto? = null,
    val answers: List<AnswerUploadDto> = emptyList(),
    val events: List<EventUploadDto> = emptyList(),
)

data class SessionUploadResponse(
    @SerializedName("session_id") val sessionId: String,
    val status: String,
    @SerializedName("session_status") val sessionStatus: String? = null,
    @SerializedName("server_time") val serverTime: String,
    val late: Boolean = false,
    @SerializedName("answers_received") val answersReceived: Int = 0,
    @SerializedName("events_received") val eventsReceived: Int = 0,
    @SerializedName("answers_total") val answersTotal: Int = 0,
    @SerializedName("events_total") val eventsTotal: Int = 0,
)

data class ResultExamDto(
    val id: Long,
    val title: String,
)

data class ResultDto(
    val id: Long,
    val exam: ResultExamDto,
    val course: CourseDto,
    val score: String,
    val total: String,
    @SerializedName("released_at") val releasedAt: String,
)
