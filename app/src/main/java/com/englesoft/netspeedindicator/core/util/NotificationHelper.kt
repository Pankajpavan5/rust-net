package com.englesoft.netspeedindicator.core.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.app.NotificationCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.englesoft.netspeedindicator.presentation.app.MainActivity
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Helper class for creating and managing notifications
 * Handles notification channel creation and notification building
 */
object NotificationHelper {

    // v6: channel importance is immutable after creation, so dropping v5's
    // IMPORTANCE_DEFAULT to LOW requires a new channel id.
    const val CHANNEL_ID = "speed_monitor_channel_v6"
    private const val LEGACY_CHANNEL_ID = "speed_monitor_channel_v5"
    const val CHANNEL_NAME = "Speed Monitor"
    const val NOTIFICATION_ID = 1001
    private var cachedTypeface: Typeface? = null

    // One reused icon bitmap/canvas/paints instead of allocating a 96x96
    // bitmap (plus objects) on every ~1s notification update. Guarded by
    // synchronized createStatusIcon: callers run on main and Default threads.
    // shortcut: stays ARGB_8888, not ALPHA_8 — anti-aliased text over an
    // alpha-only bitmap is OEM-dependent for a 27KB saving; upgrade if RAM
    // profiling ever shows this bitmap matters.
    private val iconBitmap by lazy { createBitmap(96, 96) }
    private val iconCanvas by lazy { Canvas(iconBitmap) }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val vBounds = Rect()
    private val uBounds = Rect()

    private fun getStatusTypeface(): Typeface {
        return cachedTypeface ?: Typeface.create("sans-serif-condensed", Typeface.BOLD)
            .also { cachedTypeface = it }
    }

    /**
     * Status-bar icons are tiny. Keep one decimal under 10 ("4.2"), drop
     * the fraction at 10 and above ("47.5" -> "48", HALF_UP like the
     * formatter that produced the value) so 4+ character values fit.
     */
    internal fun formatStatusBarValue(value: String): String {
        // Single BigDecimal parse: toDoubleOrNull accepts "47.5f"/padded forms
        // that BigDecimal(String) rejects, which used to crash here.
        val parsed = value.toBigDecimalOrNull() ?: return value
        if (parsed.abs() < BigDecimal.TEN) return value
        return parsed.setScale(0, RoundingMode.HALF_UP).toPlainString()
    }

    /** Shrink text until it fits [maxWidth], never below [minTextSize]. */
    private fun fitTextToWidth(paint: Paint, text: String, maxWidth: Float, minTextSize: Float = 24f) {
        while (paint.measureText(text) > maxWidth && paint.textSize > minTextSize) {
            paint.textSize = maxOf(minTextSize, paint.textSize * 0.9f)
        }
    }


    /**
     * Create notification channel (required for Android O+)
     */
    fun createNotificationChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW // Silent list; needs the v6 id (importance is immutable per id)
        ).apply {
            description = "Shows real-time internet speed"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Build notification for speed monitoring
     * @param downloadSpeed Current download speed text (e.g., "29 KB/s")
     * @param uploadSpeed Current upload speed text (e.g. "10 KB/s") - Optional
     * @param mobileUsage Mobile data usage text (e.g., "57.7 MB")
     * @param wifiUsage WiFi data usage text (e.g., "1.35 GB")
     * @param signal Signal strength text (e.g., "100%")
     * @param speedValue Speed value string (e.g., "1.5") - for icon
     * @param speedUnit Speed unit string (e.g., "MB") - for icon
     */
    fun buildNotification(
        context: Context,
        downloadSpeed: String,
        uploadSpeed: String? = null,
        totalSpeed: String,
        mobileUsage: String,
        wifiUsage: String,
        signal: String,
        speedValue: String? = null,
        speedUnit: String? = null
    ): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val titleText = buildString {
            if (uploadSpeed != null) {
                append("Down: $downloadSpeed")
                append("   Up: $uploadSpeed")
            } else {
                append("Speed: $totalSpeed")
            }

            if (signal.isNotEmpty()) {
                append("   Signal $signal")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(titleText)
            .setContentText("Mobile: $mobileUsage   WiFi: $wifiUsage")
            .setOngoing(true) // Cannot be dismissed
            .setOnlyAlertOnce(true) // No sound/vibration on updates
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)

        val icon = createStatusIcon(
            speedValue ?: "0",
            speedUnit ?: "KB/s"
        )
        builder.setSmallIcon(icon)

        return builder.build()
    }

    @Synchronized
    private fun createStatusIcon(value: String, unit: String): IconCompat {
        val size = 96
        val canvas = iconCanvas
        iconBitmap.eraseColor(Color.TRANSPARENT)
        val iconValue = formatStatusBarValue(value)

        // Dynamic text size based on length
        // Balance: Value needs to be smaller to allow readable unit size.
        // Reset each call: reused paints keep the size fitTextToWidth shrank to.
        valuePaint.typeface = getStatusTypeface()
        valuePaint.textSize = if (iconValue.length >= 3 && !iconValue.contains(".")) 62f else 72f
        unitPaint.typeface = getStatusTypeface()
        unitPaint.textSize = 42f

        // Fit both lines inside the icon before measuring bounds.
        fitTextToWidth(valuePaint, iconValue, size * 0.92f)
        fitTextToWidth(unitPaint, unit, size * 0.92f)

        // 1. Get exact pixel-perfect boundaries
        valuePaint.getTextBounds(iconValue, 0, iconValue.length, vBounds)
        unitPaint.getTextBounds(unit, 0, unit.length, uBounds)

        // 2. Calculate heights (using actual ink pixels)
        val vHeight = vBounds.height()
        val uHeight = uBounds.height()

        // 3. Set spacing - smaller gap to fit larger text
        val spacing = 4f
        val totalHeight = vHeight + uHeight + spacing

        val centerX = size / 2f
        // Start drawing from vertical center - half total height
        // No extra offset to maximize space
        val startY = (size - totalHeight) / 2f

        // 4. Draw Value
        // Align top of value to startY
        val valueBaseline = startY - vBounds.top
        canvas.drawText(iconValue, centerX, valueBaseline, valuePaint)

        // 5. Draw Unit (Immediately below the value's bottom edge)
        val unitBaseline = valueBaseline + vBounds.bottom + spacing - uBounds.top
        canvas.drawText(unit, centerX, unitBaseline, unitPaint)

        return IconCompat.createWithBitmap(iconBitmap)
    }
}
