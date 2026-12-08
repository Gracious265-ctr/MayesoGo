package com.mayesogo.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.auth.AuthRepository
import com.mayesogo.app.data.auth.LoginResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val studentId: String = "",
    val password: String = "",
    val showPassword: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun onStudentIdChange(value: String) {
        _state.update { it.copy(studentId = value, error = null) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, error = null) }
    }

    fun togglePasswordVisibility() {
        _state.update { it.copy(showPassword = !it.showPassword) }
    }

    fun submit() {
        val current = _state.value
        if (current.isLoading) return

        if (current.studentId.isBlank() || current.password.isBlank()) {
            _state.update {
                it.copy(error = "Enter your student ID and password.")
            }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            when (val result = authRepository.login(current.studentId.trim(), current.password)) {
                is LoginResult.Success -> _state.update {
                    it.copy(isLoading = false, password = "")
                }

                LoginResult.InvalidCredentials -> _state.update {
                    it.copy(
                        isLoading = false,
                        error = "That student ID or password is not correct.",
                    )
                }

                LoginResult.Offline -> _state.update {
                    it.copy(
                        isLoading = false,
                        error = "No connection. Check mobile data or Wi-Fi and try again.",
                    )
                }

                is LoginResult.Error -> _state.update {
                    it.copy(isLoading = false, error = result.message)
                }
            }
        }
    }
}
