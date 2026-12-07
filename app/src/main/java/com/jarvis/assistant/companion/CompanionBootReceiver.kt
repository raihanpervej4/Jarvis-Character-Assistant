package com.jarvis.assistant.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jarvis.assistant.JarvisApp

/**
 * Restores Battery Voice Notifications & Proactive Smart Companion scheduling after device boot
 * or app package upgrade.
 */
class CompanionBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CompanionCheckInWorker.schedule(ctx)
            CompanionBackgroundService.syncWithSettings(ctx, enabled = false)
            (ctx.applicationContext as? JarvisApp)?.batteryVoiceMonitor?.stop()
        }
    }
}
