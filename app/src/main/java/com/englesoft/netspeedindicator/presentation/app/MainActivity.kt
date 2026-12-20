package com.englesoft.netspeedindicator.presentation.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.navigation.compose.rememberNavController
import com.englesoft.netspeedindicator.core.service.SpeedMonitorService
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.presentation.navigation.AppNavigation
import com.englesoft.netspeedindicator.presentation.navigation.ScreenRoute
import com.englesoft.netspeedindicator.presentation.theme.NetSpeedIndicatorTheme
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferenceManager: PreferenceManager

    @Inject
    lateinit var trafficStateManager: TrafficStateManager

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        // Handle permission result if needed
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Start monitoring service automatically, but only when it is
        // not already running (IMP-013) and the user has not explicitly
        // stopped it (testing report 4.4: service_enabled=false keeps
        // monitoring off across relaunches until the Home power icon
        // turns it back on).
        lifecycleScope.launch {
            val enabled = preferenceManager.serviceEnabled.first()
            if (enabled && !trafficStateManager.isServiceRunning.value) {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, SpeedMonitorService::class.java)
                )
            }
        }

        // Request notification permission for Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val appTheme by preferenceManager.appTheme.collectAsStateWithLifecycle(initialValue = 0)
            val dynamicColor by preferenceManager.dynamicColor.collectAsStateWithLifecycle(initialValue = true)

            val darkTheme = when (appTheme) {
                1 -> false // Light
                2 -> true  // Dark
                else -> isSystemInDarkTheme() // System
            }

            NetSpeedIndicatorTheme(
                darkTheme = darkTheme,
                dynamicColor = dynamicColor
            ) {
                AppNavigation(
                    navController = rememberNavController(),
                    initialRoute = ScreenRoute.Main
                )
            }
        }
    }
}