package com.englesoft.netspeedindicator.core.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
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

    const val CHANNEL_ID = "speed_monitor_channel_v5"
    const val CHANNEL_NAME = "Speed Monitor"
    const val NOTIFICATION_ID = 1001
    private var cachedTypeface: Typeface? = null

    // IMP-009: per-tick churn removed. The content PendingIntent is
    // built once; Paint/Rect objects are reused; the last status icon
    // is cached by (value, unit) so idle ticks (0 B/s) do not redraw.
    // All cache access is synchronized: the service builds
    // notifications from its collector and lifecycle coroutines.
    private val cacheLock = Any()
    private var cachedPendingIntent: PendingIntent? = null
    private var cachedIconKey: Pair<String, String>? = null
    private var cachedIcon: IconCompat? = null
    private val valuePaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val unitPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val valueBounds = Rect()
    private val unitBounds = Rect()

    // Reused across redraws (cleared with PorterDuff.Mode.CLEAR):
    // one 96x96 ALPHA_8 buffer (~9 KB, vs ~36 KB ARGB_8888 per
    // allocation) instead of a fresh bitmap every tick. Only touched
    // under cacheLock in drawStatusIcon.
    private var cachedBitmap: Bitmap? = null
    private var cachedCanvas: Canvas? = null

    private fun contentPendingIntent(context: Context): PendingIntent =
        synchronized(cacheLock) {
            cachedPendingIntent ?: run {
                val appContext = context.applicationContext
                val intent = Intent(appContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                PendingIntent.getActivity(
                    appContext, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                ).also { cachedPendingIntent = it }
            }
        }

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
            // IMPORTANCE_LOW: 1-second updates must never peek, chime or vibrate.
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows real-time internet speed"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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
        val pendingIntent = contentPendingIntent(context)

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
            // Expanded shade shows the full text unwrapped (report 2.5).
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$titleText\nMobile: $mobileUsage   WiFi: $wifiUsage")
            )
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

    private fun createStatusIcon(value: String, unit: String): IconCompat {
        // Fast path: same (value, unit) as last tick (e.g. idle 0 B/s).
        val iconValue = formatStatusBarValue(value)
        synchronized(cacheLock) {
            val key = iconValue to unit
            cachedIcon?.takeIf { cachedIconKey == key }?.let { return it }
            val icon = drawStatusIcon(iconValue, unit)
            cachedIconKey = key
            cachedIcon = icon
            return icon
        }
    }

    // Caller must hold cacheLock (Paint/Rect reuse is not thread-safe).
    private fun drawStatusIcon(iconValue: String, unit: String): IconCompat {
        val size = 96
        val bitmap = cachedBitmap ?: createBitmap(size, size, Bitmap.Config.ALPHA_8).also {
            cachedBitmap = it
            cachedCanvas = Canvas(it)
        }
        val canvas = cachedCanvas!!
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        // Dynamic text size based on length
        // Balance: Value needs to be smaller to allow readable unit size
        val baseTextSize = if (iconValue.length >= 3 && !iconValue.contains(".")) 62f else 72f
        val unitTextSize = 42f

        valuePaint.apply {
            typeface = getStatusTypeface()
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = baseTextSize
            style = Paint.Style.FILL
        }
        unitPaint.apply {
            typeface = getStatusTypeface()
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = unitTextSize
            style = Paint.Style.FILL
        }

        // Fit both lines inside the icon before measuring bounds.
        fitTextToWidth(valuePaint, iconValue, size * 0.92f)
        fitTextToWidth(unitPaint, unit, size * 0.92f)

        // 1. Get exact pixel-perfect boundaries
        valuePaint.getTextBounds(iconValue, 0, iconValue.length, valueBounds)
        unitPaint.getTextBounds(unit, 0, unit.length, unitBounds)
        val vBounds = valueBounds
        val uBounds = unitBounds
        val vHeight = vBounds.height()
        val uHeight = uBounds.height()

        // 2. Calculate heights (using actual ink pixels)
        val spacing = 4f
        val totalHeight = vHeight + uHeight + spacing

        val centerX = size / 2f
        val startY = (size - totalHeight) / 2f

        // 3. Draw Value (align top of value to startY)
        val valueBaseline = startY - vBounds.top
        canvas.drawText(iconValue, centerX, valueBaseline, valuePaint)

        // 4. Draw Unit (immediately below the value's bottom edge)
        val unitBaseline = valueBaseline + vBounds.bottom + spacing - uBounds.top
        canvas.drawText(unit, centerX, unitBaseline, unitPaint)

        // Hand out a copy: the scratch bitmap is cleared on the next draw,
        // and the posted IconCompat may still be read by SystemUI.
        return IconCompat.createWithBitmap(bitmap.copy(Bitmap.Config.ALPHA_8, false))
    }
}
