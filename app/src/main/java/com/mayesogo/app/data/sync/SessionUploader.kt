package com.mayesogo.app.data.sync

import com.mayesogo.app.data.auth.TokenRefresher
import com.mayesogo.app.data.auth.TokenStore
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.data.remote.dto.SessionUploadRequest
import com.mayesogo.app.data.remote.dto.SessionUploadResponse
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The one network call the sync engine makes. */
fun interface SessionUploader {
    suspend fun upload(
        sessionId: String,
        request: SessionUploadRequest,
    ): SessionUploadResponse
}

/**
 * Uploads through the authenticated Retrofit API.
 *
 * The OkHttp authenticator already retries a 401 with a refreshed token. This
 * wrapper additionally refreshes before the first attempt when the access
 * token is missing, which is the common case after a long offline period that
 * spans a token rotation. A missing or unrefreshable session is reported as an
 * [IOException] so the worker retries rather than failing the upload forever.
 */
class ApiSessionUploader @Inject constructor(
    private val api: MayesoGoApi,
    private val tokenStore: TokenStore,
    private val tokenRefresher: TokenRefresher,
) : SessionUploader {
    override suspend fun upload(
        sessionId: String,
        request: SessionUploadRequest,
    ): SessionUploadResponse {
        val stored = tokenStore.session.value
            ?: throw IOException("Sign in again before this exam can upload.")
        if (stored.access.isBlank()) {
            val refreshed = withContext(Dispatchers.IO) {
                tokenRefresher.refreshAccessToken(staleAccessToken = null)
            }
            if (refreshed.isNullOrBlank()) {
                throw IOException("The sign-in session has expired.")
            }
        }
        return api.uploadSession(sessionId, request)
    }
}
