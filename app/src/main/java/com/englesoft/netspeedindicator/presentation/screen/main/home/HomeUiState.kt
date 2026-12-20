package com.englesoft.netspeedindicator.presentation.screen.main.home

import androidx.compose.runtime.Immutable
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo

@Immutable
data class HomeUiState(
    val isServiceRunning: Boolean = false,
    val currentSpeed: SpeedInfo = SpeedInfo(),
    val todayUsage: UsageInfo = UsageInfo(),
    val peakSpeed: Long = 0L,
    val sessionDurationSeconds: Long = 0L,
    val showStopDialog: Boolean = false,
    val shouldFinishActivity: Boolean = false
)
