package com.mayesogo.app.data.sync

import com.google.gson.Gson
import com.mayesogo.app.data.auth.FakeTokenStore
import com.mayesogo.app.data.auth.StoredSession
import com.mayesogo.app.data.auth.TokenRefresher
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.data.remote.dto.SessionUploadRequest
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class ApiSessionUploaderTest {
    private lateinit var server: MockWebServer
    private lateinit var tokenStore: FakeTokenStore
    private lateinit var uploader: ApiSessionUploader

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val gson = Gson()
        tokenStore = FakeTokenStore().apply {
            saveSession(
                StoredSession(
                    access = "",
                    refresh = "refresh-1",
                    userId = 1,
                    username = "DEMO001",
                    studentId = "DEMO001",
                    role = "STUDENT",
                )
            )
        }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(MayesoGoApi::class.java)
        uploader = ApiSessionUploader(
            api = api,
            tokenStore = tokenStore,
            tokenRefresher = TokenRefresher(
                tokenStore = tokenStore,
                gson = gson,
                baseUrl = server.url("/"),
            ),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aMissingAccessTokenIsRefreshedBeforeTheUpload() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("{\"access\":\"access-2\",\"refresh\":\"refresh-2\"}")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "session_id": "session-1",
                      "status": "RECEIVED",
                      "server_time": "2026-12-10T06:00:00Z",
                      "answers_received": 0,
                      "events_received": 0
                    }
                    """.trimIndent()
                )
        )

        val response = uploader.upload(
            sessionId = "session-1",
            request = SessionUploadRequest(
                examId = 1,
                deviceId = "device-1",
                packageVersion = 1,
                seed = 42,
                startedAt = "2026-12-10T05:00:00Z",
                submittedAt = "2026-12-10T06:00:00Z",
                status = "SUBMITTED",
            ),
        )

        assertEquals("RECEIVED", response.status)
        assertEquals("/api/auth/refresh", server.takeRequest().path)
        assertEquals("/api/sessions/session-1/", server.takeRequest().path)
        assertEquals("access-2", tokenStore.session.value!!.access)
        assertEquals("refresh-2", tokenStore.session.value!!.refresh)
    }
}
