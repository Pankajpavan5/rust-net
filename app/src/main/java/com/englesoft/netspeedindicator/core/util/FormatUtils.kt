package com.englesoft.netspeedindicator.core.util

import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/**
 * Utility functions for formatting bytes and speeds
 */
object FormatUtils {

    /**
     * Format speed (bytes per second) to human-readable string
     * @param bytesPerSecond Speed in bytes per second
     * @return Formatted string (e.g., "2.1 MB/s", "480 KB/s", "5 Mbps")
     */
    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "0 B/s"
        if (bytesPerSecond < 1024) return "$bytesPerSecond B/s"

        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s", "TB/s")
        val digitGroups = (log10(bytesPerSecond.toDouble()) / log10(1024.0)).toInt()
            .coerceAtMost(units.lastIndex)

        val value = bytesPerSecond / 1024.0.pow(digitGroups.toDouble())
        return String.format(Locale.US, "%.1f %s", value, units[digitGroups])
    }

    /**
     * Format speed - returns only the numeric value part
     */
    fun formatSpeedValue(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "0"
        if (bytesPerSecond < 1024) return "$bytesPerSecond"

        val digitGroups = (log10(bytesPerSecond.toDouble()) / log10(1024.0)).toInt()
        val value = bytesPerSecond / 1024.0.pow(digitGroups.toDouble())
        return String.format(Locale.US, "%.1f", value)
    }

    /**
     * Format speed - returns only the unit part
     */
    fun formatSpeedUnit(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "B/s"
        if (bytesPerSecond < 1024) return "B/s"

        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s", "TB/s")
        val digitGroups = (log10(bytesPerSecond.toDouble()) / log10(1024.0)).toInt()
            .coerceAtMost(units.lastIndex)
        return units[digitGroups]
    }

    /**
     * Format bytes - returns only the numeric value part
     */
    fun formatBytesValue(bytes: Long): String {
        if (bytes <= 0L) return "0"
        if (bytes < 1024) return bytes.toString()

        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
        val value = bytes / 1024.0.pow(digitGroups.toDouble())

        return when (digitGroups) {
            1 -> "%.0f".format(Locale.US, value)
            2 -> "%.1f".format(Locale.US, value)
            else -> "%.2f".format(Locale.US, value)
        }
    }

    /**
     * Format bytes - returns only the unit part
     */
    fun formatBytesUnit(bytes: Long): String {
        if (bytes <= 0L) return "B"

        val units = listOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var index = 0

        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }

        return units[index]
    }

    /**
     * Format duration in seconds to HH:MM:SS
     */
    fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
}
