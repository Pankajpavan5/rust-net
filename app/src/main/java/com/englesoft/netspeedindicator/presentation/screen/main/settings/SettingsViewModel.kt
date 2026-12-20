package com.englesoft.netspeedindicator.presentation.screen.main.settings

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.englesoft.netspeedindicator.core.util.AutoStartPermissionUtils
import com.englesoft.netspeedindicator.core.util.PermissionUtils
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for Settings screen
 * Manages app settings and permissions
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferenceManager: PreferenceManager
) : ViewModel() {

    private val _pollingIntervalSeconds: StateFlow<Int> =
        preferenceManager.pollingIntervalSeconds.stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(5000), 1
        )

    private val _hasUsagePermission = MutableStateFlow(false)
    private val _isBatteryOptimizationDisabled = MutableStateFlow(false)
    private val _isAutoStartAvailable = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> = combine(
        preferenceManager.appTheme,
        preferenceManager.dynamicColor,
        preferenceManager.lockScreenNotification,
        preferenceManager.showUploadSpeed,
        _hasUsagePermission
    ) { appTheme, dynamicColor, lockScreenNotification, showUploadSpeed, hasUsagePermission ->
        SettingsUiState(
            appTheme = appTheme,
            dynamicColor = dynamicColor,
            lockScreenNotification = lockScreenNotification,
            showUploadSpeed = showUploadSpeed,
            hasUsagePermission = hasUsagePermission
        )
    }.combine(_isBatteryOptimizationDisabled) { state, isDisabled ->
        state.copy(isBatteryOptimizationDisabled = isDisabled)
    }.combine(_isAutoStartAvailable) { state, isAvailable ->
        state.copy(isAutoStartAvailable = isAvailable)
    }.combine(_pollingIntervalSeconds) { state, seconds ->
        state.copy(pollingIntervalSeconds = seconds)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    init {
        checkPermissions()
    }

    fun onEvent(event: SettingsUiEvent) {
        when (event) {
            SettingsUiEvent.OnResume -> checkPermissions()
            SettingsUiEvent.OnThemeCycle -> preferenceManager.setAppTheme((uiState.value.appTheme + 1) % 3)
            is SettingsUiEvent.OnDynamicColorChanged -> preferenceManager.setDynamicColor(event.enabled)
            is SettingsUiEvent.OnLockScreenNotificationChanged ->
                preferenceManager.setLockScreenNotification(event.enabled)
            is SettingsUiEvent.OnNotificationBarChanged -> preferenceManager.setShowUploadSpeed(event.enabled)
            SettingsUiEvent.OnRequestUsagePermission -> PermissionUtils.openUsageAccessSettings(context)
            SettingsUiEvent.OnRequestBatteryOptimization -> requestDisableBatteryOptimization()
            SettingsUiEvent.OnRequestAutoStart -> AutoStartPermissionUtils.requestAutoStartPermission(context)
            SettingsUiEvent.OnPollingIntervalCycle -> preferenceManager.setPollingIntervalSeconds(
                when (uiState.value.pollingIntervalSeconds) {
                    1 -> 2
                    2 -> 3
                    else -> 1
                }
            )
            SettingsUiEvent.OnCheckForUpdates -> openReleasesPage()
        }
    }

    private fun openReleasesPage() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            "https://github.com/Pankajpavan5/rust-net/releases/latest".toUri()
        ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // No browser installed; nothing else sensible to do from here.
        }
    }

    // IMP-013: the permission/AppOps/PackageManager binder checks run
    // on IO, not the main thread. StateFlow values are thread-safe to
    // publish from any dispatcher.
    private fun checkPermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            _hasUsagePermission.value = PermissionUtils.hasUsageStatsPermission(context)
            _isBatteryOptimizationDisabled.value = checkBatteryOptimization()
            _isAutoStartAvailable.value =
                AutoStartPermissionUtils.isAutoStartPermissionAvailable(context)
        }
    }

    private fun checkBatteryOptimization(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    private fun requestDisableBatteryOptimization() {
        try {
            val intent = Intent().apply {
                action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                data = "package:${context.packageName}".toUri()
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            // Fallback to generic settings if direct request fails
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }
}
