package com.mayesogo.app.data.auth

import kotlinx.coroutines.flow.StateFlow

/** Persists the signed-in session. Implementations must be thread-safe. */
interface TokenStore {
    val session: StateFlow<StoredSession?>

    fun saveSession(session: StoredSession)

    fun clear()
}
