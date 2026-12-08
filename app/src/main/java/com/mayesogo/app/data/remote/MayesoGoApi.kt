package com.mayesogo.app.data.remote

import com.mayesogo.app.data.remote.dto.ExamDto
import com.mayesogo.app.data.remote.dto.LoginRequest
import com.mayesogo.app.data.remote.dto.LoginResponse
import com.mayesogo.app.data.remote.dto.RefreshRequest
import com.mayesogo.app.data.remote.dto.RefreshResponse
import com.mayesogo.app.data.remote.dto.ResultDto
import com.mayesogo.app.data.remote.dto.SessionUploadRequest
import com.mayesogo.app.data.remote.dto.SessionUploadResponse
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Streaming

/** Retrofit binding for the endpoints in docs/implementation-plan.md section 5. */
interface MayesoGoApi {
    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @POST("api/auth/refresh")
    suspend fun refresh(@Body request: RefreshRequest): RefreshResponse

    @GET("api/exams/")
    suspend fun exams(): List<ExamDto>

    @Streaming
    @GET("api/exams/{id}/package/")
    suspend fun examPackage(@Path("id") examId: Long): Response<ResponseBody>

    @PUT("api/sessions/{id}/")
    suspend fun uploadSession(
        @Path("id") sessionId: String,
        @Body request: SessionUploadRequest,
    ): SessionUploadResponse

    @GET("api/results/")
    suspend fun results(): List<ResultDto>
}
