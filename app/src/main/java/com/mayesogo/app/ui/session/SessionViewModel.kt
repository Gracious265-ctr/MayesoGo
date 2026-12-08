package com.mayesogo.app.ui.session

import androidx.lifecycle.ViewModel
import com.mayesogo.app.data.auth.AuthRepository
import com.mayesogo.app.data.auth.StoredSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class SessionViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {
    val session: StateFlow<StoredSession?> = authRepository.session

    fun logout() {
        authRepository.logout()
    }
}
