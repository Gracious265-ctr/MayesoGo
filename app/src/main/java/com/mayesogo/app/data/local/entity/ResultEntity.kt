package com.mayesogo.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A released result cached on the phone.
 *
 * The server only returns results after the lecturer releases them, so an
 * empty table means "nothing released yet" rather than "not marked".
 */
@Entity(
    tableName = "results",
    indices = [
        Index(value = ["examId"]),
        Index(value = ["releasedAt"]),
    ],
)
data class ResultEntity(
    @PrimaryKey val id: Long,
    val examId: Long,
    val examTitle: String,
    val courseCode: String,
    val courseTitle: String,
    /** Server decimal, kept as text so no precision is lost. */
    val score: String,
    val total: String,
    val releasedAt: Long,
    val fetchedAt: Long,
)
