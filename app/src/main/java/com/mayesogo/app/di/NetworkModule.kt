package com.mayesogo.app.di

import android.content.Context
import com.google.gson.Gson
import com.mayesogo.app.BuildConfig
import com.mayesogo.app.data.auth.AuthRepository
import com.mayesogo.app.data.auth.KeystoreTokenStore
import com.mayesogo.app.data.auth.TokenRefresher
import com.mayesogo.app.data.auth.TokenStore
import com.mayesogo.app.data.remote.ApiClientFactory
import com.mayesogo.app.data.remote.MayesoGoApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideGson(): Gson = Gson()

    @Provides
    @Singleton
    fun provideTokenStore(
        @ApplicationContext context: Context,
        gson: Gson,
    ): TokenStore = KeystoreTokenStore(context, gson)

    @Provides
    @Singleton
    fun provideBareClient(): OkHttpClient =
        ApiClientFactory.bareClient(enableLogging = BuildConfig.DEBUG)

    @Provides
    @Singleton
    fun provideBaseUrl(): HttpUrl = BuildConfig.API_BASE_URL.toHttpUrl()

    @Provides
    @Singleton
    fun provideTokenRefresher(
        tokenStore: TokenStore,
        gson: Gson,
        baseUrl: HttpUrl,
        bareClient: OkHttpClient,
    ): TokenRefresher = TokenRefresher(
        tokenStore = tokenStore,
        gson = gson,
        baseUrl = baseUrl,
        client = bareClient,
    )

    @Provides
    @Singleton
    fun provideApi(
        tokenStore: TokenStore,
        tokenRefresher: TokenRefresher,
        bareClient: OkHttpClient,
        gson: Gson,
    ): MayesoGoApi = ApiClientFactory.createApi(
        baseUrl = BuildConfig.API_BASE_URL,
        client = ApiClientFactory.authenticatedClient(
            bareClient = bareClient,
            tokenStore = tokenStore,
            tokenRefresher = tokenRefresher,
        ),
        gson = gson,
    )

    @Provides
    @Singleton
    fun provideAuthRepository(
        api: MayesoGoApi,
        tokenStore: TokenStore,
        gson: Gson,
    ): AuthRepository = AuthRepository(api, tokenStore, gson)
}
