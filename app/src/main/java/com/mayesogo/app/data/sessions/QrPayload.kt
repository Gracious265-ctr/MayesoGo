package com.mayesogo.app.data.sessions

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import java.util.Base64

/** The invigilator's unlock code could not be used. */
class QrPayloadException(message: String) : Exception(message)

/**
 * The JSON payload of the invigilator QR:
 * `{"v":1,"exam_id":12,"package_version":3,"key_b64":"..."}`.
 *
 * [key] is a 32-byte array and must be zeroed by the caller after use. The
 * parser rejects anything that is not a version-1 payload with a 32-byte key.
 */
class QrPayload(
    val version: Int,
    val examId: Long,
    val packageVersion: Int,
    val key: ByteArray,
)

internal object QrPayloadParser {
    private val gson = Gson()

    fun parse(raw: String): QrPayload {
        val root = try {
            JsonParser.parseString(raw)
        } catch (error: JsonParseException) {
            throw QrPayloadException(NOT_A_CODE)
        }
        if (!root.isJsonObject) throw QrPayloadException(NOT_A_CODE)

        val dto = try {
            gson.fromJson(root, QrDto::class.java)
        } catch (error: JsonParseException) {
            throw QrPayloadException(NOT_A_CODE)
        } ?: throw QrPayloadException(NOT_A_CODE)

        if (dto.version != CODE_VERSION) {
            throw QrPayloadException(
                "This unlock code uses a newer format. Update the app."
            )
        }
        val exam = dto.examId
        if (exam == null || exam <= 0) {
            throw QrPayloadException(NOT_A_CODE)
        }
        val packageVersion = dto.packageVersion
        if (packageVersion == null || packageVersion <= 0) {
            throw QrPayloadException(NOT_A_CODE)
        }

        val encoded = dto.keyB64
        if (encoded.isNullOrBlank()) throw QrPayloadException(NOT_A_CODE)
        val key = try {
            Base64.getDecoder().decode(encoded)
        } catch (error: IllegalArgumentException) {
            throw QrPayloadException(NOT_A_CODE)
        }
        if (key.size != KEY_SIZE) {
            key.fill(0)
            throw QrPayloadException(NOT_A_CODE)
        }

        return QrPayload(
            version = dto.version,
            examId = exam,
            packageVersion = packageVersion,
            key = key,
        )
    }

    private data class QrDto(
        @SerializedName("v") val version: Int = 0,
        @SerializedName("exam_id") val examId: Long? = null,
        @SerializedName("package_version") val packageVersion: Int? = null,
        @SerializedName("key_b64") val keyB64: String? = null,
    )

    private const val CODE_VERSION = 1
    private const val KEY_SIZE = 32
    private const val NOT_A_CODE =
        "This is not a MayesoGo unlock code. Scan the code on the " +
            "invigilator's screen."
}
