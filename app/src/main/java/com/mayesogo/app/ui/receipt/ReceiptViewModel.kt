package com.mayesogo.app.ui.receipt

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.sessions.ExamReceipt
import com.mayesogo.app.data.sessions.ExamSessionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ReceiptUiState(
    val loading: Boolean = true,
    val receipt: ExamReceipt? = null,
    val error: String? = null,
)

/**
 * Shows the post-submission receipt. It observes the session row so the sync
 * line changes from "Saved on this phone" to "Uploaded" without a reload.
 */
@HiltViewModel
class ReceiptViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    repository: ExamSessionRepository,
) : ViewModel() {
    private val sessionId: String =
        savedStateHandle.get<String>("sessionId").orEmpty()

    val uiState: StateFlow<ReceiptUiState> = repository
        .observeReceipt(sessionId)
        .map { receipt ->
            if (receipt == null) {
                ReceiptUiState(
                    loading = false,
                    error = "This receipt could not be found.",
                )
            } else {
                ReceiptUiState(loading = false, receipt = receipt)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ReceiptUiState(),
        )
}
