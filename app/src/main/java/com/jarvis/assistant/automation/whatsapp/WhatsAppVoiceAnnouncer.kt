package com.jarvis.assistant.automation.whatsapp

import android.content.Context
import android.media.AudioManager
import android.telephony.TelephonyManager
import android.util.Log
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Queued multilingual announcer for incoming WhatsApp messages and sent replies.
 * Delegates speech to [IndianFemaleVoiceSpeaker] so notifications share the single unified
 * ElevenLabs / natural assistant voice across the entire app instead of launching a separate TTS.
 */
class WhatsAppVoiceAnnouncer(
    context: Context,
    private val settings: AutomationSettings
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val recentAnnouncementKeys = ConcurrentHashMap<String, Long>()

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
        val norm = localeTag.trim().lowercase(Locale.ROOT)
        val langCode = when {
            norm.startsWith("bn") -> "bn"
            norm.startsWith("en") -> "en"
            else -> "hi"
        }
        IndianFemaleVoiceSpeaker.speak(
            context = appContext,
            utteranceId = id,
            text = text,
            languageCode = langCode,
            allowOverMusic = true,
            respectDnd = true
        )
    }

    fun shutdown() {
        recentAnnouncementKeys.clear()
        IndianFemaleVoiceSpeaker.stopSpeaking(stopElevenLabs = false)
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
