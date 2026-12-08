package com.mayesogo.app.platform.device

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import java.util.UUID
import javax.inject.Inject

/**
 * The two clock values a session stores so the timer can survive a wall-clock
 * change while the phone stays booted. Phase 6.2 compares the boot count.
 */
interface SessionClock {
    fun elapsedRealtimeMillis(): Long

    fun bootCount(): Int
}

class AndroidSessionClock @Inject constructor(
    @ApplicationContext context: Context,
) : SessionClock {
    private val contentResolver = context.contentResolver

    override fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()

    override fun bootCount(): Int =
        Settings.Global.getInt(
            contentResolver,
            Settings.Global.BOOT_COUNT,
            UNKNOWN_BOOT_COUNT,
        )

    private companion object {
        const val UNKNOWN_BOOT_COUNT = -1
    }
}

/** A stable, app-scoped identifier used to spot device changes on the server. */
fun interface DeviceIdSource {
    fun deviceId(): String
}

class PersistentDeviceIdSource @Inject constructor(
    @ApplicationContext context: Context,
) : DeviceIdSource {
    private val preferences =
        context.getSharedPreferences("mayesogo_device", Context.MODE_PRIVATE)

    override fun deviceId(): String = storedId

    private val storedId: String by lazy {
        preferences.getString(KEY_DEVICE_ID, null)
            ?: UUID.randomUUID().toString().also { generated ->
                preferences.edit().putString(KEY_DEVICE_ID, generated).apply()
            }
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
    }
}

/** Source of the per-session shuffle seed, injectable for deterministic tests. */
fun interface SeedSource {
    fun nextLong(): Long
}

class SecureSeedSource @Inject constructor() : SeedSource {
    private val random = SecureRandom()

    override fun nextLong(): Long = random.nextLong()
}
