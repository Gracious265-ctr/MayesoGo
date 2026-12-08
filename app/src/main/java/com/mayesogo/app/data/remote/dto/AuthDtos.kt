package com.mayesogo.app.data.remote.dto

import com.google.gson.annotations.SerializedName

data class LoginRequest(
    @SerializedName("student_id") val studentId: String,
    val password: String,
)

data class UserDto(
    val id: Long,
    val username: String,
    @SerializedName("student_id") val studentId: String? = null,
    val role: String,
    @SerializedName("must_change_password") val mustChangePassword: Boolean = false,
)

data class LoginResponse(
    val access: String,
    val refresh: String,
    val user: UserDto,
)

data class RefreshRequest(
    val refresh: String,
)

data class RefreshResponse(
    val access: String,
    val refresh: String? = null,
)

data class ErrorResponse(
    val detail: String? = null,
)
