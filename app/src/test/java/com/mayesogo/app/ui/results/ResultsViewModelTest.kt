package com.mayesogo.app.ui.results

import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.results.ResultsRefreshResult
import com.mayesogo.app.data.results.ResultsRepository
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResultsViewModelTest {
    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun releasedResultsAreShownFromTheCache() = runTest {
        val result = result(id = 1)

        val state = viewModelFor(
            results = listOf(result),
            refreshResult = ResultsRefreshResult.Success(1),
        ).uiState.value

        assertEquals(listOf(result), state.results)
        assertFalse(state.isInitialLoading)
        assertFalse(state.isOffline)
        assertEquals(null, state.error)
    }

    @Test
    fun noReleasedResultsLeavesAClearEmptyState() = runTest {
        val state = viewModelFor(
            results = emptyList(),
            refreshResult = ResultsRefreshResult.Success(0),
        ).uiState.value

        assertTrue(state.results.isEmpty())
        assertFalse(state.isInitialLoading)
        assertFalse(state.isOffline)
        assertEquals(null, state.error)
    }

    @Test
    fun anOfflineRefreshKeepsTheCachedResults() = runTest {
        val result = result(id = 1)

        val state = viewModelFor(
            results = listOf(result),
            refreshResult = ResultsRefreshResult.Offline,
        ).uiState.value

        assertEquals(listOf(result), state.results)
        assertTrue(state.isOffline)
        assertEquals(null, state.error)
    }

    @Test
    fun aFailedRefreshSurfacesTheMessage() = runTest {
        val state = viewModelFor(
            results = emptyList(),
            refreshResult = ResultsRefreshResult.Error(
                "Could not load results (HTTP 500)."
            ),
        ).uiState.value

        assertFalse(state.isOffline)
        assertEquals("Could not load results (HTTP 500).", state.error)
    }

    private fun TestScope.viewModelFor(
        results: List<ResultEntity>,
        refreshResult: ResultsRefreshResult,
    ): ResultsViewModel {
        val repository = FakeResultsRepository(results, refreshResult)
        val viewModel = ResultsViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()
        return viewModel
    }

    private fun result(id: Long) = ResultEntity(
        id = id,
        examId = 10 + id,
        examTitle = "Exam $id",
        courseCode = "CS$id",
        courseTitle = "Course $id",
        score = "18.00",
        total = "20.00",
        releasedAt = Instant.parse("2026-12-10T06:00:00Z").toEpochMilli(),
        fetchedAt = Instant.parse("2026-12-10T06:01:00Z").toEpochMilli(),
    )

    private class FakeResultsRepository(
        results: List<ResultEntity>,
        private val refreshResult: ResultsRefreshResult,
    ) : ResultsRepository {
        private val cached = MutableStateFlow(results)

        override fun observeResults(): Flow<List<ResultEntity>> = cached

        override suspend fun refresh(): ResultsRefreshResult = refreshResult
    }
}
