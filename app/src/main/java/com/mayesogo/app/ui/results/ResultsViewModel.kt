package com.mayesogo.app.ui.results

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.local.entity.ResultEntity
import com.mayesogo.app.data.results.ResultsRefreshResult
import com.mayesogo.app.data.results.ResultsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ResultsUiState(
    val results: List<ResultEntity> = emptyList(),
    val isRefreshing: Boolean = false,
    val isInitialLoading: Boolean = true,
    val isOffline: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ResultsViewModel @Inject constructor(
    private val repository: ResultsRepository,
) : ViewModel() {
    private data class RefreshState(
        val inProgress: Boolean = false,
        val offline: Boolean = false,
        val error: String? = null,
        val loadedOnce: Boolean = false,
    )

    private val refreshState = MutableStateFlow(RefreshState())

    val uiState: StateFlow<ResultsUiState> = combine(
        repository.observeResults(),
        refreshState,
    ) { results, refresh ->
        ResultsUiState(
            results = results,
            isRefreshing = refresh.inProgress,
            isInitialLoading = refresh.inProgress &&
                !refresh.loadedOnce &&
                results.isEmpty(),
            isOffline = refresh.offline,
            error = refresh.error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ResultsUiState(),
    )

    init {
        refresh()
    }

    fun refresh() {
        if (refreshState.value.inProgress) return
        refreshState.update { it.copy(inProgress = true, error = null) }

        viewModelScope.launch {
            val result = repository.refresh()
            refreshState.update { state ->
                when (result) {
                    is ResultsRefreshResult.Success -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = false,
                        error = null,
                    )

                    ResultsRefreshResult.Offline -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = true,
                        error = null,
                    )

                    is ResultsRefreshResult.Error -> state.copy(
                        inProgress = false,
                        loadedOnce = true,
                        offline = false,
                        error = result.message,
                    )
                }
            }
        }
    }
}
