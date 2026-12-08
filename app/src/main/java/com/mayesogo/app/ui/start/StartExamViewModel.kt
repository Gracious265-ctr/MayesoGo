package com.mayesogo.app.ui.start

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.LocationMode
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.sessions.QrPayloadException
import com.mayesogo.app.data.sessions.QrPayloadParser
import com.mayesogo.app.data.sessions.StartEvidence
import com.mayesogo.app.data.sessions.StartExamRepository
import com.mayesogo.app.data.sessions.StartLocationEvidence
import com.mayesogo.app.data.sessions.StartResult
import com.mayesogo.app.data.sessions.StartWindow
import com.mayesogo.app.data.sessions.startWindowFor
import com.mayesogo.app.platform.location.GeofenceChecker
import com.mayesogo.app.platform.location.LocationSource
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.ui.exams.formatStartTime
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drives the start sequence: preconditions, location, QR and session creation.
 * The session itself is created by [StartExamRepository]; this class owns the
 * screen state and user-facing explanations.
 */
@HiltViewModel
class StartExamViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: StartExamRepository,
    private val locationSource: LocationSource,
    private val geofenceChecker: GeofenceChecker,
    private val timeProvider: TimeProvider,
) : ViewModel() {
    private val examId: Long = savedStateHandle.get<Long>("id") ?: 0L

    private val _uiState = MutableStateFlow(StartExamUiState())
    val uiState: StateFlow<StartExamUiState> = _uiState.asStateFlow()

    private var lastLocation: StartLocationEvidence? = null
    private var noFix = false
    private var locationOverride = false
    private var locationAt = 0L

    init {
        if (examId <= 0) {
            _uiState.update {
                it.copy(
                    loading = false,
                    loadError = "This exam could not be found.",
                )
            }
        } else {
            load()
        }
    }

    fun retry() {
        _uiState.update {
            it.copy(loading = true, loadError = null, sessionError = null)
        }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val loaded = try {
                repository.load(examId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        loadError = "This exam could not be loaded. Try again.",
                    )
                }
                return@launch
            }
            val exam = loaded.exam
            if (exam == null) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        loadError = "This exam is not saved on this phone.",
                    )
                }
                return@launch
            }

            val existing = loaded.existingSession
            if (existing != null) {
                if (existing.status == SessionStatus.IN_PROGRESS) {
                    _uiState.update {
                        it.copy(
                            loading = false,
                            exam = exam,
                            navigateToSessionId = existing.id,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            loading = false,
                            exam = exam,
                            sessionError = "You have already submitted this exam.",
                        )
                    }
                }
                return@launch
            }

            val now = timeProvider.nowMillis()
            val window = startWindowFor(exam, now)
            val location = if (exam.locationMode == LocationMode.NONE) {
                LocationUiState.NotRequired
            } else {
                LocationUiState.Ready
            }
            val preconditionError = if (!loaded.packageReady) {
                "Download the exam package before starting. Open this exam " +
                    "from the exam list and use Download."
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    loading = false,
                    exam = exam,
                    window = window,
                    windowMessage = windowMessage(exam, window),
                    preconditionError = preconditionError,
                    location = location,
                    canScanQr = window is StartWindow.Open &&
                        preconditionError == null &&
                        exam.locationMode == LocationMode.NONE,
                )
            }
        }
    }

    /** Ask for one fix, then evaluate the geofence. */
    fun checkLocation() {
        val current = _uiState.value
        val exam = current.exam ?: return
        if (!current.isWindowOpen) return
        if (current.preconditionError != null) return
        if (current.location == LocationUiState.Checking) return

        _uiState.update {
            it.copy(location = LocationUiState.Checking, qrError = null)
        }

        viewModelScope.launch {
            val sample = try {
                locationSource.currentLocation(LOCATION_TIMEOUT_MILLIS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (denied: SecurityException) {
                onLocationPermissionDenied()
                return@launch
            } catch (error: Exception) {
                null
            }
            val at = timeProvider.nowMillis()
            if (sample == null) {
                noFix = true
                locationOverride = false
                lastLocation = null
                locationAt = at
                _uiState.update {
                    it.copy(
                        location = LocationUiState.NoFix(
                            overrideAllowed = exam.locationMode ==
                                LocationMode.GEOFENCE_QR,
                        ),
                        canScanQr = false,
                    )
                }
                return@launch
            }

            if (sample.isMock) {
                lastLocation = null
                noFix = false
                locationOverride = false
                _uiState.update {
                    it.copy(
                        location = LocationUiState.Blocked(MOCK_MESSAGE),
                        canScanQr = false,
                    )
                }
                return@launch
            }

            val venueLat = exam.venueLat
            val venueLng = exam.venueLng
            val radius = exam.radiusM
            if (venueLat == null || venueLng == null || radius == null) {
                _uiState.update {
                    it.copy(
                        location = LocationUiState.Blocked(
                            "This exam has no venue set. Ask the invigilator."
                        ),
                        canScanQr = false,
                    )
                }
                return@launch
            }

            val result = geofenceChecker.check(
                latitude = sample.lat,
                longitude = sample.lng,
                isMock = sample.isMock,
                venueLat = venueLat,
                venueLng = venueLng,
                radiusMeters = radius,
            )
            if (result.inside) {
                lastLocation = StartLocationEvidence(
                    lat = sample.lat,
                    lng = sample.lng,
                    accuracyM = sample.accuracyM,
                    isMock = sample.isMock,
                    insideArea = true,
                    at = at,
                )
                noFix = false
                locationOverride = false
                _uiState.update {
                    it.copy(
                        location = LocationUiState.Passed(result.distanceMeters),
                        canScanQr = true,
                    )
                }
            } else {
                lastLocation = null
                noFix = false
                locationOverride = false
                _uiState.update {
                    it.copy(
                        location = LocationUiState.Outside(
                            distanceM = result.distanceMeters,
                            radiusM = radius,
                        ),
                        canScanQr = false,
                    )
                }
            }
        }
    }

    /** The student or system denied location access. Do not allow an override. */
    fun onLocationPermissionDenied() {
        noFix = false
        locationOverride = false
        lastLocation = null
        _uiState.update {
            it.copy(
                location = LocationUiState.Blocked(
                    "Location permission is required to start this exam."
                ),
                canScanQr = false,
            )
        }
    }

    /** The no-fix rule for GEOFENCE_QR: continue to the QR alone. */
    fun continueWithoutLocation() {
        val location = _uiState.value.location as? LocationUiState.NoFix ?: return
        if (!location.overrideAllowed) return

        locationOverride = true
        _uiState.update {
            it.copy(
                location = location.copy(overrideUsed = true),
                canScanQr = true,
            )
        }
    }

    fun onQrScanned(raw: String) {
        val current = _uiState.value
        val exam = current.exam ?: return
        if (!current.canScanQr || current.starting) return

        val qr = try {
            QrPayloadParser.parse(raw)
        } catch (error: QrPayloadException) {
            _uiState.update {
                it.copy(
                    qrError = error.message,
                    scanGeneration = it.scanGeneration + 1,
                )
            }
            return
        }

        if (qr.examId != exam.id) {
            qr.key.fill(0)
            _uiState.update {
                it.copy(
                    qrError = "This QR code belongs to a different exam.",
                    scanGeneration = it.scanGeneration + 1,
                )
            }
            return
        }

        _uiState.update { it.copy(starting = true, qrError = null) }
        viewModelScope.launch {
            val evidence = StartEvidence(
                location = lastLocation,
                noFix = noFix && locationOverride,
                locationOverride = locationOverride,
                locationAt = locationAt,
                qrAt = timeProvider.nowMillis(),
            )
            val result = try {
                repository.start(exam.id, qr, evidence)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                StartResult.Rejected(
                    "The exam could not be started. Try scanning the code again."
                )
            }
            _uiState.update { state ->
                when (result) {
                    is StartResult.Started -> state.copy(
                        starting = false,
                        navigateToSessionId = result.sessionId,
                    )

                    is StartResult.AlreadyInProgress -> state.copy(
                        starting = false,
                        navigateToSessionId = result.sessionId,
                    )

                    is StartResult.Submitted -> state.copy(
                        starting = false,
                        sessionError = "You have already submitted this exam.",
                    )

                    is StartResult.Rejected -> state.copy(
                        starting = false,
                        qrError = result.message,
                        scanGeneration = state.scanGeneration + 1,
                    )
                }
            }
        }
    }

    /** Restart the camera after a rejected code, without leaving the screen. */
    fun retryScan() {
        _uiState.update {
            it.copy(qrError = null, scanGeneration = it.scanGeneration + 1)
        }
    }

    fun onNavigationHandled() {
        _uiState.update { it.copy(navigateToSessionId = null) }
    }

    private fun windowMessage(
        exam: ExamEntity,
        window: StartWindow,
    ): String? = when (window) {
        is StartWindow.Open -> null
        is StartWindow.TooEarly -> "This exam opens at ${
            formatStartTime(window.opensAt)
        }."
        StartWindow.Ended -> "This exam ended at ${formatStartTime(exam.endAt)}."
    }

    private companion object {
        const val LOCATION_TIMEOUT_MILLIS = 60_000L
        const val MOCK_MESSAGE =
            "Mock location detected. Turn off mock location apps and try again."
    }
}
