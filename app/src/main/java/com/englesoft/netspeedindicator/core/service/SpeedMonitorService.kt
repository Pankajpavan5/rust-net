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
import com.englesoft.netspeedindicator.core.util.NotificationHelper
import com.englesoft.netspeedindicator.core.util.RustBridge
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.repository.SpeedRepository
import com.englesoft.netspeedindicator.domain.repository.UsageRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/**
 * Foreground service for real-time speed monitoring
 * Runs continuously and updates notification every second
 *
 * Concurrency (BUG-008/BUG-009): [lifecycleMutex] serializes every
 * start/pause transition (check + cancelAndJoin + assign is atomic,
 * so concurrent resumes cannot orphan a collector), and [stateMutex]
 * serializes counter mutations, snapshots and saves (so a snapshot
 * never straddles a tick or a session reset, and saves land in
 * capture order). The collector holds [stateMutex] only around the
 * mutation/snapshot; formatting and notification work use the
 * immutable snapshot outside the lock.
 */
@AndroidEntryPoint
class SpeedMonitorService : Service() {

    companion object {
        private const val TAG = "SpeedMonitorService"

        // IMP-007: hoisted formatters (thread-safe, immutable).
        private val DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd")

        // IMP-007: signal strength is throttled to at most one read
        // per 5 s; the cached string is reused between reads.
        private const val SIGNAL_REFRESH_MS = 5_000L
        private const val FINAL_SAVE_TIMEOUT_MS = 2_000L

        // T03-BUG-014: bound the unsaved window so a process kill loses at
        // most this much Room-only usage.
        private const val PERIODIC_SAVE_INTERVAL_MS = 60_000L
    }

    // IMP-021: the 1-line delegate use cases were inlined; the
    // repositories are injected directly.
    @Inject
    lateinit var speedRepository: SpeedRepository

    @Inject
    lateinit var usageRepository: UsageRepository

    @Inject
    lateinit var trafficStateManager: TrafficStateManager

    @Inject
    lateinit var preferenceManager: PreferenceManager

    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val lifecycleMutex = Mutex()
    private val stateMutex = Mutex()

    @Volatile
    private var monitoringJob: Job? = null

    @Volatile
    private var foregroundStarted = false

    @Volatile
    private var screenOn = true

    @Volatile
    private var showOnLockScreen = true

    @Volatile
    private var showUploadSpeed = false

    private enum class TransportKind { WIFI, CELLULAR, OTHER }

    // Screen off: stop TrafficStats polling entirely (job cancelled and
    // joined, not just ignored). Screen on / network back: restart,
    // which reseeds the speed baseline and refreshes today's base
    // from system stats.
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
                    evaluateNetwork()
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = evaluateNetwork()

        override fun onLost(network: Network) = evaluateNetwork()

