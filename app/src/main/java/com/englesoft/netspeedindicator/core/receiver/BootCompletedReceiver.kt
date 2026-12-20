package com.englesoft.netspeedindicator.core.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.englesoft.netspeedindicator.core.service.SpeedMonitorService
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager

/**
 * BUG-006: only the protected BOOT_COMPLETED broadcast starts the
 * service (the unprotected QUICKBOOT_POWERON action any app could
 * send is dropped, and the receiver is exported=false). The service
 * is declared specialUse, which (unlike dataSync on Android 15+)
 * may be started from BOOT_COMPLETED.
 *
 * Testing report 4.4: if the user explicitly stopped monitoring
 * (persisted service_enabled=false), boot does not restart it.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val enabled = context
            .getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
            .getBoolean(PreferenceManager.KEY_SERVICE_ENABLED, true)
        if (enabled) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, SpeedMonitorService::class.java)
                )
            } catch (e: IllegalStateException) {
                // Background FGS starts can be blocked at boot (OEM
                // restrictions, Android 12+), so do not crash the receiver.
                Log.w("BootCompletedReceiver", "FGS start blocked at boot", e)
            }
        }
    }
}
