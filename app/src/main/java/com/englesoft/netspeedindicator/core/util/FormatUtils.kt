package com.englesoft.netspeedindicator.core.util

import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/**
 * Utility functions for formatting bytes and speeds
 */
object FormatUtils {

    // T03-BUG-019: round the way the output will be displayed, so a value
    // that rounds up to 1024 of a unit is promoted instead of printed.

    private fun roundTo(value: Double, decimals: Int): Double {
        val scale = 10.0.pow(decimals)
        return kotlin.math.round(value * scale) / scale
    }

    /** Group and value after rounding; group uncapped (callers cap units). */
    private fun speedGroupAndValue(bytesPerSecond: Long): Pair<Int, Double> {
        val group = (log10(bytesPerSecond.toDouble()) / log10(1024.0)).toInt()
        val value = bytesPerSecond / 1024.0.pow(group.toDouble())
        return if (roundTo(value, 1) >= 1024.0) group + 1 to value / 1024.0
        else group to value
    }

    private fun byteDecimals(group: Int): Int = when (group) {
        0, 1 -> 0
        2 -> 1
        else -> 2
    }

    /**
     * Format speed (bytes per second) to human-readable string
     * @param bytesPerSecond Speed in bytes per second
     * @return Formatted string (e.g., "2.1 MB/s", "480 KB/s", "5 Mbps")
     */
    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "0 B/s"
        if (bytesPerSecond < 1024) return "$bytesPerSecond B/s"

        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s", "TB/s")
        val (group, value) = speedGroupAndValue(bytesPerSecond)
        return String.format(Locale.US, "%.1f %s", value, units[group.coerceAtMost(units.lastIndex)])
    }

    /**
     * Format speed - returns only the numeric value part
     */
    fun formatSpeedValue(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "0"
        if (bytesPerSecond < 1024) return "$bytesPerSecond"

        val (_, value) = speedGroupAndValue(bytesPerSecond)
        return String.format(Locale.US, "%.1f", value)
    }

    /**
     * Format speed - returns only the unit part
     */
    fun formatSpeedUnit(bytesPerSecond: Long): String {
        if (bytesPerSecond < 0) return "B/s"
        if (bytesPerSecond < 1024) return "B/s"

        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s", "TB/s")
        val (group, _) = speedGroupAndValue(bytesPerSecond)
        return units[group.coerceAtMost(units.lastIndex)]
    }

    /**
     * Format bytes - returns only the numeric value part
     */
    fun formatBytesValue(bytes: Long): String {
        if (bytes <= 0L) return "0"
        if (bytes < 1024) return bytes.toString()

        var digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
        var value = bytes / 1024.0.pow(digitGroups.toDouble())
        if (digitGroups < 5 && roundTo(value, byteDecimals(digitGroups)) >= 1024.0) {
            digitGroups++
            value /= 1024.0
        }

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
        if (index < units.lastIndex && roundTo(value, byteDecimals(index)) >= 1024.0) {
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
