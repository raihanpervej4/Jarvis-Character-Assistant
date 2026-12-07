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
        // Automatic background check-ins disabled (user-controlled assistant only).
        return Result.success()
    }

    companion object {
        private const val TAG = "CompanionWorker"
        private const val UNIQUE_WORK_NAME = "jarvis_proactive_companion_checkin"

        fun schedule(context: Context) {
            try {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to cancel CompanionCheckInWorker", e)
            }
        }
    }
}
