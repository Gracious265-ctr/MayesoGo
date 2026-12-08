package com.mayesogo.app.data.exams

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.mayesogo.app.data.local.entity.LocationMode
import java.math.BigDecimal
import java.time.format.DateTimeParseException

/** Format version written by the backend's package builder. */
const val EXAM_PACKAGE_FORMAT_VERSION = 1

/**
 * The decrypted contents of one exam package.
 *
 * The package has no `is_correct` field by construction; the parser rejects
 * any package that contains one, so a server regression cannot leak answers to
 * the phone.
 */
data class ExamPackage(
    val formatVersion: Int,
    val examId: Long,
    val title: String,
    val packageVersion: Int,
    val durationMinutes: Int,
    val graceMinutes: Int,
    val randomize: Boolean,
    val instructions: String,
    val startAt: Long,
    val endAt: Long,
    val location: ExamPackageLocation,
    val questions: List<PackageQuestion>,
)

data class ExamPackageLocation(
    val mode: String,
    val centre: PackageCentre?,
    val radiusM: Int?,
    val wifiName: String,
)

data class PackageCentre(
    val lat: Double,
    val lng: Double,
)

data class PackageQuestion(
    val id: Long,
    val position: Int,
    val type: PackageQuestionType,
    val text: String,
    val marks: BigDecimal,
    val options: List<PackageOption>,
)

enum class PackageQuestionType {
    MCQ,
    TRUE_FALSE,
    SHORT,
    ESSAY,
}

data class PackageOption(
    val id: Long,
    val position: Int,
    val text: String,
)

/** A package could not be read, decrypted or parsed. */
open class ExamPackageException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** The package was readable but did not follow the expected format. */
class ExamPackageFormatException(
    message: String,
    cause: Throwable? = null,
) : ExamPackageException(message, cause)

/**
 * Parses the JSON from a decrypted package.
 *
 * Fields are nullable in the wire DTO so a missing value becomes a clear
 * format error instead of a silent zero.
 */
internal object ExamPackageParser {
    private val gson = Gson()

    fun parse(json: String): ExamPackage {
        val root = try {
            JsonParser.parseString(json)
        } catch (error: JsonParseException) {
            throw ExamPackageFormatException("The package is not valid JSON.", error)
        }
        if (!root.isJsonObject) {
            throw ExamPackageFormatException("The package must contain a JSON object.")
        }
        rejectCorrectAnswers(root)

        val dto = try {
            gson.fromJson(root, PackageDto::class.java)
        } catch (error: JsonSyntaxException) {
            throw ExamPackageFormatException("The package has unexpected fields.", error)
        } ?: throw ExamPackageFormatException("The package is empty.")

        return dto.toDomain()
    }

    /**
     * Walk every object and reject an answer key. Checking keys, not values,
     * means a question that merely mentions the word is still allowed.
     */
    private fun rejectCorrectAnswers(element: JsonElement) {
        when (element) {
            is JsonObject -> for ((key, value) in element.entrySet()) {
                if (key == "is_correct") {
                    throw ExamPackageFormatException(
                        "The package contains answer data and was rejected."
                    )
                }
                rejectCorrectAnswers(value)
            }

            is JsonArray -> element.forEach(::rejectCorrectAnswers)
            else -> Unit
        }
    }

    private fun PackageDto.toDomain(): ExamPackage {
        val format = required(formatVersion, "format_version")
        if (format != EXAM_PACKAGE_FORMAT_VERSION) {
            throw ExamPackageFormatException(
                "This package format ($format) is not supported by this app."
            )
        }

        val exam = required(examId, "exam_id")
        if (exam <= 0) throw ExamPackageFormatException("The package has no exam id.")

        val version = required(packageVersion, "package_version")
        if (version <= 0) {
            throw ExamPackageFormatException("The package has no package version.")
        }

        val duration = required(durationMinutes, "duration_minutes")
        if (duration <= 0) {
            throw ExamPackageFormatException("The package has no duration.")
        }

        val start = parseTime(required(startAt, "start_at"))
        val end = parseTime(required(endAt, "end_at"))
        if (end <= start) {
            throw ExamPackageFormatException("The package ends before it starts.")
        }

        val packageLocation = required(location, "location").toDomain()
        val parsedQuestions = required(questions, "questions").map { question ->
            required(question, "questions[]").toDomain()
        }
        if (parsedQuestions.isEmpty()) {
            throw ExamPackageFormatException("The package contains no questions.")
        }

        return ExamPackage(
            formatVersion = format,
            examId = exam,
            title = title.orEmpty(),
            packageVersion = version,
            durationMinutes = duration,
            graceMinutes = required(graceMinutes, "grace_minutes"),
            randomize = required(randomize, "randomize"),
            instructions = instructions.orEmpty(),
            startAt = start,
            endAt = end,
            location = packageLocation,
            questions = parsedQuestions,
        )
    }

