package com.mayesogo.app.data.auth

/** The signed-in student, as persisted on the device. */
data class StoredSession(
    val access: String,
    val refresh: String,
    val userId: Long,
    val username: String,
    val studentId: String?,
    val role: String,
    val mustChangePassword: Boolean = false,
)
