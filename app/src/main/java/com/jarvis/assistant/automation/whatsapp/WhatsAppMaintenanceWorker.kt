package com.jarvis.assistant.automation.whatsapp

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jarvis.assistant.JarvisApp
import java.util.concurrent.TimeUnit

/**
 * Deferrable WorkManager housekeeping task to prune stale WhatsApp automation history and logs.
 */
class WhatsAppMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as? JarvisApp ?: return Result.success()
            app.whatsAppAutomationManager.conversationMemory.pruneOldData()
            Log.d(TAG, "Pruned expired WhatsApp automation memory & activity logs.")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Maintenance worker failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "WhatsAppMaintenance"
        private const val UNIQUE_WORK_NAME = "jarvis_whatsapp_maintenance"

        fun schedule(context: Context) {
            try {
                val request = PeriodicWorkRequestBuilder<WhatsAppMaintenanceWorker>(24, TimeUnit.HOURS)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Unable to schedule WhatsApp maintenance worker", e)
            }
        }
    }
}
