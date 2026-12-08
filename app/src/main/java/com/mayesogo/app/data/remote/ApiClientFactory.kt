package com.mayesogo.app.data.remote

import com.google.gson.Gson
import com.mayesogo.app.data.auth.AuthAuthenticator
import com.mayesogo.app.data.auth.AuthHeaderInterceptor
import com.mayesogo.app.data.auth.TokenRefresher
import com.mayesogo.app.data.auth.TokenStore
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Builds the OkHttp/Retrofit stack for the app and for JVM tests. */
object ApiClientFactory {
    fun bareClient(enableLogging: Boolean): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .apply {
                if (enableLogging) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            level = HttpLoggingInterceptor.Level.BASIC
                        }
                    )
                }
            }
            .build()

    fun authenticatedClient(
        bareClient: OkHttpClient,
        tokenStore: TokenStore,
        tokenRefresher: TokenRefresher,
    ): OkHttpClient =
        bareClient.newBuilder()
            .addInterceptor(AuthHeaderInterceptor(tokenStore))
            .authenticator(AuthAuthenticator(tokenStore, tokenRefresher))
            .build()

    fun createApi(
        baseUrl: String,
        client: OkHttpClient,
        gson: Gson,
    ): MayesoGoApi {
        require(baseUrl.endsWith("/")) { "The API base URL must end with a slash." }
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(MayesoGoApi::class.java)
    }
}
