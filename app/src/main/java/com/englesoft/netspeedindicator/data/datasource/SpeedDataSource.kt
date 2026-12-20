package com.englesoft.netspeedindicator.data.datasource

import android.net.TrafficStats
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Data source for real-time speed monitoring
 * Uses Android TrafficStats API to track network bytes
 *
 * IMP-010: timing uses [SystemClock.elapsedRealtime] (immune to
 * wall-clock jumps) with a fixed-rate deadline loop, so the period
 * is [intervalMs] regardless of per-tick work time (no drift from
 * `delay(intervalMs)` after the work).
 */
@Singleton
class SpeedDataSource @Inject constructor() {

    // Triple(downloadBps, uploadBps, measuredElapsedMs): consumers need the
    // period to turn a rate back into bytes (T03-BUG-003).
    fun observeSpeed(intervalMs: Long = 1000L): Flow<Triple<Long, Long, Long>> = flow {
        var lastRxBytes = TrafficStats.getTotalRxBytes()
        var lastTxBytes = TrafficStats.getTotalTxBytes()
        var lastElapsedMs = SystemClock.elapsedRealtime()
        var nextDeadlineMs = lastElapsedMs + intervalMs

        while (true) {
            val remainingMs = nextDeadlineMs - SystemClock.elapsedRealtime()
            if (remainingMs > 0) {
                delay(remainingMs)
            }

            val currentRxBytes = TrafficStats.getTotalRxBytes()
            val currentTxBytes = TrafficStats.getTotalTxBytes()
            val currentElapsedMs = SystemClock.elapsedRealtime()

            // Calculate delta; TrafficStats UNSUPPORTED is -1, so a -1 -> valid
            // transition must not count the whole boot total as one second.
            var rxDelta = if (lastRxBytes < 0 || currentRxBytes < 0) 0 else currentRxBytes - lastRxBytes
            var txDelta = if (lastTxBytes < 0 || currentTxBytes < 0) 0 else currentTxBytes - lastTxBytes
            val timeDeltaMs = currentElapsedMs - lastElapsedMs

            // Handle counter reset (e.g., reboot or overflow)
            if (rxDelta < 0) rxDelta = currentRxBytes
            if (txDelta < 0) txDelta = currentTxBytes

            // Calculate bytes per second
            val downloadSpeed = if (timeDeltaMs > 0) {
                (rxDelta * 1000) / timeDeltaMs
            } else {
                0L
            }

            val uploadSpeed = if (timeDeltaMs > 0) {
                (txDelta * 1000) / timeDeltaMs
            } else {
                0L
            }

            // Update last values
            lastRxBytes = currentRxBytes
            lastTxBytes = currentTxBytes
            lastElapsedMs = currentElapsedMs

            // Fixed-rate schedule: advance by one interval from the
            // previous deadline; if the loop fell behind (slow tick),
            // resync instead of emitting a burst to catch up.
            nextDeadlineMs += intervalMs
            if (nextDeadlineMs <= currentElapsedMs) {
                nextDeadlineMs = currentElapsedMs + intervalMs
            }

            // Emit speed (download, upload) in bytes/sec with its period
            emit(
                Triple(
                    downloadSpeed.coerceAtLeast(0),
                    uploadSpeed.coerceAtLeast(0),
                    timeDeltaMs.coerceAtLeast(0)
                )
            )
        }
    }
}
