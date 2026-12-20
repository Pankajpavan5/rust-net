package com.englesoft.netspeedindicator.core.util

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotificationHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `createNotificationChannel creates channel with correct properties`() {
        NotificationHelper.createNotificationChannel(context)

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = notificationManager.getNotificationChannel(NotificationHelper.CHANNEL_ID)

        assertNotNull(channel)
        assertEquals(NotificationHelper.CHANNEL_NAME, channel.name)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals(false, channel.shouldVibrate())
    }

    @Test
    fun `buildNotification creates notification with correct content`() {
        NotificationHelper.createNotificationChannel(context)

        val notification = NotificationHelper.buildNotification(
            context = context,
            downloadSpeed = "1.5 MB/s",
            uploadSpeed = "512 KB/s",
            totalSpeed = "2.0 MB/s",
            mobileUsage = "100 MB",
            wifiUsage = "1.5 GB",
            signal = "85%",
            speedValue = "2.0",
            speedUnit = "MB/s"
        )

        assertNotNull(notification)
        assertTrue(notification.flags and NotificationCompat.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and NotificationCompat.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test
    fun `buildNotification without upload speed shows total speed in title`() {
        NotificationHelper.createNotificationChannel(context)

        val notification = NotificationHelper.buildNotification(
            context = context,
            downloadSpeed = "1.5 MB/s",
            uploadSpeed = null,
            totalSpeed = "2.0 MB/s",
            mobileUsage = "100 MB",
            wifiUsage = "1.5 GB",
            signal = "85%",
            speedValue = "2.0",
            speedUnit = "MB/s"
        )

        assertNotNull(notification)
        assertEquals(
            "Speed: 2.0 MB/s   Signal 85%",
            notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        )
    }

    @Test
    fun `buildNotification with empty signal omits signal from title`() {
        NotificationHelper.createNotificationChannel(context)

        val notification = NotificationHelper.buildNotification(
            context = context,
            downloadSpeed = "1.5 MB/s",
            uploadSpeed = null,
            totalSpeed = "2.0 MB/s",
            mobileUsage = "100 MB",
            wifiUsage = "1.5 GB",
            signal = "",
            speedValue = "2.0",
            speedUnit = "MB/s"
        )

        assertNotNull(notification)
        assertEquals(
            "Speed: 2.0 MB/s",
            notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        )
    }

    @Test
    fun `notification has low priority`() {
        NotificationHelper.createNotificationChannel(context)

        val notification = NotificationHelper.buildNotification(
            context = context,
            downloadSpeed = "1.5 MB/s",
            uploadSpeed = null,
            totalSpeed = "2.0 MB/s",
            mobileUsage = "100 MB",
            wifiUsage = "1.5 GB",
            signal = "",
            speedValue = "2.0",
            speedUnit = "MB/s"
        )

        assertEquals(NotificationCompat.PRIORITY_LOW, notification.priority)
    }

    @Test
    fun `status bar value keeps decimal below 10`() {
        assertEquals("4.2", NotificationHelper.formatStatusBarValue("4.2"))
        assertEquals("9.9", NotificationHelper.formatStatusBarValue("9.9"))
        assertEquals("0.0", NotificationHelper.formatStatusBarValue("0.0"))
        assertEquals("0", NotificationHelper.formatStatusBarValue("0"))
    }

    @Test
    fun `status bar value drops decimal at 10 and above`() {
        assertEquals("10", NotificationHelper.formatStatusBarValue("10.0"))
        assertEquals("47", NotificationHelper.formatStatusBarValue("47.4"))
        assertEquals("48", NotificationHelper.formatStatusBarValue("47.5"))
        assertEquals("129", NotificationHelper.formatStatusBarValue("128.9"))
        assertEquals("-48", NotificationHelper.formatStatusBarValue("-47.5"))
        assertEquals("1000", NotificationHelper.formatStatusBarValue("1e3"))
    }

    @Test
    fun `status bar value passes non numeric text through`() {
        assertEquals("abc", NotificationHelper.formatStatusBarValue("abc"))
        assertEquals("", NotificationHelper.formatStatusBarValue(""))
        // Double.parseDouble would accept these; BigDecimal must pass them through, not crash.
        assertEquals("47.5f", NotificationHelper.formatStatusBarValue("47.5f"))
        assertEquals(" 47.5 ", NotificationHelper.formatStatusBarValue(" 47.5 "))
        assertEquals("NaN", NotificationHelper.formatStatusBarValue("NaN"))
        assertEquals("Infinity", NotificationHelper.formatStatusBarValue("Infinity"))
    }
}

private fun assertTrue(condition: Boolean) {
    org.junit.Assert.assertTrue(condition)
}
