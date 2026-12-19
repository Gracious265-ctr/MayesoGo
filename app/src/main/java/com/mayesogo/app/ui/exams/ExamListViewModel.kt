package com.mayesogo.app.ui.exams

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.exams.ExamRefreshResult
import com.mayesogo.app.data.exams.ExamRepository
import com.mayesogo.app.data.exams.PackageDownloadResult
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sync.SessionSyncStore
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.UiTicker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExamListUiState(
    val exams: List<ExamListItem> = emptyList(),
    val isRefreshing: Boolean = false,
    val isInitialLoading: Boolean = true,
    val isOffline: Boolean = false,
    val error: String? = null,
    val downloads: Map<Long, ExamDownloadUi> = emptyMap(),
)

@HiltViewModel
class ExamListViewModel @Inject constructor(
    private val repository: ExamRepository,
    timeProvider: TimeProvider,
    ticker: UiTicker,
    private val syncScheduler: SessionSyncScheduler,
    private val syncStore: SessionSyncStore,
) : ViewModel() {
    private data class RefreshState(
        val inProgress: Boolean = false,
        val offline: Boolean = false,
        val error: String? = null,
        val loadedOnce: Boolean = false,
    )

    private val refreshState = MutableStateFlow(RefreshState())
    private val downloads = MutableStateFlow<Map<Long, ExamDownloadUi>>(emptyMap())

    /**
     * The list always comes from Room. The ticker re-emits every minute so the
     * countdown stays current without a second timer in the UI.
     */
    val uiState: StateFlow<ExamListUiState> = combine(
        repository.observeExams(),
        repository.observeSessions(),
        ticker.ticks(),
        refreshState,
        downloads,
    ) { exams, sessions, _, refresh, downloadState ->
        ExamListUiState(
            exams = mapExamItems(exams, sessions, timeProvider.nowMillis()),
            isRefreshing = refresh.inProgress,
            isInitialLoading = refresh.inProgress &&
                !refresh.loadedOnce &&
                exams.isEmpty(),
            isOffline = refresh.offline,
            error = refresh.error,
            downloads = downloadState,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExamListUiState(),
    )

    init {
        refresh()
    }

    fun refresh() {
        // Opening the list is a natural moment to retry any uploads that were
        // waiting for connectivity.
        syncScheduler.schedulePending()
        if (refreshState.value.inProgress) return
        refreshState.update { it.copy(inProgress = true, error = null) }

        viewModelScope.launch {
            val result = repository.refresh()
            refreshState.update { state ->
                when (result) {
                    is ExamRefreshResult.Success -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = false,
                        error = null,
                    )

                    ExamRefreshResult.Offline -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = true,
                        error = null,
                    )

                    is ExamRefreshResult.Error -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = false,
                        error = result.message,
                    )
                }
            }
        }
    }

    /** Reset a rejected upload to PENDING and queue it again. */
    fun retrySync(sessionId: String) {
        viewModelScope.launch {
            if (syncStore.retryFailedUpload(sessionId)) {
                syncScheduler.scheduleUpload(sessionId)
            }
        }
    }

    /** Download or refresh the package for one exam, with per-card progress. */
    fun download(examId: Long) {
        if (downloads.value[examId]?.inProgress == true) return
        downloads.update { it + (examId to ExamDownloadUi(inProgress = true)) }

        viewModelScope.launch {
            val result = repository.downloadPackage(examId) { bytesRead, totalBytes ->
                downloads.update { current ->
                    current + (
                        examId to ExamDownloadUi(
                            inProgress = true,
                            bytesRead = bytesRead,
                            totalBytes = totalBytes,
                        )
                        )
                }
            }

            downloads.update { current ->
                when (result) {
                    is PackageDownloadResult.Success,
                    is PackageDownloadResult.AlreadyDownloaded -> current - examId

                    PackageDownloadResult.Offline -> current + (
                        examId to ExamDownloadUi(
                            error = "No connection. Try again when you are online."
                        )
                        )

                    is PackageDownloadResult.Error -> current + (
                        examId to ExamDownloadUi(error = result.message)
                        )
                }
            }
        }
    }
}
