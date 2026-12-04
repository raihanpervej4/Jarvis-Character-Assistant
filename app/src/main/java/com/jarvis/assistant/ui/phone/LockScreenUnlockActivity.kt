package com.jarvis.assistant.ui.phone

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService

/**
 * Lightweight transient activity used by voice unlock commands to wake the display
 * and request Android keyguard dismissal cleanly.
 */
class LockScreenUnlockActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isSecure = intent.getBooleanExtra(EXTRA_SECURE_LOCK, false)

        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    finishSafely()
                }

                override fun onDismissError() {
                    if (!isSecure) {
                        JarvisAccessibilityService.instance?.performLockScreenSwipeUp()
                    }
                    finishSafely()
                }

                override fun onDismissCancelled() {
                    finishSafely()
                }
            })
        } else {
            finishSafely()
        }
    }

    private fun finishSafely() {
        if (!isFinishing) {
            finish()
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_SECURE_LOCK = "extra_secure_lock"
    }
}
