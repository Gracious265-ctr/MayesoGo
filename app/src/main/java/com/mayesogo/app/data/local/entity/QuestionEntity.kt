package com.mayesogo.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * A question from the downloaded exam package.
 *
 * Options are stored as a JSON array of `{id, text, position}` objects. The
 * package never contains `is_correct`; marking happens only on the server.
 */
@Entity(
    tableName = "questions",
    primaryKeys = ["examId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = ExamEntity::class,
            parentColumns = ["id"],
            childColumns = ["examId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["examId"])],
)
data class QuestionEntity(
    val examId: Long,
    val id: Long,
    val position: Int,
    val type: String,
    val text: String,
    /** Decimal marks as text, e.g. "2.00", to avoid floating-point drift. */
    val marks: String,
    val optionsJson: String = "[]",
)

object QuestionType {
    const val MCQ = "MCQ"
    const val TRUE_FALSE = "TRUE_FALSE"
    const val SHORT = "SHORT"
    const val ESSAY = "ESSAY"
}
