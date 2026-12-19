package com.mayesogo.app.ui.exam

import androidx.lifecycle.SavedStateHandle
import com.mayesogo.app.data.exams.PackageOption
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import com.mayesogo.app.data.local.SelectionCodec
import com.mayesogo.app.data.local.entity.AnswerEntity
import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.LocationMode
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.sessions.ExamReceipt
import com.mayesogo.app.data.sessions.ExamSessionRepository
import com.mayesogo.app.data.sessions.ExamSessionSnapshot
import com.mayesogo.app.data.sessions.MonitoredLocationEvent
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sessions.TimerWarning
import com.mayesogo.app.platform.device.SessionClock
import com.mayesogo.app.platform.location.GeofenceChecker
import com.mayesogo.app.platform.location.LocationSample
import com.mayesogo.app.platform.location.LocationSource
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.TimerTicker
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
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
class ExamSessionViewModelTest {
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
    fun theScreenIsRebuiltExactlyAfterRecreation() = runTest {
        val repository = repository()
        val first = viewModel(repository)
        advanceUntilIdle()

        first.selectOption(questionId = 1, optionId = 101)
        first.updateText(questionId = 2, text = "Diffusion moves particles.")
        first.toggleFlag(questionId = 1)
        first.goTo(2)
        advanceUntilIdle()

        val recreated = viewModel(repository)
        advanceUntilIdle()

        val state = recreated.uiState.value
        assertEquals(2, state.currentIndex)
        val firstQuestion = state.questions.first { it.question.id == 1L }
        assertTrue(firstQuestion.selectedOptionIds.contains(101))
        assertTrue(firstQuestion.flagged)
        val secondQuestion = state.questions.first { it.question.id == 2L }
        assertEquals("Diffusion moves particles.", secondQuestion.text)
        assertEquals(1, state.flaggedCount)
        assertEquals(2, state.answeredCount)
    }

    @Test
    fun processDeathMidExamRestoresSavedAnswersFlagsPositionAndTimer() = runTest {
        val repository = repository()
        val beforeDeath = viewModel(repository)
        advanceUntilIdle()

        beforeDeath.selectOption(questionId = 1, optionId = 102)
        beforeDeath.updateText(questionId = 2, text = "Diffusion moves particles.")
        beforeDeath.toggleFlag(questionId = 2)
        beforeDeath.goTo(2)
        advanceUntilIdle()
        val remainingBeforeDeath = beforeDeath.uiState.value.remainingMillis

        // A new ViewModel with a fresh SavedStateHandle simulates process death:
        // only the persisted repository state survives.
        val afterRestart = viewModel(repository)
        advanceUntilIdle()

        val state = afterRestart.uiState.value
        assertEquals(2, state.currentIndex)
        val first = state.questions.first { it.question.id == 1L }
        assertTrue(first.selectedOptionIds.contains(102))
        val second = state.questions.first { it.question.id == 2L }
        assertEquals("Diffusion moves particles.", second.text)
        assertTrue(second.flagged)
        assertEquals(2, state.answeredCount)
        assertEquals(1, state.flaggedCount)
        assertEquals(remainingBeforeDeath, state.remainingMillis)
    }

    @Test
    fun everyAnswerChangeIncrementsTheRevisionAndStampsTheTime() = runTest {
        val repository = repository()
        val viewModel = viewModel(repository)
        advanceUntilIdle()

        viewModel.selectOption(questionId = 1, optionId = 101)
        advanceUntilIdle()
        val first = repository.answers.getValue(1)
        assertEquals(0, first.revision)
        assertEquals(NOW, first.answeredAt)

        viewModel.selectOption(questionId = 1, optionId = 102)
        advanceUntilIdle()
        val second = repository.answers.getValue(1)
        assertEquals(1, second.revision)
        assertEquals(setOf(101L, 102L), SelectionCodec.decode(second.selection).toSet())
        assertEquals(NOW, second.answeredAt)

        viewModel.updateText(questionId = 2, text = "A")
        advanceUntilIdle()
        assertEquals(0, repository.answers.getValue(2).revision)
        viewModel.updateText(questionId = 2, text = "AB")
        advanceUntilIdle()
        assertEquals(1, repository.answers.getValue(2).revision)
        assertEquals("AB", repository.answers.getValue(2).text)
    }

