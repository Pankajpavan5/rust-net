package com.englesoft.netspeedindicator.core.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.englesoft.netspeedindicator.core.service.SpeedMonitorService

/**
 * BUG-006: only the protected BOOT_COMPLETED broadcast starts the
 * service (the unprotected QUICKBOOT_POWERON action any app could
 * send is dropped, and the receiver is exported=false). The service
 * is declared specialUse, which (unlike dataSync on Android 15+)
 * may be started from BOOT_COMPLETED.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SpeedMonitorService::class.java)
            )
        }
    }
}
