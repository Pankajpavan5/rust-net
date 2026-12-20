package com.englesoft.netspeedindicator.core.receiver

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.englesoft.netspeedindicator.core.service.SpeedMonitorService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowApplication

@RunWith(RobolectricTestRunner::class)
class BootCompletedReceiverTest {

    private lateinit var context: Context
    private lateinit var receiver: BootCompletedReceiver

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        receiver = BootCompletedReceiver()
    }

    @Test
    fun `onReceive starts service on ACTION_BOOT_COMPLETED`() {
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED)

        receiver.onReceive(context, intent)

        val shadowApp = ShadowApplication.getInstance()
        val startedService = shadowApp.peekNextStartedService()
        assertNotNull(startedService)
        assertEquals(SpeedMonitorService::class.java.name, startedService.component?.className)
    }

    @Test
    fun `onReceive does not start service on QUICKBOOT_POWERON`() {
        // BUG-006: QUICKBOOT_POWERON is unprotected (any app can send
        // it) and was dropped; only BOOT_COMPLETED starts the service.
        val intent = Intent("android.intent.action.QUICKBOOT_POWERON")

        receiver.onReceive(context, intent)

        val shadowApp = ShadowApplication.getInstance()
        assertNull(shadowApp.peekNextStartedService())
    }

    @Test
    fun `onReceive does not start service when monitoring was explicitly stopped`() {
        // Testing report 4.4: persisted service_enabled=false wins over boot.
        context.getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
            .edit().putBoolean("service_enabled", false).commit()

        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        val shadowApp = ShadowApplication.getInstance()
        assertNull(shadowApp.peekNextStartedService())
    }

    @Test
    fun `onReceive does not start service on unrelated action`() {
        val intent = Intent(Intent.ACTION_VIEW)

        receiver.onReceive(context, intent)

        val shadowApp = ShadowApplication.getInstance()
        val startedService = shadowApp.peekNextStartedService()
        assertNull(startedService)
    }
}
