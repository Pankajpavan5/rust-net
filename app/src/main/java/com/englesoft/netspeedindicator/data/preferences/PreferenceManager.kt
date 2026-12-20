package com.englesoft.netspeedindicator.data.preferences

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PreferenceManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val sharedPreferences: SharedPreferences =
        context.getSharedPreferences("app_preferences", Context.MODE_PRIVATE)

    companion object {
        const val KEY_APP_THEME = "app_theme" // 0: System, 1: Light, 2: Dark
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_LOCK_SCREEN_NOTIFICATION = "lock_screen_notification"
        const val KEY_SHOW_UPLOAD_SPEED = "show_upload_speed"
        const val KEY_POLLING_INTERVAL_SECONDS = "polling_interval_seconds" // 1, 2 or 3
        const val KEY_SERVICE_ENABLED = "service_enabled"
    }

    // App Theme
    // 0: System, 1: Light, 2: Dark
    val appTheme: Flow<Int> = getIntFlow(KEY_APP_THEME, 0)

    fun setAppTheme(theme: Int) {
        sharedPreferences.edit().putInt(KEY_APP_THEME, theme).apply()
    }

    // Dynamic Color
    val dynamicColor: Flow<Boolean> = getBooleanFlow(KEY_DYNAMIC_COLOR, true)

    fun setDynamicColor(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    // Lock Screen Notification
    val lockScreenNotification: Flow<Boolean> = getBooleanFlow(KEY_LOCK_SCREEN_NOTIFICATION, true)

    fun setLockScreenNotification(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_LOCK_SCREEN_NOTIFICATION, enabled).apply()
    }

    // Show Upload Speed
    val showUploadSpeed: Flow<Boolean> = getBooleanFlow(KEY_SHOW_UPLOAD_SPEED, false)

    fun setShowUploadSpeed(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_SHOW_UPLOAD_SPEED, enabled).apply()
    }

    // Polling cadence in seconds (1, 2 or 3). Longer intervals halve
    // TrafficStats wakeups and notification Binder calls per minute.
    // T03-BUG-028: clamp on read too; a stored value <= 0 would make the
    // datasource loop spin without delay (the writer already clamps).
    val pollingIntervalSeconds: Flow<Int> =
        getIntFlow(KEY_POLLING_INTERVAL_SECONDS, 1).map { it.coerceIn(1, 3) }

    // Persistent monitoring on/off (testing report 4.4): an explicit
    // Stop in Home sets this false so relaunch/boot do not auto-restart
    // the service; the Home power icon turns it back on.
    val serviceEnabled: Flow<Boolean> = getBooleanFlow(KEY_SERVICE_ENABLED, true)

    fun setServiceEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }

    /** Synchronous read for callers that cannot collect [serviceEnabled]. */
    fun isServiceEnabled(): Boolean =
        sharedPreferences.getBoolean(KEY_SERVICE_ENABLED, true)

    fun setPollingIntervalSeconds(seconds: Int) {
        sharedPreferences.edit()
            .putInt(KEY_POLLING_INTERVAL_SECONDS, seconds.coerceIn(1, 3))
            .apply()
    }

    // BUG-014: register the listener BEFORE sending the current value
    // so a change cannot land in the gap between an onStart emit and
    // registration and be missed permanently.
    private fun getIntFlow(key: String, defaultValue: Int): Flow<Int> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, k ->
            if (k == key) {
                trySend(prefs.getInt(key, defaultValue))
            }
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(sharedPreferences.getInt(key, defaultValue))
        awaitClose { sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun getBooleanFlow(key: String, defaultValue: Boolean): Flow<Boolean> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, k ->
            if (k == key) {
                trySend(prefs.getBoolean(key, defaultValue))
            }
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(sharedPreferences.getBoolean(key, defaultValue))
        awaitClose { sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}