    private fun LocationDto.toDomain(): ExamPackageLocation {
        val modeValue = required(mode, "location.mode")
        if (modeValue !in LOCATION_MODES) {
            throw ExamPackageFormatException("The package has an unknown location mode.")
        }
        val centre = centre?.let {
            if (modeValue == LocationMode.NONE) null else it.toDomain()
        }
        if (modeValue != LocationMode.NONE && centre == null) {
            throw ExamPackageFormatException("The package has no exam location.")
        }
        val radius = radiusM
        if (radius != null && radius <= 0) {
            throw ExamPackageFormatException("The package has an invalid location radius.")
        }
        return ExamPackageLocation(
            mode = modeValue,
            centre = centre,
            radiusM = radius,
            wifiName = wifiName.orEmpty(),
        )
    }

    private fun CentreDto.toDomain(): PackageCentre {
        val latitude = required(lat, "location.centre.lat")
        val longitude = required(lng, "location.centre.lng")
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            throw ExamPackageFormatException("The package has an invalid exam location.")
        }
        return PackageCentre(lat = latitude, lng = longitude)
    }

    private fun QuestionDto.toDomain(): PackageQuestion {
        val idValue = required(id, "questions[].id")
        if (idValue <= 0) {
            throw ExamPackageFormatException("The package has a question without an id.")
        }
        val typeValue = when (qtype) {
            "MCQ" -> PackageQuestionType.MCQ
            "TF" -> PackageQuestionType.TRUE_FALSE
            "SHORT" -> PackageQuestionType.SHORT
            "ESSAY" -> PackageQuestionType.ESSAY
            else -> throw ExamPackageFormatException(
                "The package has an unknown question type."
            )
        }
        val marksValue = try {
            required(marks, "questions[].marks").toBigDecimal()
        } catch (error: NumberFormatException) {
            throw ExamPackageFormatException(
                "The package has an invalid mark value.",
                error,
            )
        }
        if (marksValue.signum() < 0) {
            throw ExamPackageFormatException("The package has a negative mark value.")
        }

        return PackageQuestion(
            id = idValue,
            position = position ?: 0,
            type = typeValue,
            text = text.orEmpty(),
            marks = marksValue,
            options = options.orEmpty().map { option ->
                required(option, "questions[].options[]").toDomain()
            },
        )
    }

    private fun OptionDto.toDomain(): PackageOption {
        val idValue = required(id, "questions[].options[].id")
        if (idValue <= 0) {
            throw ExamPackageFormatException("The package has an option without an id.")
        }
        return PackageOption(
            id = idValue,
            position = position ?: 0,
            text = text.orEmpty(),
        )
    }

    private fun parseTime(value: String): Long = try {
        parseServerDateTime(value)
    } catch (error: DateTimeParseException) {
        throw ExamPackageFormatException("The package has an invalid exam time.", error)
    }

    private fun <T : Any> required(value: T?, field: String): T =
        value ?: throw ExamPackageFormatException("The package is missing $field.")

    private val LOCATION_MODES = setOf(
        LocationMode.NONE,
        LocationMode.GEOFENCE,
        LocationMode.GEOFENCE_QR,
    )

    private data class PackageDto(
        @SerializedName("format_version") val formatVersion: Int? = null,
        @SerializedName("exam_id") val examId: Long? = null,
        @SerializedName("title") val title: String? = null,
        @SerializedName("package_version") val packageVersion: Int? = null,
        @SerializedName("duration_minutes") val durationMinutes: Int? = null,
        @SerializedName("grace_minutes") val graceMinutes: Int? = null,
        @SerializedName("randomize") val randomize: Boolean? = null,
        @SerializedName("instructions") val instructions: String? = null,
        @SerializedName("start_at") val startAt: String? = null,
        @SerializedName("end_at") val endAt: String? = null,
        @SerializedName("location") val location: LocationDto? = null,
        @SerializedName("questions") val questions: List<QuestionDto?>? = null,
    )

    private data class LocationDto(
        @SerializedName("mode") val mode: String? = null,
        @SerializedName("centre") val centre: CentreDto? = null,
        @SerializedName("radius_m") val radiusM: Int? = null,
        @SerializedName("wifi_name") val wifiName: String? = null,
    )

    private data class CentreDto(
        @SerializedName("lat") val lat: Double? = null,
        @SerializedName("lng") val lng: Double? = null,
    )

    private data class QuestionDto(
        @SerializedName("id") val id: Long? = null,
        @SerializedName("position") val position: Int? = null,
        @SerializedName("qtype") val qtype: String? = null,
        @SerializedName("text") val text: String? = null,
        @SerializedName("marks") val marks: String? = null,
        @SerializedName("options") val options: List<OptionDto?>? = null,
    )

    private data class OptionDto(
        @SerializedName("id") val id: Long? = null,
        @SerializedName("position") val position: Int? = null,
        @SerializedName("text") val text: String? = null,
    )
}
