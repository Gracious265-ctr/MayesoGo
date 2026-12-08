package com.mayesogo.app.data.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.mayesogo.app.data.remote.ApiClientFactory
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in end-to-end check against a running local Django server.
 *
 * Run with an ADB reverse tunnel and the demo credentials, for example:
 * `adb reverse tcp:8000 tcp:8000`
 * `./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.studentId=DEMO001 \
 *   -Pandroid.testInstrumentationRunnerArguments.password=...`
 *
 * Without the arguments the test is skipped, so normal CI runs need no server.
 */
@RunWith(AndroidJUnit4::class)
class AuthRepositoryDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val gson = Gson()
    private val arguments = InstrumentationRegistry.getArguments()
    private val studentId = arguments.getString("studentId")
    private val password = arguments.getString("password")

    @Test
    fun loginPersistsAcrossStoreInstancesAndLogoutClearsIt() = runBlocking {
        Assume.assumeTrue(
            "Pass studentId and password instrumentation arguments.",
            !studentId.isNullOrBlank() && !password.isNullOrBlank(),
        )

        val baseUrl = "http://127.0.0.1:8000/"
        val store = KeystoreTokenStore(context, gson)
        store.clear()
        try {
            val bareClient = ApiClientFactory.bareClient(enableLogging = false)
            val refresher = TokenRefresher(
                tokenStore = store,
                gson = gson,
                baseUrl = baseUrl.toHttpUrl(),
                client = bareClient,
            )
            val api = ApiClientFactory.createApi(
                baseUrl = baseUrl,
                client = ApiClientFactory.authenticatedClient(
                    bareClient = bareClient,
                    tokenStore = store,
                    tokenRefresher = refresher,
                ),
                gson = gson,
            )
            val repository = AuthRepository(api, store, gson)

            val result = repository.login(studentId!!, password!!)
            assertTrue("Login failed: $result", result is LoginResult.Success)
            assertEquals(studentId, store.session.value?.studentId)

            // A fresh store instance decrypts the persisted session, which is
            // what happens when the app process starts again.
            val reopened = KeystoreTokenStore(context, gson)
            assertEquals(store.session.value?.access, reopened.session.value?.access)
            assertEquals(store.session.value?.refresh, reopened.session.value?.refresh)

            repository.logout()
            assertNull(store.session.value)
            assertNull(KeystoreTokenStore(context, gson).session.value)
        } finally {
            store.clear()
        }
    }
}