    @Test
    fun flaggingAnUntouchedQuestionSurvivesRecreationWithoutAnsweringIt() = runTest {
        val repository = repository()
        val first = viewModel(repository)
        advanceUntilIdle()

        first.toggleFlag(questionId = 2)
        advanceUntilIdle()
        val flagged = repository.answers.getValue(2)
        assertTrue(flagged.flagged)
        assertEquals("", flagged.text)
        assertEquals("[]", flagged.selection)

        val recreated = viewModel(repository)
        advanceUntilIdle()

        val state = recreated.uiState.value
        val secondQuestion = state.questions.first { it.question.id == 2L }
        assertTrue(secondQuestion.flagged)
        assertFalse(secondQuestion.answered)
        assertEquals(1, state.flaggedCount)
    }

    @Test
    fun trueFalseSelectionReplacesThePreviousChoice() = runTest {
        val repository = repository()
        val viewModel = viewModel(repository)
        advanceUntilIdle()

        viewModel.selectOption(questionId = 3, optionId = 301)
        viewModel.selectOption(questionId = 3, optionId = 302)
        advanceUntilIdle()

        val answer = repository.answers.getValue(3)
        assertEquals(listOf(302L), SelectionCodec.decode(answer.selection))
    }

    @Test
    fun theCountdownUsesTheMonotonicAnchorAndWarnsInTheFinalMinute() = runTest {
        val repository = repository()
        val clock = FakeSessionClock(
            elapsedRealtime = 1L + (3_600_000L - 30_000L),
            bootCount = 1,
        )
        val viewModel = viewModel(repository, clock)
        advanceUntilIdle()

        viewModel.onTimerTick()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(30_000L, state.remainingMillis)
        assertEquals(TimerWarning.ONE_MINUTE, state.timerWarning)
    }

    @Test
    fun theTimerAutoSubmitsWhenItReachesZero() = runTest {
        val repository = repository()
        val clock = FakeSessionClock(elapsedRealtime = 1L, bootCount = 1)
        val viewModel = viewModel(repository, clock)
        advanceUntilIdle()
        assertEquals(0, repository.autoSubmitCalls)

        clock.elapsedRealtime = 1L + 3_600_001L
        viewModel.onTimerTick()
        advanceUntilIdle()

        assertEquals(1, repository.autoSubmitCalls)
        assertTrue(viewModel.uiState.value.autoSubmitted)
        assertTrue(viewModel.uiState.value.submitted)
        assertEquals(0L, viewModel.uiState.value.remainingMillis)
    }

    @Test
    fun submittingMarksTheSessionPendingAndSchedulesTheUpload() = runTest {
        val repository = repository()
        val scheduler = FakeSyncScheduler()
        val viewModel = viewModel(repository, syncScheduler = scheduler)
        advanceUntilIdle()

        viewModel.submit()
        advanceUntilIdle()

        assertEquals(1, repository.submitCalls)
        assertEquals(NOW, repository.submittedAtMillis)
        assertEquals(listOf("session-1"), scheduler.scheduled)
        assertTrue(viewModel.uiState.value.submitted)
        assertFalse(viewModel.uiState.value.submitting)
    }

