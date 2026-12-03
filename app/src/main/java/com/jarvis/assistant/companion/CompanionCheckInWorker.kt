package com.jarvis.assistant.companion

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
 * Periodic WorkManager task ensuring proactive greetings, reminders, and check-ins fire
 * reliably even when Android throttles idle app threads.
 */
class CompanionCheckInWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as? JarvisApp ?: return Result.success()
            app.batteryVoiceMonitor.start()
            app.proactiveCompanionManager.evaluateProactiveSchedule("workmanager")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Companion worker error", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "CompanionWorker"
        private const val UNIQUE_WORK_NAME = "jarvis_proactive_companion_checkin"

        fun schedule(context: Context) {
            try {
                val request = PeriodicWorkRequestBuilder<CompanionCheckInWorker>(15, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Unable to schedule CompanionCheckInWorker", e)
            }
        }
    }
}
