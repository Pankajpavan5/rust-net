package com.englesoft.netspeedindicator.core.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.usecase.GetCurrentSpeedUseCase
import com.englesoft.netspeedindicator.domain.usecase.GetDailyUsageUseCase
import com.englesoft.netspeedindicator.domain.usecase.SaveUsageUseCase
import com.englesoft.netspeedindicator.core.util.FormatUtils
import com.englesoft.netspeedindicator.core.util.NotificationHelper
import com.englesoft.netspeedindicator.core.util.RustBridge
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/**
 * Foreground service for real-time speed monitoring
 * Runs continuously and updates notification every second
 */
@AndroidEntryPoint
class SpeedMonitorService : Service() {

    companion object {
        private const val TAG = "SpeedMonitorService"
    }

    @Inject
    lateinit var getCurrentSpeedUseCase: GetCurrentSpeedUseCase

    @Inject
    lateinit var getDailyUsageUseCase: GetDailyUsageUseCase

    @Inject
    lateinit var saveUsageUseCase: SaveUsageUseCase

    @Inject
    lateinit var trafficStateManager: TrafficStateManager

    @Inject
    lateinit var preferenceManager: PreferenceManager

    private val serviceScope = CoroutineScope(Dispatchers.Default + Job())
    private var monitoringJob: Job? = null
    private var foregroundStarted = false
    private var screenOn = true

