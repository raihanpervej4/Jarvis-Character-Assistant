package com.jarvis.assistant.companion

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.telephony.TelephonyManager
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.ElevenLabsVoiceEngine
import com.jarvis.assistant.background.JarvisConversationService
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

enum class SpeakResult {
    QUEUED,
    SKIPPED_CALL_OR_ACTIVE,
    SKIPPED_DND
}

/**
 * Shared sweet, friendly Indian female TTS voice engine used by Proactive Smart Companion
 * and Battery Voice Notifications. Enforces active-call, live-voice-session, DND, and media guards.
 */
object IndianFemaleVoiceSpeaker {

    private const val TAG = "IndianFemaleSpeaker"

    private data class QueuedLine(
        val id: String,
        val text: String,
        val languageCode: String // "hi", "bn", "en"
    )

    private val queue = ConcurrentLinkedQueue<QueuedLine>()
    private val elevenLabsExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private var focusRequest: AudioFocusRequest? = null

    fun speak(
        context: Context,
        utteranceId: String,
        text: String,
        languageCode: String = "hi",
        allowOverMusic: Boolean = false,
        respectDnd: Boolean = true,
        bypassBusyGuard: Boolean = false
    ): SpeakResult {
        val ctx = context.applicationContext
        appContext = ctx
        if (text.isBlank()) return SpeakResult.SKIPPED_CALL_OR_ACTIVE

        if (!bypassBusyGuard && isBusyWithCallOrImportantActivity(ctx, allowOverMusic = allowOverMusic)) {
            Log.i(TAG, "Skipped speaking [$utteranceId]: phone call or important activity active.")
            return SpeakResult.SKIPPED_CALL_OR_ACTIVE
        }
        if (respectDnd && isDoNotDisturbActive(ctx)) {
            Log.i(TAG, "Skipped speaking [$utteranceId]: Android Do Not Disturb active.")
            return SpeakResult.SKIPPED_DND
        }

        val elevenLabsActive = try { JarvisApp.instance.preferences.isElevenLabsReady() } catch (_: Exception) { false }
        if (elevenLabsActive) {
            elevenLabsExecutor.execute {
                val played = ElevenLabsVoiceEngine.speakBlocking(
                    context = ctx,
                    text = text,
                    allowOverMusic = allowOverMusic,
                    respectDnd = respectDnd,
                    bypassCallGuard = bypassBusyGuard
                )
                if (!played) {
                    enqueueAndroidTts(ctx, utteranceId, text, languageCode)
                }
            }
            return SpeakResult.QUEUED
        }

        enqueueAndroidTts(ctx, utteranceId, text, languageCode)
        return SpeakResult.QUEUED
    }

    private fun enqueueAndroidTts(
        ctx: Context,
        utteranceId: String,
        text: String,
        languageCode: String
    ) {
        queue.offer(QueuedLine(utteranceId, text, languageCode))
        ensureInitialized(ctx)
        if (ttsReady) {
            flushQueue(ctx)
        }
    }

