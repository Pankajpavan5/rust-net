package com.englesoft.netspeedindicator.data.manager

import android.os.SystemClock
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton manager to hold real-time traffic state.
 * Acts as a single source of truth for both the Foreground Service and UI.
 *
 * Peak speed and the monitoring start time live here (not in a screen ViewModel) so they
 * survive ViewModel recreation (e.g. switching bottom-nav tabs).
 *
 * BUG-013: the start timestamp / peak reset no longer happen in
 * [setServiceRunning]. They are stamped by [beginMonitoringSession],
 * called on the service's active transition, and cleared by
 * [endMonitoringSession] on pause/stop — so idle (screen-off /
 * no-network) time is not counted as session duration.
 */
@Singleton
class TrafficStateManager @Inject constructor() {

    private val _speed = MutableStateFlow(SpeedInfo())
    val speed = _speed.asStateFlow()

    private val _dailyUsage = MutableStateFlow<UsageInfo>(UsageInfo())
    val dailyUsage = _dailyUsage.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning = _isServiceRunning.asStateFlow()

    private val _peakSpeedBytesPerSecond = MutableStateFlow(0L)
    val peakSpeedBytesPerSecond = _peakSpeedBytesPerSecond.asStateFlow()

    /** [SystemClock.elapsedRealtime] when monitoring last started, or 0L if not running. */
    private val _monitoringStartElapsedRealtime = MutableStateFlow(0L)
    val monitoringStartElapsedRealtime = _monitoringStartElapsedRealtime.asStateFlow()

    fun updateSpeed(speed: SpeedInfo) {
        // Peak always tracks (it is session state, not UI state)...
        if (speed.totalBytesPerSecond > _peakSpeedBytesPerSecond.value) {
            _peakSpeedBytesPerSecond.value = speed.totalBytesPerSecond
        }
        // ...but skip publishing to the speed StateFlow when nobody is
        // collecting it (app UI closed): avoids per-second StateFlow
        // churn and downstream recomposition triggers in the
        // background. The next subscriber gets the freshest sample
        // on the following tick.
        if (_speed.subscriptionCount.value > 0) {
            _speed.value = speed
        }
    }

    fun updateDailyUsage(usage: UsageInfo) {
        if (_dailyUsage.subscriptionCount.value > 0) {
            _dailyUsage.value = usage
        }
    }

    // T03-BUG-017: active time accumulates across wake cycles; the exposed
    // start stamp is offset by it so the existing UI formula
    // (now - start) already shows total active session time.
    private var accumulatedActiveMs = 0L

    fun setServiceRunning(isRunning: Boolean) {
        _isServiceRunning.value = isRunning
        if (!isRunning) {
            accumulatedActiveMs = 0L
            _peakSpeedBytesPerSecond.value = 0L
            _monitoringStartElapsedRealtime.value = 0L
        }
    }

    /** Active-transition stamp: starts the clock if idle; keeps the peak. */
    fun beginMonitoringSession() {
        if (_monitoringStartElapsedRealtime.value == 0L) {
            _monitoringStartElapsedRealtime.value =
                SystemClock.elapsedRealtime() - accumulatedActiveMs
        }
    }

    /** Pause: banks the active segment so idle time is not counted. */
    fun endMonitoringSession() {
        val start = _monitoringStartElapsedRealtime.value
        if (start != 0L) {
            accumulatedActiveMs += SystemClock.elapsedRealtime() - start
            _monitoringStartElapsedRealtime.value = 0L
        }
    }
}
