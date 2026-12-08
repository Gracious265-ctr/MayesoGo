package com.mayesogo.app.data.auth

import okhttp3.Interceptor
import okhttp3.Response

/** Adds the current access token to every request once the student is signed in. */
class AuthHeaderInterceptor(
    private val tokenStore: TokenStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val access = tokenStore.session.value?.access
        val request = if (access.isNullOrBlank()) {
            chain.request()
        } else {
            chain.request().newBuilder()
                .header("Authorization", "Bearer $access")
                .build()
        }
        return chain.proceed(request)
    }
}
