package com.englesoft.netspeedindicator.presentation.screen.main.home

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.englesoft.netspeedindicator.core.service.SpeedMonitorService
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trafficStateManager: TrafficStateManager,
    private val preferenceManager: PreferenceManager
) : ViewModel() {

    private val _showStopDialog = MutableStateFlow(false)
    private val _shouldFinishActivity = MutableStateFlow(false)

    // IMP-013: the 1 Hz session ticker only runs while uiState has a
    // subscriber (WhileSubscribed), instead of ticking for the whole
    // lifetime of the ViewModel. flatMapLatest cancels the previous
    // ticker loop whenever the start stamp changes.
    private val sessionDurationSeconds: StateFlow<Long> =
        trafficStateManager.monitoringStartElapsedRealtime
            .flatMapLatest { startTime ->
                if (startTime == 0L) {
                    flowOf(0L)
                } else {
                    kotlinx.coroutines.flow.flow {
                        while (true) {
                            emit((SystemClock.elapsedRealtime() - startTime) / 1000)
                            delay(1000)
                        }
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    // IMP-014: one combine pass over all seven inputs (the typed
    // overloads stop at five, so this uses the homogeneous Iterable
    // overload with Flow<Any?> upcasts; indices are documented
    // inline). No nested combine + copy cascade per tick.
    val uiState: StateFlow<HomeUiState> = combine(
        listOf<Flow<Any?>>(
            trafficStateManager.isServiceRunning,          // 0: Boolean
            trafficStateManager.speed,                     // 1: SpeedInfo
            trafficStateManager.dailyUsage,                // 2: UsageInfo
            trafficStateManager.peakSpeedBytesPerSecond,   // 3: Long
            sessionDurationSeconds,                        // 4: Long
            _showStopDialog,                               // 5: Boolean
            _shouldFinishActivity                          // 6: Boolean
        )
    ) { values ->
        HomeUiState(
            isServiceRunning = values[0] as Boolean,
            currentSpeed = values[1] as SpeedInfo,
            todayUsage = values[2] as UsageInfo,
            peakSpeed = values[3] as Long,
            sessionDurationSeconds = values[4] as Long,
            showStopDialog = values[5] as Boolean,
            shouldFinishActivity = values[6] as Boolean
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        HomeUiState()
    )

    fun onEvent(event: HomeUiEvent) {
        when (event) {
            HomeUiEvent.OnStopClick -> _showStopDialog.value = true
            HomeUiEvent.OnStartClick -> startService()
            HomeUiEvent.OnDismissDialog -> _showStopDialog.value = false
            HomeUiEvent.OnConfirmStop -> stopService()
            HomeUiEvent.OnActivityFinished -> _shouldFinishActivity.value = false
        }
    }

    private fun startService() {
        preferenceManager.setServiceEnabled(true)
        ContextCompat.startForegroundService(
            context,
            Intent(context, SpeedMonitorService::class.java)
        )
    }

    private fun stopService() {
        // Persist OFF first (testing report 4.4) so relaunch/boot do
        // not auto-restart monitoring after an explicit Stop.
        preferenceManager.setServiceEnabled(false)
        context.stopService(Intent(context, SpeedMonitorService::class.java))
        _showStopDialog.value = false
        _shouldFinishActivity.value = true
    }
}