    fun isBusyWithCallOrImportantActivity(context: Context, allowOverMusic: Boolean = false): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mode = am?.mode ?: AudioManager.MODE_NORMAL
        val sessionRunning = JarvisConversationService.isSessionOn.value
        // Treat MODE_IN_COMMUNICATION as an external VoIP call only when JARVIS itself isn't routing headset audio.
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE ||
            (mode == AudioManager.MODE_IN_COMMUNICATION && !sessionRunning)
        ) {
            return true
        }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        try {
            @Suppress("DEPRECATION")
            val callState = tm?.callState ?: TelephonyManager.CALL_STATE_IDLE
            if (callState != TelephonyManager.CALL_STATE_IDLE) return true
        } catch (_: SecurityException) {
            // AudioManager mode check still covers active calls safely
        } catch (_: Exception) {}

        // Only wait if JARVIS is actively mid-utterance, never merely when mic is idle/listening
        if (JarvisConversationService.conversationState.value == com.jarvis.assistant.data.model.ConversationState.SPEAKING) {
            return true
        }

        // For casual check-ins / greetings, wait if the user is watching/listening to media
        if (!allowOverMusic && am?.isMusicActive == true) {
            return true
        }
        return false
    }

    fun isDoNotDisturbActive(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun ensureInitialized(context: Context) {
        if (tts != null) return
        try {
            tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            val c = appContext
                            if (queue.isEmpty() || c == null) abandonFocus(c)
                            else flushQueue(c)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            val c = appContext
                            if (queue.isEmpty() || c == null) abandonFocus(c)
                            else flushQueue(c)
                        }
                    })
                    ttsReady = true
                    appContext?.let { flushQueue(it) }
                } else {
                    Log.w(TAG, "TTS init status=$status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS", e)
        }
    }

    @Synchronized
    private fun flushQueue(context: Context) {
        val engine = tts ?: return
        if (!ttsReady || queue.isEmpty()) return
        requestTransientFocus(context)
        while (queue.isNotEmpty()) {
            val line = queue.poll() ?: break
            configureVoiceForLanguage(engine, line.languageCode)
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, line.id)
            }
            val rc = engine.speak(line.text, TextToSpeech.QUEUE_ADD, params, line.id)
            if (rc == TextToSpeech.ERROR) {
                Log.w(TAG, "TTS speak failed with locale ${line.languageCode}, retrying with Locale.US")
                engine.language = Locale.US
                engine.speak(line.text, TextToSpeech.QUEUE_ADD, params, line.id)
            }
        }
    }

    private fun configureVoiceForLanguage(engine: TextToSpeech, languageCode: String) {
        val bestVoice = selectIndianFemaleVoice(engine, languageCode)
        if (bestVoice != null) {
            engine.voice = bestVoice
        } else {
            val targetLocale = when (languageCode.lowercase(Locale.ROOT)) {
                "bn" -> Locale("bn", "IN")
                "en" -> Locale("en", "IN")
                else -> Locale("hi", "IN")
            }
            if (engine.isLanguageAvailable(targetLocale) >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = targetLocale
            } else {
                val hi = Locale("hi", "IN")
                val enIn = Locale("en", "IN")
                when {
                    engine.isLanguageAvailable(hi) >= TextToSpeech.LANG_AVAILABLE -> engine.language = hi
                    engine.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE -> engine.language = enIn
                    else -> engine.language = Locale.US
                }
            }
        }
        // Sweet, warm, friendly Indian female tone
        engine.setPitch(1.12f)
        engine.setSpeechRate(0.96f)
    }

    private fun selectIndianFemaleVoice(engine: TextToSpeech, preferredLang: String): Voice? {
        return try {
            val voices = engine.voices?.toList().orEmpty()
            val scored = voices.mapNotNull { v ->
                val loc = v.locale ?: return@mapNotNull null
                val lang = loc.language.lowercase(Locale.ROOT)
                val country = loc.country.uppercase(Locale.ROOT)
                val name = v.name.lowercase(Locale.ROOT)

                val relevant = (lang == preferredLang && (country == "IN" || country == "BD" || country.isEmpty())) ||
                    ((lang == "hi" || lang == "en" || lang == "bn") && country == "IN")
                if (!relevant) return@mapNotNull null

                var score = if (!v.isNetworkConnectionRequired) 20 else 0
                if (lang == preferredLang) score += 60
                if (country == "IN") score += 25
                if (name.contains("female") || name.contains("hia") || name.contains("hie") ||
                    name.contains("end") || name.contains("ena") || name.contains("bni") ||
                    name.contains("bna") || name.contains("f0") || name.contains("-sfg")
                ) {
                    score += 50
                }
                if (name.contains("male") && !name.contains("female")) {
                    score -= 60
                }
                v to score
            }
            scored.maxByOrNull { it.second }?.first
        } catch (_: Exception) {
            null
        }
    }

    private fun requestTransientFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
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

    private fun abandonFocus(context: Context?) {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }
}
