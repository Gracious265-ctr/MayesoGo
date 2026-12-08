package com.mayesogo.app.ui.start

import androidx.lifecycle.SavedStateHandle
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.LocationMode
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.sessions.QrPayload
import com.mayesogo.app.data.sessions.StartEvidence
import com.mayesogo.app.data.sessions.StartExamLoad
import com.mayesogo.app.data.sessions.StartExamRepository
import com.mayesogo.app.data.sessions.StartResult
import com.mayesogo.app.platform.location.GeofenceChecker
import com.mayesogo.app.platform.location.LocationSample
import com.mayesogo.app.platform.location.LocationSource
import com.mayesogo.app.platform.time.TimeProvider
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartExamViewModelTest {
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
    fun anExamWithoutALocationCheckGoesStraightToTheQrScan() = runTest {
        val viewModel = viewModelFor(exam(locationMode = LocationMode.NONE))

        val state = viewModel.uiState.value

        assertEquals(LocationUiState.NotRequired, state.location)
        assertTrue(state.canScanQr)
    }

    @Test
    fun aMissingPackageBlocksTheStart() = runTest {
        val viewModel = viewModelFor(
            repository = FakeRepository(
                exam = exam(locationMode = LocationMode.NONE),
                packageReady = false,
            ),
        )

        val state = viewModel.uiState.value

        assertNotNull(state.preconditionError)
        assertFalse(state.canScanQr)
    }

    @Test
    fun aGeofencedExamStartsAtTheLocationStep() = runTest {
        val viewModel = viewModelFor(exam())

        val state = viewModel.uiState.value

        assertEquals(LocationUiState.Ready, state.location)
        assertFalse(state.canScanQr)
    }

    @Test
    fun aFixInsideTheRadiusUnlocksTheQrScan() = runTest {
        val viewModel = viewModelFor(
            exam = exam(),
            location = LocationSample(
                lat = VENUE_LAT,
                lng = VENUE_LNG,
                accuracyM = 5.0,
                isMock = false,
            ),
        )

        viewModel.checkLocation()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val location = state.location
        assertTrue(location is LocationUiState.Passed)
        assertTrue(state.canScanQr)
    }

    @Test
    fun aFixOutsideTheRadiusIsExplainedAndBlocksTheQrScan() = runTest {
        val viewModel = viewModelFor(
            exam = exam(),
            location = LocationSample(
                lat = VENUE_LAT + 0.01,
                lng = VENUE_LNG,
                accuracyM = 5.0,
                isMock = false,
            ),
        )

        viewModel.checkLocation()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val location = state.location
        assertTrue(location is LocationUiState.Outside)
        assertFalse(state.canScanQr)
    }

    @Test
    fun aNoFixForAGeofenceQrExamAllowsAnOverride() = runTest {
        val viewModel = viewModelFor(exam(), location = null)

        viewModel.checkLocation()
        advanceUntilIdle()
        val noFix = viewModel.uiState.value.location
        assertTrue(noFix is LocationUiState.NoFix)
        assertTrue((noFix as LocationUiState.NoFix).overrideAllowed)

        viewModel.continueWithoutLocation()

        assertTrue(viewModel.uiState.value.canScanQr)
    }

    @Test
    fun aNoFixForAGeofenceOnlyExamAsksForTheInvigilator() = runTest {
        val viewModel = viewModelFor(
            exam = exam(locationMode = LocationMode.GEOFENCE),
            location = null,
        )

        viewModel.checkLocation()
        advanceUntilIdle()

        val noFix = viewModel.uiState.value.location
        assertTrue(noFix is LocationUiState.NoFix)
        assertFalse((noFix as LocationUiState.NoFix).overrideAllowed)
        assertFalse(viewModel.uiState.value.canScanQr)
    }

    @Test
    fun aMockLocationBlocksTheStart() = runTest {
        val viewModel = viewModelFor(
            exam = exam(),
            location = LocationSample(
                lat = VENUE_LAT,
                lng = VENUE_LNG,
                accuracyM = 5.0,
                isMock = true,
            ),
        )

        viewModel.checkLocation()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.location is LocationUiState.Blocked)
        assertFalse(viewModel.uiState.value.canScanQr)
    }

    @Test
    fun aDeniedPermissionBlocksTheStart() = runTest {
        val viewModel = viewModelFor(exam())

        viewModel.onLocationPermissionDenied()

        assertTrue(viewModel.uiState.value.location is LocationUiState.Blocked)
        assertFalse(viewModel.uiState.value.canScanQr)
    }

    @Test
    fun aQrCodeForAnotherExamIsRejectedWithoutStarting() = runTest {
        val repository = FakeRepository(exam = exam(locationMode = LocationMode.NONE))
        val viewModel = viewModelFor(repository = repository)
        assertTrue(viewModel.uiState.value.canScanQr)

        viewModel.onQrScanned(qrJson(examId = 2))
        advanceUntilIdle()

        assertNotNull(viewModel.uiState.value.qrError)
        assertEquals(0, repository.startCalls)
    }

    @Test
    fun theQrCodeStartsTheSessionAndNavigates() = runTest {
        val repository = FakeRepository(
            exam = exam(locationMode = LocationMode.NONE),
            startResult = StartResult.Started("session-1"),
        )
        val viewModel = viewModelFor(repository = repository)

        viewModel.onQrScanned(qrJson(examId = 1))
        advanceUntilIdle()

        assertEquals(1, repository.startCalls)
        assertEquals("session-1", viewModel.uiState.value.navigateToSessionId)
        assertNull(viewModel.uiState.value.qrError)

        viewModel.onNavigationHandled()
        assertNull(viewModel.uiState.value.navigateToSessionId)
    }

    @Test
    fun anInProgressSessionIsResumedWithoutAskingForAFix() = runTest {
        val repository = FakeRepository(
            exam = exam(),
            existing = SessionEntity(
                id = "session-1",
                examId = 1,
                deviceId = "device-1",
                seed = 1,
                packageVersion = 1,
                startedAt = NOW,
                deadlineAt = NOW + 60 * 60_000L,
                elapsedRealtimeAnchor = 1,
                bootCount = 1,
            ),
        )
        val viewModel = viewModelFor(repository = repository)

        assertEquals("session-1", viewModel.uiState.value.navigateToSessionId)
    }

    @Test
    fun anExamThatHasNotOpenedExplainsWhenItOpens() = runTest {
        val viewModel = viewModelFor(
            exam = exam(startAt = NOW + 10 * 60_000),
            repository = FakeRepository(exam = exam(startAt = NOW + 10 * 60_000)),
        )

        assertFalse(viewModel.uiState.value.isWindowOpen)
        assertNotNull(viewModel.uiState.value.windowMessage)
        assertFalse(viewModel.uiState.value.canScanQr)
    }

    private fun kotlinx.coroutines.test.TestScope.viewModelFor(
        exam: ExamEntity? = null,
        location: LocationSample? = null,
        repository: FakeRepository = FakeRepository(exam = exam),
    ): StartExamViewModel {
        val resolvedExam = exam ?: repository.exam
            ?: error("The fake repository needs an exam.")
        val viewModel = StartExamViewModel(
            savedStateHandle = SavedStateHandle(mapOf("id" to resolvedExam.id)),
            repository = repository,
            locationSource = FakeLocationSource(location),
            geofenceChecker = GeofenceChecker(),
            timeProvider = TimeProvider { NOW },
        )
        advanceUntilIdle()
        return viewModel
    }

    private fun exam(
        startAt: Long = NOW - 60_000,
        endAt: Long = NOW + 3_600_000,
        locationMode: String = LocationMode.GEOFENCE_QR,
    ) = ExamEntity(
        id = 1,
        title = "Demo Exam",
        courseCode = "BIO101",
        courseTitle = "Biology",
        startAt = startAt,
        endAt = endAt,
        durationMinutes = 60,
        graceMinutes = 5,
        locationMode = locationMode,
        venueLat = VENUE_LAT,
        venueLng = VENUE_LNG,
        radiusM = 100,
        packagePath = "/tmp/demo.mgp",
        packageVersion = 1,
        serverPackageVersion = 1,
    )

    private fun qrJson(examId: Long): String =
        """{"v":1,"exam_id":$examId,"package_version":1,"key_b64":"${
            Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        }"}"""

    private class FakeLocationSource(
        private val sample: LocationSample?,
    ) : LocationSource {
        override suspend fun currentLocation(timeoutMillis: Long): LocationSample? =
            sample
    }

    private class FakeRepository(
        var exam: ExamEntity?,
        var existing: SessionEntity? = null,
        var startResult: StartResult = StartResult.Started("session-1"),
        var packageReady: Boolean = true,
    ) : StartExamRepository {
        var startCalls = 0

        override suspend fun load(examId: Long): StartExamLoad =
            StartExamLoad(exam, existing, packageReady = packageReady)

        override suspend fun start(
            examId: Long,
            qr: QrPayload,
            evidence: StartEvidence,
        ): StartResult {
            startCalls += 1
            return startResult
        }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val VENUE_LAT = -15.7861
        const val VENUE_LNG = 35.0058
    }
}
