package com.mayesogo.app.data.exams

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.mayesogo.app.data.auth.AuthRepository
import com.mayesogo.app.data.auth.KeystoreTokenStore
import com.mayesogo.app.data.auth.LoginResult
import com.mayesogo.app.data.auth.TokenRefresher
import com.mayesogo.app.data.local.MayesoGoDatabase
import com.mayesogo.app.data.remote.ApiClientFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in end-to-end check of the exam list against a live local server.
 *
 * Run with the demo credentials after starting Django and tunnelling the port:
 * `adb reverse tcp:8000 tcp:8000`
 * `./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.studentId=DEMO001 \
 *   -Pandroid.testInstrumentationRunnerArguments.password=...`
 *
 * Without the arguments the test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class ExamListDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val gson = Gson()
    private val arguments = InstrumentationRegistry.getArguments()
    private val studentId = arguments.getString("studentId")
    private val password = arguments.getString("password")

    @Test
    fun examListIsCachedAndSurvivesARestartWithoutNetwork() = runBlocking {
        Assume.assumeTrue(
            "Pass studentId and password instrumentation arguments.",
            !studentId.isNullOrBlank() && !password.isNullOrBlank(),
        )

        val baseUrl = "http://127.0.0.1:8000/"
        val databaseName = "exam-list-device-test.db"
        context.deleteDatabase(databaseName)

        val store = KeystoreTokenStore(context, gson)
        store.clear()

        var database = Room.databaseBuilder(
            context,
            MayesoGoDatabase::class.java,
            databaseName,
        ).build()

        try {
            val bareClient = ApiClientFactory.bareClient(enableLogging = false)
            val api = ApiClientFactory.createApi(
                baseUrl = baseUrl,
                client = ApiClientFactory.authenticatedClient(
                    bareClient = bareClient,
                    tokenStore = store,
                    tokenRefresher = TokenRefresher(
                        tokenStore = store,
                        gson = gson,
                        baseUrl = baseUrl.toHttpUrl(),
                        client = bareClient,
                    ),
                ),
                gson = gson,
            )
            val auth = AuthRepository(api, store, gson)
            val login = auth.login(studentId!!, password!!)
            assertTrue("Login failed: $login", login is LoginResult.Success)

            val repository = DefaultExamRepository(
                api = api,
                examDao = database.examDao(),
                sessionDao = database.sessionDao(),
            )
            val refresh = repository.refresh()
            assertTrue("Refresh failed: $refresh", refresh is ExamRefreshResult.Success)
            assertTrue(
                "The demo account should have at least one published exam.",
                (refresh as ExamRefreshResult.Success).count > 0,
            )

            val cached = repository.observeExams().first()
            assertTrue("No exams were cached in Room.", cached.isNotEmpty())
            val cachedIds = cached.map { it.id }

            // Simulate an app restart: close and reopen the same database file,
            // then read the list without calling the network at all.
            database.close()
            database = Room.databaseBuilder(
                context,
                MayesoGoDatabase::class.java,
                databaseName,
            ).build()
            val offline = database.examDao().observeAll().first()

            assertEquals(cachedIds, offline.map { it.id })
            assertTrue(
                "Cached exam metadata is missing after the restart.",
                offline.all { it.startAt > 0 && it.courseCode.isNotBlank() },
            )

            auth.logout()
        } finally {
            database.close()
            store.clear()
            context.deleteDatabase(databaseName)
        }
    }
}