        // Same default-network object can change transports without an
        // available/lost event (T03-BUG-023).
        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) = evaluateNetwork()
    }

    /**
     * T03-BUG-023: poll only while the default network has WiFi, cellular
     * or Ethernet (the user ruling: stop when there is no internet
     * transport, not when the transport is merely uncountable).
     * Handover fires available(new) then lost(old), so both branches
     * re-evaluate instead of trusting one event.
     */
    private fun evaluateNetwork() {
        if (hasInternetTransport()) {
            resumeMonitoringIfForeground()
        } else if (monitoringJob?.isActive == true) {
            pauseMonitoring(removeNotification = true)
        }
    }

    private fun hasInternetTransport(): Boolean {
        val capabilities = activeCapabilities() ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /**
     * Stops the collector, joins it, then saves an ordered snapshot.
     * Runs as one lifecycle-serialized transition: no detached save
     * launch, no mid-tick mutation after the reset (BUG-009).
     */
    private fun pauseMonitoring(removeNotification: Boolean = false) {
        serviceScope.launch {
            lifecycleMutex.withLock {
                val oldJob = stateMutex.withLock {
                    monitoringJob.also { monitoringJob = null }
                }
                oldJob?.cancelAndJoin()
                trafficStateManager.updateSpeed(SpeedInfo())
                trafficStateManager.endMonitoringSession()
                val snapshot = stateMutex.withLock {
                    val snap = currentUsageSnapshotLocked()
                    if (snap != null) usageRepository.saveUsage(snap)
                    snap
                }
                if (removeNotification) {
                    postIdleNotification(snapshot)
                }
            }
        }
    }

    private fun resumeMonitoringIfForeground() {
        serviceScope.launch {
            lifecycleMutex.withLock {
                if (foregroundStarted && screenOn &&
                    monitoringJob?.isActive != true
                ) {
                    startMonitoringLocked()
                }
            }
        }
    }

    /** Caller must hold [lifecycleMutex]. Joins the old collector before starting the new one. */
    private suspend fun startMonitoringLocked() {
        val oldJob = stateMutex.withLock {
            monitoringJob.also { monitoringJob = null }
        }
        oldJob?.cancelAndJoin()
        val job = serviceScope.launch { runMonitoringLoop() }
        stateMutex.withLock { monitoringJob = job }
    }

    // ----- Session / base usage state (guarded by stateMutex) -----

    private var sessionWifiRxBytes = 0L
    private var sessionWifiTxBytes = 0L
    private var sessionMobileRxBytes = 0L
    private var sessionMobileTxBytes = 0L

    // T03-BUG-014: elapsedRealtime of the last periodic save (stateMutex).
    private var lastPeriodicSaveElapsedMs = 0L

    // Base usage loaded from DB (primitives only; no UI/domain object graph)
    private var hasBaseUsage = false
    private var baseDate = ""
    private var baseWifiRxBytes = 0L
    private var baseWifiTxBytes = 0L
    private var baseMobileRxBytes = 0L
    private var baseMobileTxBytes = 0L

    // IMP-007: today's date string cached per day instead of
    // rebuilding a formatter and re-formatting every tick. Only
    // touched under stateMutex (collector tick / load).
    private var cachedToday: LocalDate? = null
    private var cachedTodayStr = ""

    private fun todayStringLocked(): String {
        val today = LocalDate.now()
        if (today != cachedToday) {
            cachedToday = today
            cachedTodayStr = today.format(DATE_FORMATTER)
        }
        return cachedTodayStr
    }

    // ----- Notification de-duplication (IMP-009) -----

    private val notificationKeyLock = Any()
    private var lastNotificationKey: String? = null

    /** Applies lock-screen visibility on BOTH active and idle paths (BUG-010). */
    private fun postNotification(notification: Notification, key: String) {
        notification.visibility =
            if (showOnLockScreen) Notification.VISIBILITY_PUBLIC
            else Notification.VISIBILITY_SECRET
        val changed = synchronized(notificationKeyLock) {
            if (lastNotificationKey == key) {
                false
            } else {
                lastNotificationKey = key
                true
            }
        }
        if (changed) {
            notificationManager.notify(NotificationHelper.NOTIFICATION_ID, notification)
        }
    }

    private fun isDuplicateNotification(key: String): Boolean =
        synchronized(notificationKeyLock) { lastNotificationKey == key }

    private fun postIdleNotification(snapshot: UsageInfo?) {
        // A foreground service's notification must stay posted while
        // foreground; show idle zeros instead of cancelling it.
        val mobileTotal = (snapshot?.mobileRxBytes ?: 0L) + (snapshot?.mobileTxBytes ?: 0L)
        val wifiTotal = (snapshot?.wifiRxBytes ?: 0L) + (snapshot?.wifiTxBytes ?: 0L)
        val key = listOf("idle", mobileTotal, wifiTotal, showOnLockScreen).joinToString("\u0001")
        if (isDuplicateNotification(key)) return
        val notification = NotificationHelper.buildNotification(
            this, "0 B/s", null, "0 B/s",
            RustBridge.formatBytes(mobileTotal),
            RustBridge.formatBytes(wifiTotal),
            "", "0", "B/s"
        )
        postNotification(notification, key)
    }

    // System Services
    private lateinit var notificationManager: NotificationManager
    private lateinit var connectivityManager: ConnectivityManager

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createNotificationChannel(this)
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        // BUG-013: this only records that the service exists; the
        // session clock/peak are stamped by beginMonitoringSession()
        // on the active transition in runMonitoringLoop().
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
            "0",
            "B/s"
        )
        // T03-BUG-015: startForeground bypasses postNotification, so apply
        // its visibility here and invalidate the dedupe key; otherwise the
        // next identical tick is skipped and these zeros persist.
        notification.visibility =
            if (showOnLockScreen) Notification.VISIBILITY_PUBLIC
            else Notification.VISIBILITY_SECRET
        synchronized(notificationKeyLock) { lastNotificationKey = null }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                // Below 34 the manifest's specialUse type is what counts;
                // untyped avoids requesting a type the manifest lacks.
                startForeground(NotificationHelper.NOTIFICATION_ID, notification)
            }
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException on a background
            // restart (intent == null): stop cleanly instead of crashing.
            Log.w(TAG, "Cannot enter foreground (intent=$intent); stopping", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        foregroundStarted = true

        // Avoid resetting session/peak counters if monitoring is already
        // active (onStartCommand can fire again from a redundant
        // startService() call, e.g. on Activity recreation). Respect
        // idle gates: screen-off or no-network starts resume via
        // receiver/callback.
        if (screenOn && hasInternetTransport()) {
            resumeMonitoringIfForeground()
        }

        return START_STICKY
    }

    /**
     * BUG-007: Android 15+ caps dataSync FGS at 6h/24h. Persist an
     * ordered snapshot and stop promptly instead of letting the
     * system kill the service with a RemoteServiceException.
     * (Harmless no-op path under specialUse, which has no such cap.)
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout (type=$fgsType); saving and stopping")
        serviceScope.launch {
            lifecycleMutex.withLock {
                val oldJob = stateMutex.withLock {
                    monitoringJob.also { monitoringJob = null }
                }
                oldJob?.cancelAndJoin()
                stateMutex.withLock {
                    currentUsageSnapshotLocked()?.let { usageRepository.saveUsage(it) }
                }
                trafficStateManager.updateSpeed(SpeedInfo())
                trafficStateManager.endMonitoringSession()
            }
        }
        stopSelf(startId)
    }

    private suspend fun runMonitoringLoop() {
        // Load today's usage from DB (persists the previous delta and
        // resets the session counters under stateMutex).
        loadTodayUsage()
        // BUG-013: stamp the session clock only now, on this active
        // transition — onCreate/boot/screen-off idle time never counts.
        trafficStateManager.beginMonitoringSession()

        speedRepository.observeSpeed()
            // T03-BUG-016: a stream failure used to end monitoring until the
            // next wake/network/start event. Retry with capped backoff; the
            // datasource reseeds its baseline on every restart.
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) return@retryWhen false
                Log.e(TAG, "Speed monitoring stream failed; retrying", cause)
                val backoffMs = (1_000L shl attempt.coerceAtMost(5L).toInt())
                    .coerceAtMost(30_000L)
                delay(backoffMs)
                true
            }
            .catch { e ->
                Log.e(TAG, "Speed monitoring stream failed", e)
            }
            // T03-BUG-030: callback-only gating can stick open — onLost may
            // read a still-current activeNetwork (old/IMS network), after
            // which no further callback fires even with no default network.
            // Re-check per tick so polling stops within one interval.
            .takeWhile { hasInternetTransport() }
            .collect { speed -> onSpeedSample(speed) }

        // takeWhile ended the flow because the transport went away (the
        // normal completion path otherwise never returns here).
        if (!hasInternetTransport()) {
            pauseMonitoring(removeNotification = true)
        }
    }

    private suspend fun onSpeedSample(speed: SpeedInfo) {
        // One NetworkCapabilities snapshot per tick (IMP-007), also
        // used to classify the transport consistently (BUG-011).
        val capabilities = activeCapabilities()
        val transport = classifyTransport(capabilities)

        // 1. Mutate counters and snapshot atomically (BUG-009).
        val liveUsage = stateMutex.withLock {
            // Date rolled over while running: loadTodayUsageLocked
            // persists yesterday's base+session, then loads today's base.
            val todayStr = todayStringLocked()
            if (hasBaseUsage && todayStr != baseDate) {
                loadTodayUsageLocked()
            }

            trafficStateManager.updateSpeed(speed)

            // T03-BUG-003: the sample is a rate, so scale by the period it
            // was measured over instead of adding one second per tick.
            val elapsedMs = speed.sampleElapsedMs
            fun bytesOverPeriod(bytesPerSecond: Long): Long = bytesPerSecond * elapsedMs / 1000
            when (transport) {
                TransportKind.WIFI -> {
                    sessionWifiRxBytes += bytesOverPeriod(speed.downloadBytesPerSecond)
                    sessionWifiTxBytes += bytesOverPeriod(speed.uploadBytesPerSecond)
                }
                TransportKind.CELLULAR -> {
                    sessionMobileRxBytes += bytesOverPeriod(speed.downloadBytesPerSecond)
                    sessionMobileTxBytes += bytesOverPeriod(speed.uploadBytesPerSecond)
                }
                // Ethernet/VPN/Bluetooth/other: no usage bucket exists, so
                // this traffic is not counted at all (never misbucketed).
                TransportKind.OTHER -> Unit
            }

            val snapshot = currentUsageSnapshotLocked()
                ?: UsageInfo(date = todayStringLocked())
            // T03-BUG-014: persist periodically, not only on pause/timeout/
            // destroy, so a process kill cannot discard the whole session.
            val nowElapsedMs = SystemClock.elapsedRealtime()
            if (nowElapsedMs - lastPeriodicSaveElapsedMs >= PERIODIC_SAVE_INTERVAL_MS) {
                lastPeriodicSaveElapsedMs = nowElapsedMs
                usageRepository.saveUsage(snapshot)
            }
            snapshot
        }

        // 2. Update State Manager for Usage (Syncs UI)
        trafficStateManager.updateDailyUsage(liveUsage)

        // 3. Format strings for the notification (Rust core via JNI).
        // IMP-007/IMP-008: the total is derived from the value/unit
        // parts fetched once (no third formatSpeed(total) JNI call,
        // and no total string at all when the upload branch of the
        // title is shown).
        val totalSpeed = speed.totalBytesPerSecond
        val speedValue = RustBridge.formatSpeedValue(totalSpeed)
        val speedUnit = RustBridge.formatSpeedUnit(totalSpeed)
        val totalSpeedStr =
            if (showUploadSpeed) "" else "$speedValue $speedUnit"
        val downloadSpeedStr = RustBridge.formatSpeed(speed.downloadBytesPerSecond)
        val uploadSpeedStr =
            if (showUploadSpeed) RustBridge.formatSpeed(speed.uploadBytesPerSecond) else null

        val mobileUsageStr =
            RustBridge.formatBytes(liveUsage.mobileRxBytes + liveUsage.mobileTxBytes)
        val wifiUsageStr =
            RustBridge.formatBytes(liveUsage.wifiRxBytes + liveUsage.wifiTxBytes)

        val signalStrength = getSignalStrength(capabilities, transport)

        // 4. Post only when something visible changed (IMP-009);
        // postNotification applies visibility on this path too (BUG-010).
        val key = listOf(
            downloadSpeedStr, uploadSpeedStr.orEmpty(), totalSpeedStr,
            mobileUsageStr, wifiUsageStr, signalStrength,
            speedValue, speedUnit, showOnLockScreen.toString()
        ).joinToString("\u0001")
        if (isDuplicateNotification(key)) return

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
        postNotification(notification, key)
    }

    private suspend fun loadTodayUsage() =
        stateMutex.withLock { loadTodayUsageLocked() }

    /** Caller must hold [stateMutex]. */
    private suspend fun loadTodayUsageLocked() {
        // Persist delta since last load before the session reset below; without
        // usage permission Room is the only source, so resumes would discard it.
        val oldDate = baseDate
        currentUsageSnapshotLocked()?.let { usageRepository.saveUsage(it) }
        val todayStr = todayStringLocked()
        // T03-BUG-024: the row we just saved for a previous day is never
        // re-synced by History (it only syncs today or missing days), so
        // refresh it from NetworkStats now while we still know its date.
        if (hasBaseUsage && oldDate.isNotEmpty() && oldDate != todayStr) {
            usageRepository.getUsageByDate(oldDate)
        }
        val loaded = usageRepository.getUsageByDate(todayStr)
        baseDate = loaded?.date ?: todayStr
        baseWifiRxBytes = loaded?.wifiRxBytes ?: 0L
        baseWifiTxBytes = loaded?.wifiTxBytes ?: 0L
        baseMobileRxBytes = loaded?.mobileRxBytes ?: 0L
        baseMobileTxBytes = loaded?.mobileTxBytes ?: 0L
        hasBaseUsage = true
        // T03-BUG-014: the load itself saved; restart the periodic window.
        lastPeriodicSaveElapsedMs = SystemClock.elapsedRealtime()
        // Reset session counters on load/reload
        sessionWifiRxBytes = 0L
        sessionWifiTxBytes = 0L
        sessionMobileRxBytes = 0L
        sessionMobileTxBytes = 0L
    }

    /** Caller must hold [stateMutex]; returns a consistent Base+Session copy. */
    private fun currentUsageSnapshotLocked(): UsageInfo? {
        // Do not save if base usage is not loaded yet
        if (!hasBaseUsage) return null

        return UsageInfo(
            date = baseDate,
            wifiRxBytes = baseWifiRxBytes + sessionWifiRxBytes,
            wifiTxBytes = baseWifiTxBytes + sessionWifiTxBytes,
            mobileRxBytes = baseMobileRxBytes + sessionMobileRxBytes,
            mobileTxBytes = baseMobileTxBytes + sessionMobileTxBytes
        )
    }

    private fun activeCapabilities(): NetworkCapabilities? =
        connectivityManager.activeNetwork
            ?.let { connectivityManager.getNetworkCapabilities(it) }

    /** BUG-011: classify from the single snapshot; only WIFI/CELLULAR get buckets. */
    private fun classifyTransport(
        capabilities: NetworkCapabilities?
    ): TransportKind = when {
        capabilities == null -> TransportKind.OTHER
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            TransportKind.WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            TransportKind.CELLULAR
        else -> TransportKind.OTHER
    }

    // IMP-007: signal reads throttled; WifiManager looked up once.
    private var cachedSignal = ""
    private var lastSignalReadElapsedMs = 0L
    private var cachedWifiManager: WifiManager? = null

    @Suppress("DEPRECATION")
    private fun getSignalStrength(
        capabilities: NetworkCapabilities?,
        transport: TransportKind
    ): String {
        val now = SystemClock.elapsedRealtime()
        if (transport != TransportKind.WIFI) {
            cachedSignal = ""
            // T03-BUG-027: also clear the throttle, or a quick
            // Wi-Fi -> cellular -> Wi-Fi flap returns the cached "".
            lastSignalReadElapsedMs = now - SIGNAL_REFRESH_MS
            return ""
        }
        if (now - lastSignalReadElapsedMs < SIGNAL_REFRESH_MS) {
            return cachedSignal
        }
        lastSignalReadElapsedMs = now
        try {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wifiInfo = capabilities?.transportInfo as? WifiInfo
                wifiInfo?.let { "${calculatePercentage(it.rssi)}%" } ?: ""
            } else {
                val wifiManager = cachedWifiManager ?: run {
                    (applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager)
                        .also { cachedWifiManager = it }
                }
                wifiManager?.connectionInfo?.let {
                    "${calculatePercentage(it.rssi)}%"
                } ?: ""
            }
            cachedSignal = result
            return result
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read signal strength", e)
            cachedSignal = ""
            return ""
        }
    }

    private fun calculatePercentage(rssi: Int): Int {
        return when {
            rssi >= -50 -> 100
            rssi >= -60 -> 80 + ((rssi + 60) * 2)
            rssi >= -70 -> 60 + ((rssi + 70) * 2)
            rssi >= -80 -> 40 + ((rssi + 80) * 2)
            rssi >= -90 -> 20 + ((rssi + 90) * 2)
            // T03-BUG-026: same 2 pp/dB slope below -90 (was 100 + rssi,
            // an 11-point jump at the -90/-91 boundary).
            else -> 20 + ((rssi + 90) * 2)
        }.coerceIn(0, 100)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Do not schedule a restart alarm after the user stopped monitoring.
        if (!preferenceManager.isServiceEnabled()) {
            super.onTaskRemoved(rootIntent)
            return
        }
        val restartServiceIntent =
            Intent(applicationContext, SpeedMonitorService::class.java).also {
                it.setPackage(packageName)
            }
        // T03-BUG-013: the target is a foreground service (minSdk 28), so
        // use getForegroundService; getService misdelivers it as a plain
        // background start on Android 12+.
        val restartServicePendingIntent = PendingIntent.getForegroundService(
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
                // No exact-alarm permission declared: accept inexact
                // delivery. The restart is best-effort either way.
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

        // BUG-012: never runBlocking{join()} on the main thread (the
        // collector may be blocked in a binder call that cancel()
        // cannot interrupt -> teardown ANR). Cancel, then do a
        // bounded ordered snapshot+save on serviceScope; the scope
        // is cancelled only after that final write completes.
        val jobToStop = monitoringJob
        jobToStop?.cancel()
        serviceScope.launch {
            try {
                withTimeoutOrNull(FINAL_SAVE_TIMEOUT_MS) { jobToStop?.join() }
                lifecycleMutex.withLock {
                    stateMutex.withLock { monitoringJob = null }
                    trafficStateManager.updateSpeed(SpeedInfo())
                    val snapshot = stateMutex.withLock { currentUsageSnapshotLocked() }
                    if (snapshot != null) usageRepository.saveUsage(snapshot)
                    trafficStateManager.setServiceRunning(false)
                    trafficStateManager.endMonitoringSession()
                }
            } finally {
                serviceScope.cancel()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
