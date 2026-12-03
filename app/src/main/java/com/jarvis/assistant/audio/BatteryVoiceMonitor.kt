package com.jarvis.assistant.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import com.jarvis.assistant.companion.CompanionSettings
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker

/**
 * Automatic background Battery Voice Notifier using a sweet Indian female TTS voice.
 * Speaks each battery state transition exactly once per event even when the app is minimized,
 * sharing IndianFemaleVoiceSpeaker so active phone calls are never interrupted.
 */
class BatteryVoiceMonitor(
    context: Context,
    private val companionSettings: CompanionSettings = CompanionSettings(context)
) {

    private val appContext = context.applicationContext

    @Volatile
    private var registered = false

    // Baseline state so sticky broadcast on app launch does NOT falsely trigger an event.
    @Volatile
    private var lastPluggedState: Boolean? = null
    @Volatile
    private var lastPowerEventAtMs: Long = 0L
    @Volatile
    private var announced10PercentInDischargeCycle = false
    @Volatile
    private var announced100PercentInChargeCycle = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> handlePowerChanged(isPlugged = true)
                Intent.ACTION_POWER_DISCONNECTED -> handlePowerChanged(isPlugged = false)
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryChanged(intent)
            }
        }
    }

    @Synchronized
    fun start() {
        if (registered) return
        val sticky = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val pct = computePercentage(sticky)
            lastPluggedState = plugged
            if (pct in 1..10) announced10PercentInDischargeCycle = true
            if (pct >= 100) announced100PercentInChargeCycle = true
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(batteryReceiver, filter)
        }
        registered = true
        Log.i(TAG, "BatteryVoiceMonitor started (baseline plugged=$lastPluggedState)")
    }

    @Synchronized
    private fun handlePowerChanged(isPlugged: Boolean) {
        val prev = lastPluggedState
        val now = System.currentTimeMillis()
        if (prev == isPlugged && now - lastPowerEventAtMs < 5_000L) return
        if (prev == isPlugged) return

        lastPluggedState = isPlugged
        lastPowerEventAtMs = now

        if (isPlugged) {
            announced10PercentInDischargeCycle = false
            speakBatteryAlert("power_connected_$now", PHRASE_CHARGER_CONNECTED)
        } else {
            announced100PercentInChargeCycle = false
            speakBatteryAlert("power_disconnected_$now", PHRASE_CHARGER_DISCONNECTED)
        }
    }

    @Synchronized
    private fun handleBatteryChanged(intent: Intent) {
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val pct = computePercentage(intent)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val isCharging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        if (lastPluggedState != null && lastPluggedState != plugged) {
            handlePowerChanged(plugged)
        } else if (lastPluggedState == null) {
            lastPluggedState = plugged
        }

        if (pct < 0) return

        if (pct > 15 || isCharging) announced10PercentInDischargeCycle = false
        if (pct < 98) announced100PercentInChargeCycle = false

        if (!isCharging && pct in 1..10 && !announced10PercentInDischargeCycle) {
            announced10PercentInDischargeCycle = true
            speakBatteryAlert("battery_low_10_${System.currentTimeMillis()}", PHRASE_BATTERY_10)
        }

        if (isCharging && pct >= 100 && !announced100PercentInChargeCycle) {
            announced100PercentInChargeCycle = true
            speakBatteryAlert("battery_full_100_${System.currentTimeMillis()}", PHRASE_BATTERY_100)
        }
    }

    private fun computePercentage(intent: Intent): Int {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return -1
        return ((level * 100f) / scale).toInt().coerceIn(0, 100)
    }

    private fun speakBatteryAlert(id: String, phrase: String) {
        if (!companionSettings.isAutoSpeakingEnabled || !companionSettings.isBatteryAlertEnabled) {
            Log.d(TAG, "Skipped battery alert '$phrase' (Auto Speaking / Battery Alert OFF)")
            return
        }
        Log.i(TAG, "Battery Voice Alert [$id]: $phrase")
        IndianFemaleVoiceSpeaker.speak(
            context = appContext,
            utteranceId = id,
            text = phrase,
            languageCode = "hi",
            allowOverMusic = true,
            respectDnd = true
        )
    }

    companion object {
        private const val TAG = "BatteryVoiceMonitor"
        const val PHRASE_CHARGER_CONNECTED = "Boss, charging laga diya!"
        const val PHRASE_CHARGER_DISCONNECTED = "Boss, charger nikal diya!"
        const val PHRASE_BATTERY_10 = "Boss, charge ma do!"
        const val PHRASE_BATTERY_100 = "Boss, full charge ho gaya!"
    }
}
