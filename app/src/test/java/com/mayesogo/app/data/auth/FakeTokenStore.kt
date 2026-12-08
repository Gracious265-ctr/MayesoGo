package com.mayesogo.app.data.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FakeTokenStore : TokenStore {
    private val _session = MutableStateFlow<StoredSession?>(null)
    override val session: StateFlow<StoredSession?> = _session.asStateFlow()

    override fun saveSession(session: StoredSession) {
        _session.value = session
    }

    override fun clear() {
        _session.value = null
    }
}
