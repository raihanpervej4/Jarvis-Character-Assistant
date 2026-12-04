package com.jarvis.assistant.automation.phone

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import com.jarvis.assistant.ui.phone.LockScreenUnlockActivity

data class LockActionOutcome(
    val success: Boolean,
    val message: String,
    val requiresAccessibility: Boolean = false
)

/**
 * Handles voice-triggered Phone Lock and Unlock actions cleanly within Android platform APIs.
 * - Lock: uses Android AccessibilityService GLOBAL_ACTION_LOCK_SCREEN (Android 9+).
 * - Unlock: wakes screen cleanly via PowerManager + dismisses non-secure keyguard or brings up
 *   the system unlock prompt cleanly without bypassing secure hardware PIN/biometric locks.
 */
object DeviceLockController {

    private const val TAG = "DeviceLockController"

    fun lockPhone(context: Context, speakConfirmation: Boolean = true): LockActionOutcome {
        val appContext = context.applicationContext
        val service = JarvisAccessibilityService.instance
        if (service == null) {
            val msg = "Boss, phone lock karne ke liye pehle JARVIS Accessibility permission ON kijiye."
            if (speakConfirmation) {
                IndianFemaleVoiceSpeaker.speak(
                    context = appContext,
                    utteranceId = "lock_perm_${System.currentTimeMillis()}",
                    text = msg,
                    languageCode = "hi",
                    allowOverMusic = true,
                    respectDnd = false
                )
            }
            return LockActionOutcome(false, msg, requiresAccessibility = true)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            val msg = "Boss, screen lock Android 9 ya usse upar support hota hai."
            return LockActionOutcome(false, msg)
        }

        if (speakConfirmation) {
            IndianFemaleVoiceSpeaker.speak(
                context = appContext,
                utteranceId = "lock_ok_${System.currentTimeMillis()}",
                text = "Ji Boss, phone lock kar diya hai.",
                languageCode = "hi",
                allowOverMusic = true,
                respectDnd = false
            )
        }

        val locked = service.lockDeviceScreen()
        return if (locked) {
            LockActionOutcome(true, "Boss, phone lock kar diya hai.")
        } else {
            LockActionOutcome(false, "Boss, accessibility screen lock action execute nahi ho paya.")
        }
    }

    fun unlockPhone(context: Context, speakConfirmation: Boolean = true): LockActionOutcome {
        val appContext = context.applicationContext
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

        try {
            @Suppress("DEPRECATION")
            val wakeFlags = PowerManager.FULL_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE
            val wl = powerManager?.newWakeLock(wakeFlags, "${appContext.packageName}:JarvisUnlockWake")
            wl?.acquire(3500L)
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire error: ${e.message}")
        }

        val isLocked = keyguardManager?.isKeyguardLocked == true
        val isSecure = keyguardManager?.isDeviceLocked == true || keyguardManager?.isKeyguardSecure == true

        if (!isLocked) {
            val msg = "Boss, screen on kar diya hai—phone pehle se unlock hai."
            if (speakConfirmation) {
                IndianFemaleVoiceSpeaker.speak(
                    context = appContext,
                    utteranceId = "unlock_already_${System.currentTimeMillis()}",
                    text = msg,
                    languageCode = "hi",
                    allowOverMusic = true,
                    respectDnd = false
                )
            }
            return LockActionOutcome(true, msg)
        }

        try {
            val intent = Intent(appContext, LockScreenUnlockActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
                putExtra(LockScreenUnlockActivity.EXTRA_SECURE_LOCK, isSecure)
            }
            appContext.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch LockScreenUnlockActivity: ${e.message}")
        }

        // If device has swipe-only (non-secure) lock, also dispatch accessibility swipe-up if still locked
        if (!isSecure) {
            JarvisAccessibilityService.instance?.performLockScreenSwipeUp()
        }

        val msg = if (isSecure) {
            "Boss, screen on kar diya hai. Security PIN ya fingerprint dekar unlock complete kijiye."
        } else {
            "Ji Boss, phone unlock kar diya hai."
        }

        if (speakConfirmation) {
            IndianFemaleVoiceSpeaker.speak(
                context = appContext,
                utteranceId = "unlock_ok_${System.currentTimeMillis()}",
                text = msg,
                languageCode = "hi",
                allowOverMusic = true,
                respectDnd = false
            )
        }
        return LockActionOutcome(true, msg)
    }
}