    @Test
    fun aFailedSubmitShowsAnErrorAndLeavesTheExamEditable() = runTest {
        val repository = repository()
        repository.failSubmit = true
        val viewModel = viewModel(repository)
        advanceUntilIdle()

        viewModel.submit()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.submitted)
        assertFalse(viewModel.uiState.value.submitting)
        assertTrue(viewModel.uiState.value.saveError != null)
    }

    @Test
    fun aRebootFallsBackToTheWallClockAndLogsOneAnomaly() = runTest {
        val repository = repository()
        val clock = FakeSessionClock(elapsedRealtime = 1L, bootCount = 2)
        val viewModel = viewModel(repository, clock)
        advanceUntilIdle()

        assertEquals(1, repository.clockAnomalyCalls)
        assertEquals(3_600_000L, viewModel.uiState.value.remainingMillis)

        viewModel.onTimerTick()
        advanceUntilIdle()
        assertEquals(1, repository.clockAnomalyCalls)
    }

    @Test
    fun aRebootMidExamFallsBackToTheWallClockAndLogsOneAnomaly() = runTest {
        val repository = repository()
        val clock = FakeSessionClock(elapsedRealtime = 1L, bootCount = 1)
        var wallNow = NOW
        val viewModel = viewModel(
            repository = repository,
            clock = clock,
            timeProvider = TimeProvider { wallNow },
        )
        advanceUntilIdle()
        assertEquals(3_600_000L, viewModel.uiState.value.remainingMillis)
        assertEquals(0, repository.clockAnomalyCalls)

        // The phone reboots ten minutes into the attempt. The elapsed-realtime
        // anchor is invalid, so the wall-clock deadline is authoritative.
        clock.bootCount = 2
        clock.elapsedRealtime = 50_000L
        wallNow = NOW + 600_000L
        viewModel.onTimerTick()
        advanceUntilIdle()

        assertEquals(3_000_000L, viewModel.uiState.value.remainingMillis)
        assertEquals(1, repository.clockAnomalyCalls)

        viewModel.onTimerTick()
        advanceUntilIdle()
        assertEquals(1, repository.clockAnomalyCalls)
    }

    @Test
    fun lifecycleEventsAreRecordedOncePerTransition() = runTest {
        val repository = repository()
        val viewModel = viewModel(repository)
        advanceUntilIdle()

        viewModel.onAppBackground()
        viewModel.onAppBackground()
        viewModel.onAppForeground()
        advanceUntilIdle()

        assertEquals(
            listOf(EventType.APP_BACKGROUND, EventType.APP_FOREGROUND),
            repository.events,
        )
    }

    @Test
    fun aLocationExamLogsChecksLeftAreaAndMockEventsWithoutBlocking() = runTest {
        val repository = repository(locationMode = LocationMode.GEOFENCE_QR)
        val locationSource = FakeLocationSource()
        val viewModel = viewModel(repository, locationSource = locationSource)
        advanceUntilIdle()

        locationSource.readings.tryEmit(sample())
        advanceUntilIdle()
        assertEquals(
            listOf(EventType.LOCATION_CHECK),
            repository.locationEvents.map { it.type },
        )

        locationSource.readings.tryEmit(sample(lat = 0.01))
        locationSource.readings.tryEmit(sample(lat = 0.01))
        locationSource.readings.tryEmit(sample(lat = 0.01))
        advanceUntilIdle()
        assertEquals(
            1,
            repository.locationEvents.count { it.type == EventType.LEFT_AREA },
        )

        locationSource.readings.tryEmit(sample(isMock = true))
        advanceUntilIdle()
        assertEquals(
            1,
            repository.locationEvents.count { it.type == EventType.MOCK_LOCATION },
        )
        assertFalse(viewModel.uiState.value.submitted)
    }

    @Test
    fun aNoFixOutageLogsOnceAndClearsWhenAFixReturns() = runTest {
        val repository = repository(locationMode = LocationMode.GEOFENCE)
        val locationSource = FakeLocationSource()
        viewModel(repository, locationSource = locationSource)
        advanceUntilIdle()

        locationSource.readings.tryEmit(null)
        locationSource.readings.tryEmit(null)
        locationSource.readings.tryEmit(null)
        advanceUntilIdle()
        assertEquals(
            1,
            repository.locationEvents.count { it.type == EventType.NO_FIX },
        )

        locationSource.readings.tryEmit(sample())
        locationSource.readings.tryEmit(null)
        advanceUntilIdle()
        assertEquals(
            2,
            repository.locationEvents.count { it.type == EventType.NO_FIX },
        )
    }

    @Test
    fun backgroundingStopsLocationUpdatesAndForegroundingResumesThem() = runTest {
        val repository = repository(locationMode = LocationMode.GEOFENCE)
        val locationSource = FakeLocationSource()
        val viewModel = viewModel(repository, locationSource = locationSource)
        advanceUntilIdle()

        viewModel.onAppBackground()
        advanceUntilIdle()
        locationSource.readings.tryEmit(sample())
        advanceUntilIdle()
        assertEquals(0, repository.locationEvents.size)

        viewModel.onAppForeground()
        advanceUntilIdle()
        locationSource.readings.tryEmit(sample())
        advanceUntilIdle()
        assertEquals(
            listOf(EventType.LOCATION_CHECK),
            repository.locationEvents.map { it.type },
        )
    }

    @Test
    fun anExamWithoutLocationNeverStartsLocationUpdates() = runTest {
        val repository = repository(locationMode = LocationMode.NONE)
        val locationSource = FakeLocationSource()
        viewModel(repository, locationSource = locationSource)
        advanceUntilIdle()

        locationSource.readings.tryEmit(sample())
        advanceUntilIdle()

        assertTrue(repository.locationEvents.isEmpty())
    }

    private fun sample(
        lat: Double = 0.0,
        isMock: Boolean = false,
    ) = LocationSample(
        lat = lat,
        lng = 0.0,
        accuracyM = 5.0,
        isMock = isMock,
    )

    private fun viewModel(
        repository: FakeExamSessionRepository,
        clock: FakeSessionClock = FakeSessionClock(),
        locationSource: FakeLocationSource = FakeLocationSource(),
        syncScheduler: FakeSyncScheduler = FakeSyncScheduler(),
        timeProvider: TimeProvider = TimeProvider { NOW },
    ) = ExamSessionViewModel(
        savedStateHandle = SavedStateHandle(
            mapOf("sessionId" to "session-1"),
        ),
        repository = repository,
        timeProvider = timeProvider,
        sessionClock = clock,
        timerTicker = TimerTicker { emptyFlow() },
        locationSource = locationSource,
        geofenceChecker = GeofenceChecker(),
        syncScheduler = syncScheduler,
    )

    private fun repository(
        locationMode: String = LocationMode.NONE,
    ): FakeExamSessionRepository =
        FakeExamSessionRepository(
            session = SessionEntity(
                id = "session-1",
                examId = 1,
                deviceId = "device-1",
                seed = 42,
                randomize = false,
                packageVersion = 1,
                startedAt = NOW,
                deadlineAt = NOW + 3_600_000,
                elapsedRealtimeAnchor = 1,
                bootCount = 1,
            ),
            exam = ExamEntity(
                id = 1,
                title = "Demo Exam",
                courseCode = "BIO101",
                courseTitle = "Biology",
                startAt = NOW - 60_000,
                endAt = NOW + 3_600_000,
                durationMinutes = 60,
                graceMinutes = 5,
                locationMode = locationMode,
                venueLat = if (locationMode == LocationMode.NONE) null else 0.0,
                venueLng = if (locationMode == LocationMode.NONE) null else 0.0,
                radiusM = if (locationMode == LocationMode.NONE) null else 100,
                packageVersion = 1,
                serverPackageVersion = 1,
            ),
            questions = listOf(
                question(
                    id = 1,
                    position = 1,
                    type = PackageQuestionType.MCQ,
                    options = listOf(101L, 102L),
                ),
                question(
                    id = 2,
                    position = 2,
                    type = PackageQuestionType.SHORT,
                ),
                question(
                    id = 3,
                    position = 3,
                    type = PackageQuestionType.TRUE_FALSE,
                    options = listOf(301L, 302L),
                ),
            ),
        )

    private fun question(
        id: Long,
        position: Int,
        type: PackageQuestionType,
        options: List<Long> = emptyList(),
    ) = PackageQuestion(
        id = id,
        position = position,
        type = type,
        text = "Question $id",
        marks = BigDecimal("1.00"),
        options = options.mapIndexed { index, optionId ->
            PackageOption(
                id = optionId,
                position = index,
                text = "Option $optionId",
            )
        },
    )

    private class FakeExamSessionRepository(
        private val session: SessionEntity,
        private val exam: ExamEntity,
        private val questions: List<PackageQuestion>,
    ) : ExamSessionRepository {
        val answers = mutableMapOf<Long, AnswerEntity>()
        val events = mutableListOf<String>()
        val locationEvents = mutableListOf<MonitoredLocationEvent>()
        var autoSubmitCalls = 0
        var autoSubmittedAt: Long? = null
        var clockAnomalyCalls = 0
        var submitCalls = 0
        var submittedAtMillis: Long? = null
        var failSubmit = false
        private var currentQuestionId: Long? = session.currentQuestionId

        override suspend fun load(sessionId: String): ExamSessionSnapshot =
            ExamSessionSnapshot(
                session = session.copy(currentQuestionId = currentQuestionId),
                exam = exam,
                questions = questions,
                answers = answers.values.toList(),
            )

        override suspend fun saveAnswer(
            sessionId: String,
            questionId: Long,
            selection: String,
            text: String,
            answeredAt: Long,
        ) {
            val previous = answers[questionId]
            answers[questionId] = AnswerEntity(
                sessionId = sessionId,
                questionId = questionId,
                selection = selection,
                text = text,
                answeredAt = answeredAt,
                revision = (previous?.revision ?: -1) + 1,
                flagged = previous?.flagged ?: false,
            )
        }

        override suspend fun setFlag(
            sessionId: String,
            questionId: Long,
            flagged: Boolean,
        ) {
            val previous = answers[questionId]
            answers[questionId] = AnswerEntity(
                sessionId = sessionId,
                questionId = questionId,
                selection = previous?.selection ?: "[]",
                text = previous?.text.orEmpty(),
                answeredAt = previous?.answeredAt,
                revision = previous?.revision ?: 0,
                flagged = flagged,
            )
        }

        override suspend fun setCurrentQuestion(
            sessionId: String,
            questionId: Long,
        ) {
            currentQuestionId = questionId
        }

        override suspend fun autoSubmit(sessionId: String, submittedAt: Long) {
            autoSubmitCalls += 1
            autoSubmittedAt = submittedAt
        }

        override suspend fun markClockAnomaly(sessionId: String, at: Long) {
            clockAnomalyCalls += 1
        }

        override suspend fun logEvent(
            sessionId: String,
            type: String,
            at: Long,
        ) {
            events += type
        }

        override suspend fun logLocationEvent(
            sessionId: String,
            event: MonitoredLocationEvent,
        ) {
            locationEvents += event
        }

        override suspend fun submit(sessionId: String, submittedAt: Long) {
            if (failSubmit) error("submit failed")
            submitCalls += 1
            submittedAtMillis = submittedAt
        }

        override fun observeReceipt(sessionId: String): Flow<ExamReceipt?> =
            flowOf(null)
    }

    private class FakeSyncScheduler : SessionSyncScheduler {
        val scheduled = mutableListOf<String>()

        override fun scheduleUpload(sessionId: String) {
            scheduled += sessionId
        }

        override fun schedulePending() = Unit
    }

    private class FakeLocationSource : LocationSource {
        val readings = MutableSharedFlow<LocationSample?>(extraBufferCapacity = 32)

        override suspend fun currentLocation(timeoutMillis: Long): LocationSample? =
            null

        override fun locationUpdates(intervalMillis: Long): Flow<LocationSample?> =
            readings
    }

    private class FakeSessionClock(
        var elapsedRealtime: Long = 1L,
        var bootCount: Int = 1,
    ) : SessionClock {
        override fun elapsedRealtimeMillis(): Long = elapsedRealtime

        override fun bootCount(): Int = bootCount
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
