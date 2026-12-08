package com.mayesogo.app.data.auth

import com.google.gson.Gson
import com.mayesogo.app.data.remote.dto.RefreshRequest
import com.mayesogo.app.data.remote.dto.RefreshResponse
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Exchanges the stored refresh token for a new access token.
 *
 * Uses an unauthenticated client so a 401 from the refresh endpoint cannot
 * recurse into the OkHttp Authenticator.
 */
class TokenRefresher(
    private val tokenStore: TokenStore,
    private val gson: Gson,
    baseUrl: HttpUrl,
    private val client: OkHttpClient = OkHttpClient(),
) {
    private val refreshUrl: HttpUrl = baseUrl.newBuilder()
        .addPathSegments("api/auth/refresh")
        .build()

    @Synchronized
    fun refreshAccessToken(staleAccessToken: String?): String? {
        val stored = tokenStore.session.value ?: return null

        // Another thread may have refreshed while this request was waiting.
        if (!staleAccessToken.isNullOrBlank() && stored.access != staleAccessToken) {
            return stored.access
        }

        if (stored.refresh.isBlank()) {
            tokenStore.clear()
            return null
        }

        val request = Request.Builder()
            .url(refreshUrl)
            .post(
                gson.toJson(RefreshRequest(stored.refresh))
                    .toRequestBody(JSON_MEDIA_TYPE)
            )
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 401 || response.code == 403) {
                        tokenStore.clear()
                    }
                    return null
                }

                val parsed = runCatching {
                    gson.fromJson(
                        response.body?.string().orEmpty(),
                        RefreshResponse::class.java,
                    )
                }.getOrNull()
                val access = parsed?.access?.takeIf { it.isNotBlank() }
                if (access == null) {
                    tokenStore.clear()
                    return null
                }

                tokenStore.saveSession(
                    stored.copy(
                        access = access,
                        refresh = parsed.refresh ?: stored.refresh,
                    )
                )
                access
            }
        } catch (io: IOException) {
            // Keep the session so the refresh can be retried when back online.
            null
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
