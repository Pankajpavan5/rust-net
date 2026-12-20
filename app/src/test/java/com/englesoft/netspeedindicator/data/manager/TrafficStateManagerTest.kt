package com.englesoft.netspeedindicator.data.manager

import com.englesoft.netspeedindicator.MainDispatcherRule
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrafficStateManagerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var manager: TrafficStateManager

    @Before
    fun setUp() {
        manager = TrafficStateManager()
    }

    @Test
    fun `initial state has default values`() = runTest {
        val collectJob = launch { manager.speed.collect {} }

        assertEquals(0L, manager.speed.value.downloadBytesPerSecond)
        assertEquals(0L, manager.speed.value.uploadBytesPerSecond)
        assertEquals(0L, manager.speed.value.totalBytesPerSecond)
        assertEquals(0L, manager.dailyUsage.value.wifiRxBytes)
        assertEquals(0L, manager.dailyUsage.value.wifiTxBytes)
        assertEquals(0L, manager.dailyUsage.value.mobileRxBytes)
        assertEquals(0L, manager.dailyUsage.value.mobileTxBytes)
        assertFalse(manager.isServiceRunning.value)
        assertEquals(0L, manager.peakSpeedBytesPerSecond.value)
        assertEquals(0L, manager.monitoringStartElapsedRealtime.value)

        collectJob.cancel()
    }

    @Test
    fun `updateSpeed updates speed and tracks peak`() = runTest {
        val collectJob = launch { manager.speed.collect {} }
        advanceUntilIdle()

        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 100L))
        assertEquals(100L, manager.speed.value.totalBytesPerSecond)
        assertEquals(100L, manager.peakSpeedBytesPerSecond.value)

        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 50L))
        assertEquals(50L, manager.speed.value.totalBytesPerSecond)
        assertEquals(100L, manager.peakSpeedBytesPerSecond.value)

        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 200L))
        assertEquals(200L, manager.speed.value.totalBytesPerSecond)
        assertEquals(200L, manager.peakSpeedBytesPerSecond.value)

        collectJob.cancel()
    }

    @Test
    fun `updateDailyUsage updates daily usage`() = runTest {
        val collectJob = launch { manager.dailyUsage.collect {} }
        advanceUntilIdle()

        val usage = UsageInfo(date = "2024-01-01", wifiRxBytes = 1000L)
        manager.updateDailyUsage(usage)

        assertEquals(usage, manager.dailyUsage.value)

        collectJob.cancel()
    }

    @Test
    fun `setServiceRunning alone does not stamp the session (BUG-013)`() = runTest {
        val collectJob = launch { manager.isServiceRunning.collect {} }

        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 500L))
        assertEquals(500L, manager.peakSpeedBytesPerSecond.value)

        manager.setServiceRunning(true)
        assertTrue(manager.isServiceRunning.value)
        // Peak/start are stamped only on the active transition.
        assertEquals(500L, manager.peakSpeedBytesPerSecond.value)
        assertEquals(0L, manager.monitoringStartElapsedRealtime.value)

        collectJob.cancel()
    }

    @Test
    fun `updateSpeed without subscribers tracks peak but does not publish`() = runTest {
        // No collector on `speed`: publishing is skipped, peak still tracks.
        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 700L))
        assertEquals(0L, manager.speed.value.totalBytesPerSecond)
        assertEquals(700L, manager.peakSpeedBytesPerSecond.value)

        manager.updateDailyUsage(UsageInfo(date = "2024-01-01", wifiRxBytes = 5L))
        assertEquals(0L, manager.dailyUsage.value.wifiRxBytes)
    }

    @Test
    fun `beginMonitoringSession stamps start and keeps peak`() = runTest {
        val collectJob = launch { manager.isServiceRunning.collect {} }

        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 500L))
        manager.beginMonitoringSession()
        assertEquals(500L, manager.peakSpeedBytesPerSecond.value)
        assertTrue(manager.monitoringStartElapsedRealtime.value > 0L)

        manager.endMonitoringSession()
        assertEquals(0L, manager.monitoringStartElapsedRealtime.value)

        collectJob.cancel()
    }

    @Test
    fun `setServiceRunning false ends the session and resets peak`() = runTest {
        val collectJob = launch { manager.isServiceRunning.collect {} }

        manager.setServiceRunning(true)
        manager.updateSpeed(SpeedInfo(totalBytesPerSecond = 300L))
        assertEquals(300L, manager.peakSpeedBytesPerSecond.value)

        manager.setServiceRunning(false)
        assertFalse(manager.isServiceRunning.value)
        assertEquals(0L, manager.peakSpeedBytesPerSecond.value)

        collectJob.cancel()
    }
}
