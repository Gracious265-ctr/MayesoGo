package com.mayesogo.app.data.exams

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken
import com.mayesogo.app.data.local.entity.QuestionEntity

/**
 * Converts decrypted package questions into Room rows and back.
 *
 * Room holds the question content so the exam screen can reopen after a
 * restart without the QR key. Only the client-visible package is stored; it
 * never contains `is_correct`.
 */
object StoredExamQuestions {
    private val gson = Gson()
    private val optionListType = object : TypeToken<List<StoredOption>>() {}.type

    fun toEntity(examId: Long, question: PackageQuestion): QuestionEntity =
        QuestionEntity(
            examId = examId,
            id = question.id,
            position = question.position,
            type = question.type.name,
            text = question.text,
            marks = question.marks.toPlainString(),
            optionsJson = gson.toJson(
                question.options.map { option ->
                    StoredOption(
                        id = option.id,
                        position = option.position,
                        text = option.text,
                    )
                }
            ),
        )

    fun toQuestion(entity: QuestionEntity): PackageQuestion =
        PackageQuestion(
            id = entity.id,
            position = entity.position,
            type = parseType(entity.type),
            text = entity.text,
            marks = entity.marks.toBigDecimalOrNull()
                ?: throw ExamPackageFormatException(
                    "A stored question has an invalid mark value."
                ),
            options = decodeOptions(entity.optionsJson),
        )

    private fun parseType(value: String): PackageQuestionType = try {
        PackageQuestionType.valueOf(value)
    } catch (error: IllegalArgumentException) {
        throw ExamPackageFormatException(
            "A stored question has an unknown question type.",
            error,
        )
    }

    private fun decodeOptions(json: String): List<PackageOption> {
        if (json.isBlank()) return emptyList()
        val stored = try {
            gson.fromJson<List<StoredOption>>(json, optionListType).orEmpty()
        } catch (error: JsonParseException) {
            throw ExamPackageFormatException(
                "A stored question has unreadable options.",
                error,
            )
        }
        return stored.map { option ->
            PackageOption(
                id = option.id,
                position = option.position,
                text = option.text,
            )
        }
    }

    private data class StoredOption(
        val id: Long = 0,
        val position: Int = 0,
        val text: String = "",
    )
}
