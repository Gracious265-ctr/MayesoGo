package com.mayesogo.app.data.auth

import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Retries a request once with a refreshed access token after a 401.
 *
 * Requests without an Authorization header (login) are never refreshed, and the
 * refresh call itself is skipped to avoid a loop.
 */
class AuthAuthenticator(
    private val tokenStore: TokenStore,
    private val tokenRefresher: TokenRefresher,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null

        val request = response.request
        if (isAuthRequest(request)) return null

        val sentToken = request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            .orEmpty()
        if (sentToken.isBlank()) return null

        val current = tokenStore.session.value?.access
        val token = if (!current.isNullOrBlank() && current != sentToken) {
            current
        } else {
            tokenRefresher.refreshAccessToken(sentToken)
        }
        if (token.isNullOrBlank()) return null

        return request.newBuilder()
            .header("Authorization", "Bearer $token")
            .build()
    }

    private fun isAuthRequest(request: Request): Boolean {
        val path = request.url.encodedPath
        return path.endsWith("/auth/login") || path.endsWith("/auth/refresh")
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