    // Screen off: stop TrafficStats polling entirely (job cancelled, not
    // just ignored). Screen on / network back: restart, which reseeds the
    // speed baseline and refreshes today's base from system stats.
    // shortcut: status-bar visibility is not observable from a background
    // service without an overlay window; upgrade only if that appears.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    pauseMonitoring()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    resumeMonitoringIfForeground()
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            resumeMonitoringIfForeground()
        }

        override fun onLost(network: Network) {
            // Default-network handover fires onAvailable(new) then onLost(old)
            // while still connected; only go idle when no default network remains.
            if (connectivityManager.activeNetwork == null) {
                pauseMonitoring(removeNotification = true)
            }
        }
    }

    private fun pauseMonitoring(removeNotification: Boolean = false) {
        monitoringJob?.cancel()
        monitoringJob = null
        trafficStateManager.updateSpeed(SpeedInfo())
        // Last reliable persistence point before likely LMK; snapshot now so a
        // fast resume cannot reset it (loadTodayUsage also saves before reset).
        val snapshot = currentUsageSnapshot()
        snapshot?.let { serviceScope.launch { saveUsageUseCase(it) } }
        if (removeNotification) {
            // A foreground service's notification must stay posted while foreground;
            // show idle zeros instead of cancelling it.
            val mobileTotal = (snapshot?.mobileRxBytes ?: 0L) + (snapshot?.mobileTxBytes ?: 0L)
            val wifiTotal = (snapshot?.wifiRxBytes ?: 0L) + (snapshot?.wifiTxBytes ?: 0L)
            notificationManager.notify(
                NotificationHelper.NOTIFICATION_ID,
                NotificationHelper.buildNotification(
                    this, "0 B/s", null, "0 B/s",
                    RustBridge.formatBytes(mobileTotal),
                    RustBridge.formatBytes(wifiTotal),
                    "", "0"
                )
            )
        }
    }

    private fun resumeMonitoringIfForeground() {
        if (foregroundStarted && screenOn && monitoringJob?.isActive != true) {
            startMonitoring()
        }
    }
    private var showOnLockScreen = true
    private var showUploadSpeed = false
    private var pollingIntervalMs = 1000L

    // Session tracking
    private var sessionRxBytes = 0L
    private var sessionTxBytes = 0L

    private var sessionWifiRxBytes = 0L
    private var sessionWifiTxBytes = 0L
    private var sessionMobileRxBytes = 0L
    private var sessionMobileTxBytes = 0L

    // Base usage loaded from DB (primitives only; no UI/domain object graph)
    private var hasBaseUsage = false
    private var baseDate = ""
    private var baseWifiRxBytes = 0L
    private var baseWifiTxBytes = 0L
    private var baseMobileRxBytes = 0L
    private var baseMobileTxBytes = 0L

    // System Services
    private lateinit var notificationManager: NotificationManager
    private lateinit var connectivityManager: ConnectivityManager

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createNotificationChannel(this)
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        trafficStateManager.setServiceRunning(true)
        // Service may start (boot/restart) while screen is already off and
        // never receive ACTION_SCREEN_OFF; sync initial state instead.
        screenOn = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        connectivityManager.registerDefaultNetworkCallback(networkCallback)

        // Observe lock screen preference
        serviceScope.launch {
            preferenceManager.lockScreenNotification.collect {
                showOnLockScreen = it
            }
        }

        // Observe upload speed preference
        serviceScope.launch {
            preferenceManager.showUploadSpeed.collect {
                showUploadSpeed = it
            }
        }

        // Observe polling interval; a change restarts polling at the new
        // rate (startMonitoring saves the session snapshot before rebasing).
        serviceScope.launch {
            preferenceManager.pollingIntervalMs.collect { intervalMs ->
                if (intervalMs != pollingIntervalMs) {
                    pollingIntervalMs = intervalMs
                    if (foregroundStarted && screenOn && monitoringJob?.isActive == true) {
                        startMonitoring()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationHelper.buildNotification(
            this,
            "0 B/s",
            null,
            "0 B/s",
            "0 B",
            "0 B",
            "",
            ""
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_ID, notification)
        }

        foregroundStarted = true

        // Avoid resetting session/peak counters if monitoring is already active
        // (onStartCommand can fire again from a redundant startService() call, e.g. on Activity recreation)
        // Respect idle gates: screen-off or no-network starts resume via receiver/callback.
        if (screenOn && connectivityManager.activeNetwork != null && monitoringJob?.isActive != true) {
            startMonitoring()
        }

        return START_STICKY
    }

    private fun startMonitoring() {
        monitoringJob?.cancel()
        val intervalMs = pollingIntervalMs
        // Session counters add bytes/sec per sample; scale by the poll
        // interval so a 2s/3s poll does not undercount usage 2-3x.
        val intervalSec = intervalMs / 1000

        monitoringJob = serviceScope.launch {
            // Load today's usage from DB
            loadTodayUsage()

            // Start speed monitoring
            getCurrentSpeedUseCase(intervalMs)
                .catch { e ->
                    Log.e(TAG, "Speed monitoring stream failed", e)
                }
                .collect { speed ->
                    // 1. Update State Manager for Speed
                    trafficStateManager.updateSpeed(speed)

                    // Date rolled over while running: loadTodayUsage persists
                    // yesterday's base+session, then loads today's base.
                    val todayStr = LocalDate.now()
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                    if (hasBaseUsage && todayStr != baseDate) {
                        loadTodayUsage()
                    }

                    // 2. Attribute usage to network type
                    val isWifi = isWifiConnected()

                    // Increment session counters (bytes = bytes/sec x interval)
                    val rxBytes = speed.downloadBytesPerSecond * intervalSec
                    val txBytes = speed.uploadBytesPerSecond * intervalSec
                    sessionRxBytes += rxBytes
                    sessionTxBytes += txBytes

                    if (isWifi) {
                        sessionWifiRxBytes += rxBytes
                        sessionWifiTxBytes += txBytes
                    } else {
                        sessionMobileRxBytes += rxBytes
                        sessionMobileTxBytes += txBytes
                    }

                    // 3. Create Live Usage Model
                    // Base + Session
                    val liveUsage = UsageInfo(
                        date = if (hasBaseUsage) baseDate else LocalDate.now()
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                        wifiRxBytes = baseWifiRxBytes + sessionWifiRxBytes,
                        wifiTxBytes = baseWifiTxBytes + sessionWifiTxBytes,
                        mobileRxBytes = baseMobileRxBytes + sessionMobileRxBytes,
                        mobileTxBytes = baseMobileTxBytes + sessionMobileTxBytes
                    )

                    // 4. Update State Manager for Usage (Syncs UI)
                    trafficStateManager.updateDailyUsage(liveUsage)

                    // 5. Format strings for Notification (Rust core via JNI bridge)
                    val totalSpeedStr = RustBridge.formatSpeed(speed.totalBytesPerSecond)
                    val downloadSpeedStr = RustBridge.formatSpeed(speed.downloadBytesPerSecond)
                    val uploadSpeedStr =
                        if (showUploadSpeed) RustBridge.formatSpeed(speed.uploadBytesPerSecond) else null

                    val mobileUsageTotal = liveUsage.mobileRxBytes + liveUsage.mobileTxBytes
                    val wifiUsageTotal = liveUsage.wifiRxBytes + liveUsage.wifiTxBytes

                    val mobileUsageStr = RustBridge.formatBytes(mobileUsageTotal)
                    val wifiUsageStr = RustBridge.formatBytes(wifiUsageTotal)

                    // Format for Status Bar Icon (Compact)
                    val speedValue = RustBridge.formatSpeedValue(speed.totalBytesPerSecond)
                    val speedUnit = RustBridge.formatSpeedUnit(speed.totalBytesPerSecond)

                    val signalStrength = getSignalStrength()

                    // 6. Update Notification (Use notify, NOT startForeground repeatedly)
                    val notification = NotificationHelper.buildNotification(
                        this@SpeedMonitorService,
                        downloadSpeedStr,
                        uploadSpeedStr,
                        totalSpeedStr,
                        mobileUsageStr,
                        wifiUsageStr,
                        signalStrength,
                        speedValue,
                        speedUnit
                    )
                    notification.visibility =
                        if (showOnLockScreen) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET
                    notificationManager.notify(NotificationHelper.NOTIFICATION_ID, notification)
                }
        }
        // No periodic Room writes: today's base refreshes from system
        // stats on each start/resume, live delta stays in memory, and
        // saveCurrentUsage() runs once from onDestroy. History loads
        // also sync from NetworkStatsManager on demand.
    }

    private suspend fun loadTodayUsage() {
        // Persist delta since last load before the session reset below; without
        // usage permission Room is the only source, so resumes would discard it.
        saveCurrentUsage()
        val todayStr = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        val loaded = getDailyUsageUseCase.getByDate(todayStr)
        baseDate = loaded?.date ?: todayStr
        baseWifiRxBytes = loaded?.wifiRxBytes ?: 0L
        baseWifiTxBytes = loaded?.wifiTxBytes ?: 0L
        baseMobileRxBytes = loaded?.mobileRxBytes ?: 0L
        baseMobileTxBytes = loaded?.mobileTxBytes ?: 0L
        hasBaseUsage = true
        // Reset session counters on load/reload
        sessionRxBytes = 0L
        sessionTxBytes = 0L
        sessionWifiRxBytes = 0L
        sessionWifiTxBytes = 0L
        sessionMobileRxBytes = 0L
        sessionMobileTxBytes = 0L
    }

    private fun currentUsageSnapshot(): UsageInfo? {
        // Do not save if base usage is not loaded yet
        if (!hasBaseUsage) return null

        // Create current total model (Base + Session)
        return UsageInfo(
            date = baseDate,
            wifiRxBytes = baseWifiRxBytes + sessionWifiRxBytes,
            wifiTxBytes = baseWifiTxBytes + sessionWifiTxBytes,
            mobileRxBytes = baseMobileRxBytes + sessionMobileRxBytes,
            mobileTxBytes = baseMobileTxBytes + sessionMobileTxBytes
        )
    }

    private suspend fun saveCurrentUsage() {
        // We do NOT reset session counters here to avoid race conditions with the collector
        // Save to DB (Overwrite existing record for this date)
        currentUsageSnapshot()?.let { saveUsageUseCase(it) }

        // Note: We do NOT update the base snapshot to currentTotalUsage and reset session.
        // We keep the base snapshot at start and session as "delta since start".
        // This is thread-safe(r) because only the collector writes to session counters.
    }

    private fun isWifiConnected(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun getSignalStrength(): String {
        try {
            if (isWifiConnected()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android 12+ - Use ConnectivityManager
                    val network = connectivityManager.activeNetwork
                    val networkCapabilities = connectivityManager.getNetworkCapabilities(network)

                    if (networkCapabilities != null && networkCapabilities.hasTransport(
                            NetworkCapabilities.TRANSPORT_WIFI
                        )
                    ) {
                        val wifiInfo = networkCapabilities.transportInfo as? WifiInfo
                        wifiInfo?.let {
                            val rssi = it.rssi
                            val percentage = calculatePercentage(rssi)
                            return "$percentage%"
                        }
                    }
                } else {
                    // Below Android 12 - Use WifiManager
                    @Suppress("DEPRECATION")
                    val wifiManager =
                        applicationContext.getSystemService(WIFI_SERVICE) as WifiManager

                    @Suppress("DEPRECATION")
                    val info = wifiManager.connectionInfo
                    val rssi = info.rssi
                    val percentage = calculatePercentage(rssi)
                    return "$percentage%"
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read signal strength", e)
        }
        return ""
    }

    private fun calculatePercentage(rssi: Int): Int {
        return when {
            rssi >= -50 -> 100
            rssi >= -60 -> 80 + ((rssi + 60) * 2)
            rssi >= -70 -> 60 + ((rssi + 70) * 2)
            rssi >= -80 -> 40 + ((rssi + 80) * 2)
            rssi >= -90 -> 20 + ((rssi + 90) * 2)
            else -> maxOf(0, 100 + rssi)
        }.coerceIn(0, 100)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val restartServiceIntent =
            Intent(applicationContext, SpeedMonitorService::class.java).also {
                it.setPackage(packageName)
            }
        val restartServicePendingIntent = PendingIntent.getService(
            this,
            1,
            restartServiceIntent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmService =
            applicationContext.getSystemService(ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (alarmService.canScheduleExactAlarms()) {
                alarmService.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 1000,
                    restartServicePendingIntent
                )
            } else {
                alarmService.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 1000,
                    restartServicePendingIntent
                )
            }
        } else {
            alarmService.setExact(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1000,
                restartServicePendingIntent
            )
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()

        foregroundStarted = false
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
            // Not registered (onCreate did not finish); nothing to undo.
        }
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: IllegalArgumentException) {
            // Not registered (onCreate did not finish); nothing to undo.
        }
        monitoringJob?.cancel()

        // Final save must finish before teardown; a detached launch races process exit.
        runBlocking {
            monitoringJob?.join()
            saveCurrentUsage()
            trafficStateManager.setServiceRunning(false)
        }

        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
