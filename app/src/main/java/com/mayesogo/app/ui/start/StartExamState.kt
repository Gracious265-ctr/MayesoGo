package com.mayesogo.app.ui.start

import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.sessions.StartWindow

/** The location step, from needing a fix to passing the geofence. */
sealed interface LocationUiState {
    /** Waiting for the student to tap "Check my location". */
    data object Ready : LocationUiState

    data object Checking : LocationUiState

    data object NotRequired : LocationUiState

    data class Passed(val distanceM: Double) : LocationUiState

    data class Outside(
        val distanceM: Double,
        val radiusM: Int,
    ) : LocationUiState

    data class NoFix(
        val overrideAllowed: Boolean,
        val overrideUsed: Boolean = false,
    ) : LocationUiState

    data class Blocked(val message: String) : LocationUiState
}

data class StartExamUiState(
    val exam: ExamEntity? = null,
    val loading: Boolean = true,
    val loadError: String? = null,
    val window: StartWindow? = null,
    val windowMessage: String? = null,
    val sessionError: String? = null,
    val preconditionError: String? = null,
    val location: LocationUiState = LocationUiState.Ready,
    val canScanQr: Boolean = false,
    val starting: Boolean = false,
    val qrError: String? = null,
    /** Bumped to restart the camera after a rejected code. */
    val scanGeneration: Int = 0,
    /** Set once a session is ready; the screen navigates and calls [onNavigationHandled]. */
    val navigateToSessionId: String? = null,
) {
    val isWindowOpen: Boolean
        get() = window is StartWindow.Open
}
