package com.mayesogo.app.data.auth

import com.google.gson.Gson
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.data.remote.dto.ErrorResponse
import com.mayesogo.app.data.remote.dto.LoginRequest
import com.mayesogo.app.data.remote.dto.RefreshRequest
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import retrofit2.HttpException

sealed interface LoginResult {
    data class Success(val session: StoredSession) : LoginResult

    data object InvalidCredentials : LoginResult

    data object Offline : LoginResult

    data class Error(val message: String) : LoginResult
}

/** Login, token refresh and logout. Tokens are persisted through [TokenStore]. */
class AuthRepository(
    private val api: MayesoGoApi,
    private val tokenStore: TokenStore,
    private val gson: Gson = Gson(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val session: StateFlow<StoredSession?> = tokenStore.session

    suspend fun login(studentId: String, password: String): LoginResult = try {
        val response = api.login(LoginRequest(studentId = studentId, password = password))
        val stored = StoredSession(
            access = response.access,
            refresh = response.refresh,
            userId = response.user.id,
            username = response.user.username,
            studentId = response.user.studentId,
            role = response.user.role,
            mustChangePassword = response.user.mustChangePassword,
        )
        // Keystore encryption and the prefs commit stay off the main thread.
        withContext(ioDispatcher) { tokenStore.saveSession(stored) }
        LoginResult.Success(stored)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: HttpException) {
        if (error.code() == 401) {
            LoginResult.InvalidCredentials
        } else {
            LoginResult.Error(detailOf(error))
        }
    } catch (error: IOException) {
        LoginResult.Offline
    } catch (error: RuntimeException) {
        LoginResult.Error("Unexpected response from the server.")
    }

    /** Refreshes explicitly; the OkHttp Authenticator does this automatically. */
    suspend fun refresh(): Boolean {
        val stored = tokenStore.session.value ?: return false
        return try {
            val response = api.refresh(RefreshRequest(refresh = stored.refresh))
            val access = response.access.takeIf { it.isNotBlank() } ?: return false
            withContext(ioDispatcher) {
                tokenStore.saveSession(
                    stored.copy(
                        access = access,
                        refresh = response.refresh ?: stored.refresh,
                    )
                )
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: HttpException) {
            if (error.code() == 401 || error.code() == 403) {
                tokenStore.clear()
            }
            false
        } catch (error: IOException) {
            false
        }
    }

    fun logout() {
        tokenStore.clear()
    }

    private fun detailOf(error: HttpException): String {
        val body = error.response()?.errorBody()?.string().orEmpty()
        val detail = runCatching {
            gson.fromJson(body, ErrorResponse::class.java)?.detail
        }.getOrNull()
        return detail?.takeIf { it.isNotBlank() }
            ?: "Sign in failed (HTTP ${error.code()})."
    }
}
