package com.jarvis.assistant.automation.whatsapp

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.TelephonyManager
import android.util.Log
import com.jarvis.assistant.background.JarvisConversationService
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Queued multilingual TTS announcer for incoming WhatsApp messages and sent replies.
 * Respects Voice Announcement toggles, deduplicates announcements, and never interrupts active phone calls.
 */
class WhatsAppVoiceAnnouncer(
    context: Context,
    private val settings: AutomationSettings
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private val pendingQueue = ConcurrentLinkedQueue<SpeechItem>()
    private val recentAnnouncementKeys = ConcurrentHashMap<String, Long>()
    private var activeFocusRequest: AudioFocusRequest? = null

    private data class SpeechItem(
        val id: String,
        val text: String,
        val localeTag: String
    )

    @Synchronized
    private fun ensureTtsInitialized() {
        if (tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            if (pendingQueue.isEmpty()) abandonFocus()
                            else flushQueue()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (pendingQueue.isEmpty()) abandonFocus()
                            else flushQueue()
                        }
                    })
                    flushQueue()
                } else {
                    Log.w(TAG, "TTS initialization returned status=$status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create TextToSpeech", e)
        }
    }

    fun announceIncomingMessage(
        senderName: String,
        messageText: String,
        detectedLanguage: DetectedLanguage,
        messageHash: String
    ): Boolean {
        if (!settings.isVoiceAnnouncementEnabled) return false
        if (shouldSuppressForCallOrSession()) return false

        val dedupKey = "in:$messageHash"
        if (isDuplicateAnnouncement(dedupKey)) return false

        val includeBody = settings.isReadIncomingMessagesEnabled
        val spoken = formatIncomingAnnouncement(senderName, messageText, detectedLanguage, includeBody)
        enqueueSpeech(dedupKey, spoken, detectedLanguage.localeTag)
        return true
    }

    fun announceReplySent(
        senderName: String,
        detectedLanguage: DetectedLanguage,
        messageHash: String
    ): Boolean {
        if (!settings.isVoiceAnnouncementEnabled || !settings.isAnnounceRepliesEnabled) return false
        if (shouldSuppressForCallOrSession()) return false

        val dedupKey = "out:$senderName:$messageHash"
        if (isDuplicateAnnouncement(dedupKey)) return false

        val spoken = formatReplySentAnnouncement(senderName, detectedLanguage)
        enqueueSpeech(dedupKey, spoken, detectedLanguage.localeTag)
        return true
    }

    fun isPhoneCallActive(): Boolean {
        val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        ) {
            return true
        }
        return try {
            @Suppress("DEPRECATION")
            val state = telephonyManager?.callState ?: TelephonyManager.CALL_STATE_IDLE
            state != TelephonyManager.CALL_STATE_IDLE
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun shouldSuppressForCallOrSession(): Boolean {
        if (isPhoneCallActive()) {
            Log.i(TAG, "Suppressing WhatsApp voice announcement because a phone call is active.")
            return true
        }
        // Avoid talking over an active full-duplex Gemini Live voice call session
        if (JarvisConversationService.isSessionOn.value) {
            Log.i(TAG, "Suppressing WhatsApp TTS announcement while JARVIS live voice call is active.")
            return true
        }
        return false
    }

    private fun isDuplicateAnnouncement(key: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = recentAnnouncementKeys[key]
        if (prev != null && now - prev < 60_000L) return true
        recentAnnouncementKeys[key] = now
        if (recentAnnouncementKeys.size > 64) {
            recentAnnouncementKeys.entries.removeIf { (_, ts) -> now - ts > 5 * 60_000L }
        }
        return false
    }

    private fun enqueueSpeech(id: String, text: String, localeTag: String) {
        pendingQueue.offer(SpeechItem(id, text, localeTag))
        ensureTtsInitialized()
        if (ttsReady) {
            flushQueue()
        }
    }

    @Synchronized
    private fun flushQueue() {
        val engine = tts ?: return
        if (!ttsReady || pendingQueue.isEmpty()) return
        if (isPhoneCallActive()) {
            pendingQueue.clear()
            abandonFocus()
            return
        }
        requestTransientFocus()
        while (pendingQueue.isNotEmpty()) {
            val item = pendingQueue.poll() ?: break
            val locale = Locale.forLanguageTag(item.localeTag)
            val availability = engine.isLanguageAvailable(locale)
            if (availability >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = locale
            } else {
                engine.language = Locale("en", "IN")
            }
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, item.id)
            }
            engine.speak(item.text, TextToSpeech.QUEUE_ADD, params, item.id)
        }
    }

    private fun requestTransientFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (activeFocusRequest == null) {
                activeFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
            }
            activeFocusRequest?.let { am.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    fun shutdown() {
        pendingQueue.clear()
        abandonFocus()
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }

    companion object {
        private const val TAG = "WhatsAppVoiceAnnouncer"

        fun formatIncomingAnnouncement(
            senderName: String,
            messageText: String,
            detectedLanguage: DetectedLanguage,
            includeMessageBody: Boolean
        ): String {
            val header = when (detectedLanguage) {
                DetectedLanguage.HINDI, DetectedLanguage.HINGLISH -> "$senderName ka message aaya hai."
                DetectedLanguage.BENGALI -> "$senderName মেসেজ পাঠিয়েছেন।"
                DetectedLanguage.URDU -> "$senderName ka paigham aaya hai."
                else -> "New WhatsApp message from $senderName."
            }
            return if (includeMessageBody && messageText.isNotBlank()) {
                "$header $messageText"
            } else {
                header
            }
        }

        fun formatReplySentAnnouncement(
            senderName: String,
            detectedLanguage: DetectedLanguage
        ): String {
            return when (detectedLanguage) {
                DetectedLanguage.HINDI, DetectedLanguage.HINGLISH -> "$senderName ko reply bhej diya hai."
                DetectedLanguage.BENGALI -> "$senderName-কে উত্তর পাঠানো হয়েছে।"
                DetectedLanguage.URDU -> "$senderName ko jawab bhej diya hai."
                else -> "Reply sent to $senderName."
            }
        }
    }
}
