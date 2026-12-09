package com.mayesogo.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * One answer for one question in one session.
 *
 * [selection] is a JSON array of option ids (for example `"[21,24]"`); [text]
 * holds SHORT and ESSAY answers. [revision] increments on every answer change
 * so the server can keep the newest version when uploads overlap. [flagged] is
 * local only: it powers the palette's review marker and is never uploaded.
 */
@Entity(
    tableName = "answers",
    primaryKeys = ["sessionId", "questionId"],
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
data class AnswerEntity(
    val sessionId: String,
    val questionId: Long,
    val selection: String = "[]",
    val text: String = "",
    val answeredAt: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val flagged: Boolean = false,
)
