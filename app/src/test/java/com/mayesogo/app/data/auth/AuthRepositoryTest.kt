package com.mayesogo.app.data.auth

import com.google.gson.Gson
import com.mayesogo.app.data.remote.ApiClientFactory
import com.mayesogo.app.data.remote.MayesoGoApi
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuthRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var store: FakeTokenStore
    private lateinit var api: MayesoGoApi
    private lateinit var repository: AuthRepository

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        store = FakeTokenStore()
        val gson = Gson()
        val bareClient = OkHttpClient()
        val refresher = TokenRefresher(
            tokenStore = store,
            gson = gson,
            baseUrl = server.url("/"),
            client = bareClient,
        )
        api = ApiClientFactory.createApi(
            baseUrl = server.url("/").toString(),
            client = ApiClientFactory.authenticatedClient(
                bareClient = bareClient,
                tokenStore = store,
                tokenRefresher = refresher,
            ),
            gson = gson,
        )
        repository = AuthRepository(api, store, gson)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loginStoresTheSession() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "access": "access-1",
                      "refresh": "refresh-1",
                      "user": {
                        "id": 1,
                        "username": "student_DEMO001",
                        "student_id": "DEMO001",
                        "role": "STUDENT",
                        "must_change_password": false
                      }
                    }
                    """.trimIndent()
                )
        )

        val result = repository.login("DEMO001", "correct-password")

        assertTrue(result is LoginResult.Success)
        val stored = store.session.value
        assertEquals("access-1", stored?.access)
        assertEquals("refresh-1", stored?.refresh)
        assertEquals("DEMO001", stored?.studentId)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/login", request.path)
        assertTrue(request.body.readUtf8().contains("\"student_id\":\"DEMO001\""))
    }

    @Test
    fun wrongPasswordIsReportedAndClearsNothing() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"detail":"Invalid credentials."}""")
        )

        val result = repository.login("DEMO001", "wrong-password")

        assertEquals(LoginResult.InvalidCredentials, result)
        assertNull(store.session.value)

        // Login is not retried through the refresh authenticator.
        assertEquals(1, server.requestCount)
    }

    @Test
    fun expiredAccessTokenIsRefreshedAndTheRequestIsRetried() = runBlocking {
        store.saveSession(
            StoredSession(
                access = "expired-access",
                refresh = "refresh-1",
                userId = 1,
                username = "student_DEMO001",
                studentId = "DEMO001",
                role = "STUDENT",
            )
        )
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access":"fresh-access"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))

        val exams = api.exams()

        assertEquals(0, exams.size)
        assertEquals("fresh-access", store.session.value?.access)

        val first = server.takeRequest()
        assertEquals("/api/exams/", first.path)
        assertEquals("Bearer expired-access", first.getHeader("Authorization"))

        val refresh = server.takeRequest()
        assertEquals("/api/auth/refresh", refresh.path)
        assertTrue(refresh.body.readUtf8().contains("\"refresh\":\"refresh-1\""))

        val retried = server.takeRequest()
        assertEquals("/api/exams/", retried.path)
        assertEquals("Bearer fresh-access", retried.getHeader("Authorization"))
    }

    @Test
    fun explicitRefreshUpdatesTheStoredAccessToken() = runBlocking {
        store.saveSession(
            StoredSession(
                access = "expired-access",
                refresh = "refresh-1",
                userId = 1,
                username = "student_DEMO001",
                studentId = "DEMO001",
                role = "STUDENT",
            )
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access":"fresh-access"}"""))

        val refreshed = repository.refresh()

        assertTrue(refreshed)
        assertEquals("fresh-access", store.session.value?.access)
        assertEquals("refresh-1", store.session.value?.refresh)
        assertEquals("/api/auth/refresh", server.takeRequest().path)
    }
}
