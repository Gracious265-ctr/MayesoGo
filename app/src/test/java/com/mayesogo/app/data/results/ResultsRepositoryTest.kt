package com.mayesogo.app.data.results

import com.google.gson.Gson
import com.mayesogo.app.data.local.dao.ResultDao
import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.remote.MayesoGoApi
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class ResultsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var resultDao: FakeResultDao
    private lateinit var repository: DefaultResultsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create(Gson()))
            .build()
            .create(MayesoGoApi::class.java)
        resultDao = FakeResultDao()
        repository = DefaultResultsRepository(api, resultDao)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aRefreshCachesExactlyTheReleasedResults() = runTest {
        resultDao.upsertAll(listOf(cachedResult(id = 99)))

        server.enqueue(
            jsonResponse(
                """
                [
                  {
                    "id": 1,
                    "exam": {"id": 10, "title": "Mid-term"},
                    "course": {"code": "CS101", "title": "Intro"},
                    "score": "18.00",
                    "total": "20.00",
                    "released_at": "2026-12-10T08:00:00+02:00"
                  }
                ]
                """.trimIndent()
            )
        )

        val outcome = repository.refresh()

        assertEquals(ResultsRefreshResult.Success(1), outcome)
        val stored = repository.observeResults().first().single()
        assertEquals(1L, stored.id)
        assertEquals(10L, stored.examId)
        assertEquals("Mid-term", stored.examTitle)
        assertEquals("CS101", stored.courseCode)
        assertEquals("Intro", stored.courseTitle)
        assertEquals("18.00", stored.score)
        assertEquals("20.00", stored.total)
        assertEquals(
            Instant.parse("2026-12-10T06:00:00Z").toEpochMilli(),
            stored.releasedAt,
        )
        assertTrue("The stale cached result is removed", stored.fetchedAt > 0)
    }

    @Test
    fun anEmptyResponseClearsTheCache() = runTest {
        resultDao.upsertAll(listOf(cachedResult(id = 99)))
        server.enqueue(jsonResponse("[]"))

        val outcome = repository.refresh()

        assertEquals(ResultsRefreshResult.Success(0), outcome)
        assertTrue(repository.observeResults().first().isEmpty())
    }

    @Test
    fun aServerErrorKeepsTheCachedResults() = runTest {
        val cached = cachedResult(id = 99)
        resultDao.upsertAll(listOf(cached))
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setBody("""{"detail": "boom"}""")
        )

        val outcome = repository.refresh()

        assertEquals(
            ResultsRefreshResult.Error("Could not load results (HTTP 500)."),
            outcome,
        )
        assertEquals(listOf(cached), repository.observeResults().first())
    }

    @Test
    fun noConnectionIsReportedAsOffline() = runTest {
        server.shutdown()

        val outcome = repository.refresh()

        assertEquals(ResultsRefreshResult.Offline, outcome)
    }

    private fun jsonResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun cachedResult(id: Long) = ResultEntity(
        id = id,
        examId = 90 + id,
        examTitle = "Cached $id",
        courseCode = "OLD$id",
        courseTitle = "Old course",
        score = "1.00",
        total = "2.00",
        releasedAt = 1_000,
        fetchedAt = 1_000,
    )

    private class FakeResultDao : ResultDao() {
        private val results = MutableStateFlow<List<ResultEntity>>(emptyList())

        override fun observeAll(): Flow<List<ResultEntity>> = results

        override suspend fun getAll(): List<ResultEntity> = results.value

        override suspend fun upsertAll(results: List<ResultEntity>) {
            val byId = this.results.value.associateBy { it.id }.toMutableMap()
            results.forEach { byId[it.id] = it }
            this.results.value = byId.values.sortedByDescending { it.releasedAt }
        }

        override suspend fun deleteMissing(keepIds: List<Long>) {
            results.value = results.value.filter { it.id in keepIds }
        }

        override suspend fun clear() {
            results.value = emptyList()
        }
    }
}
