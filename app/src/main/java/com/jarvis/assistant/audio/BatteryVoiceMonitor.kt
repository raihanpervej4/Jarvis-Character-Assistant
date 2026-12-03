package com.jarvis.assistant.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Automatic background Battery Voice Notifier using a cute Indian female TTS voice.
 * Speaks each battery state transition exactly once per event even when the app is minimized.
 */
class BatteryVoiceMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val speechQueue = ConcurrentLinkedQueue<Pair<String, String>>()
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var registered = false

    // Baseline state so initial sticky broadcast upon app launch does NOT falsely fire an event.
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
        // Initialize baseline from sticky BATTERY_CHANGED without speaking on startup
        val sticky = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val pct = computePercentage(sticky)
            lastPluggedState = plugged
            if (pct <= 10) announced10PercentInDischargeCycle = true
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
        if (prev == isPlugged && now - lastPowerEventAtMs < 5_000L) {
            return
        }
        if (prev == isPlugged) {
            return
        }
        lastPluggedState = isPlugged
        lastPowerEventAtMs = now

        if (isPlugged) {
            announced10PercentInDischargeCycle = false
            enqueueAnnouncement("power_connected_$now", PHRASE_CHARGER_CONNECTED)
        } else {
            announced100PercentInChargeCycle = false
            enqueueAnnouncement("power_disconnected_$now", PHRASE_CHARGER_DISCONNECTED)
        }
    }

    @Synchronized
    private fun handleBatteryChanged(intent: Intent) {
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val pct = computePercentage(intent)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val isCharging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        // Synchronize plugged transitions if ACTION_POWER_* raced or was missed
        if (lastPluggedState != null && lastPluggedState != plugged) {
            handlePowerChanged(plugged)
        } else if (lastPluggedState == null) {
            lastPluggedState = plugged
        }

        if (pct < 0) return

        // Reset hysteresis thresholds cleanly
        if (pct > 15 || isCharging) {
            announced10PercentInDischargeCycle = false
        }
        if (pct < 98) {
            announced100PercentInChargeCycle = false
        }

        // 10% low battery warning (when discharging / <= 10%, once per drop cycle)
        if (!isCharging && pct in 1..10 && !announced10PercentInDischargeCycle) {
            announced10PercentInDischargeCycle = true
            enqueueAnnouncement("battery_low_10_${System.currentTimeMillis()}", PHRASE_BATTERY_10)
        }

        // 100% full charge alert (once per full-charge cycle)
        if (isCharging && pct >= 100 && !announced100PercentInChargeCycle) {
            announced100PercentInChargeCycle = true
            enqueueAnnouncement("battery_full_100_${System.currentTimeMillis()}", PHRASE_BATTERY_100)
        }
    }

    private fun computePercentage(intent: Intent): Int {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return -1
        return ((level * 100f) / scale).toInt().coerceIn(0, 100)
    }

    private fun enqueueAnnouncement(id: String, phrase: String) {
        Log.i(TAG, "Battery Voice Alert [$id]: $phrase")
        speechQueue.offer(id to phrase)
        ensureTtsInitialized()
        if (ttsReady) {
            flushQueue()
        }
    }

    @Synchronized
    private fun ensureTtsInitialized() {
        if (tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureCuteIndianFemaleVoice(tts)
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            if (speechQueue.isEmpty()) abandonFocus()
                            else flushQueue()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (speechQueue.isEmpty()) abandonFocus()
                            else flushQueue()
                        }
                    })
                    ttsReady = true
                    flushQueue()
                } else {
                    Log.w(TAG, "Battery TTS init failed: $status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error creating Battery TTS", e)
        }
    }

    private fun configureCuteIndianFemaleVoice(engine: TextToSpeech?) {
        if (engine == null) return
        val hindiLocale = Locale("hi", "IN")
        val englishIndiaLocale = Locale("en", "IN")

        // Prefer Hindi-India voice first so Hinglish phrases sound naturally Indian;
        // fall back cleanly to English-India female if Hindi-India isn't installed.
        val preferredVoice = selectBestIndianFemaleVoice(engine)
        if (preferredVoice != null) {
            engine.voice = preferredVoice
        } else if (engine.isLanguageAvailable(hindiLocale) >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = hindiLocale
        } else if (engine.isLanguageAvailable(englishIndiaLocale) >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = englishIndiaLocale
        } else {
            engine.language = Locale.US
        }

        // Slightly higher pitch + natural cadence for a sweet, cute Indian female voice
        engine.setPitch(1.14f)
        engine.setSpeechRate(0.98f)
    }

    private fun selectBestIndianFemaleVoice(engine: TextToSpeech): Voice? {
        return try {
            val voices = engine.voices?.toList().orEmpty()
            val scored = voices.filter { !it.isNetworkConnectionRequired }.mapNotNull { voice ->
                val loc = voice.locale ?: return@mapNotNull null
                val name = voice.name.lowercase(Locale.ROOT)
                val lang = loc.language.lowercase(Locale.ROOT)
                val country = loc.country.uppercase(Locale.ROOT)

                val isIndia = (lang == "hi" || lang == "en") && country == "IN"
                if (!isIndia) return@mapNotNull null

                var score = 0
                if (lang == "hi") score += 40 else score += 20
                if (name.contains("female") || name.contains("hia") || name.contains("hie") ||
                    name.contains("end") || name.contains("ena") || name.contains("f0") ||
                    name.contains("-sfg") || name.contains("#female")
                ) {
                    score += 50
                }
                if (name.contains("male") && !name.contains("female")) {
                    score -= 60
                }
                voice to score
            }
            scored.maxByOrNull { it.second }?.first
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun flushQueue() {
        val engine = tts ?: return
        if (!ttsReady || speechQueue.isEmpty()) return
        requestTransientFocus()
        while (speechQueue.isNotEmpty()) {
            val (id, text) = speechQueue.poll() ?: break
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
            }
            engine.speak(text, TextToSpeech.QUEUE_ADD, params, id)
        }
    }

    private fun requestTransientFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
            }
            focusRequest?.let { am.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    companion object {
        private const val TAG = "BatteryVoiceMonitor"
        const val PHRASE_CHARGER_CONNECTED = "Boss, charging laga diya!"
        const val PHRASE_CHARGER_DISCONNECTED = "Boss, charger nikal diya!"
        const val PHRASE_BATTERY_10 = "Boss, charge ma do!"
        const val PHRASE_BATTERY_100 = "Boss, full charge ho gaya!"
    }
}
