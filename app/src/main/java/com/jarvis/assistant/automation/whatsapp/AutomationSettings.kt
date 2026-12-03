package com.jarvis.assistant.automation.whatsapp

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AutomationServiceStatus(val label: String) {
    STOPPED("Stopped"),
    RUNNING("Running"),
    WAITING_FOR_NOTIFICATION("Waiting for notification"),
    PROCESSING_MESSAGE("Processing message"),
    GENERATING_REPLY("Generating reply"),
    REPLY_SENT("Reply sent"),
    REPLY_FAILED("Reply failed")
}

data class AutomationStatusSnapshot(
    val status: AutomationServiceStatus = AutomationServiceStatus.STOPPED,
    val detail: String = "WhatsApp automation is turned off.",
    val activeSender: String? = null,
    val lastUpdatedMs: Long = System.currentTimeMillis(),
    val listenerConnected: Boolean = false
)

data class WhatsAppAutomationConfig(
    val whatsAppAutomationEnabled: Boolean = false,
    val geminiBrainEnabled: Boolean = true,
    val automaticReplyEnabled: Boolean = false,
    val voiceAnnouncementEnabled: Boolean = false,
    val readIncomingMessagesEnabled: Boolean = true,
    val announceRepliesEnabled: Boolean = true,
    val replyLanguage: String = AutomationSettings.LANGUAGE_AUTOMATIC,
    val aiReplyDelaySeconds: Int = 2,
    val maxMessagesPerConversation: Int = 15
)

/**
 * Persistent configuration and live status store for JARVIS WhatsApp Automation.
 * Automation & Automatic Reply default to OFF until enabled in Settings or via voice command.
 */
class AutomationSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<WhatsAppAutomationConfig> = _config.asStateFlow()

    var isWhatsAppAutomationEnabled: Boolean
        get() = prefs.getBoolean(KEY_WHATSAPP_AUTOMATION_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WHATSAPP_AUTOMATION_ENABLED, value).apply()
            publishConfig()
        }

    var isGeminiBrainEnabled: Boolean
        get() = prefs.getBoolean(KEY_GEMINI_BRAIN_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GEMINI_BRAIN_ENABLED, value).apply()
            publishConfig()
        }

    var isAutomaticReplyEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTOMATIC_REPLY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTOMATIC_REPLY_ENABLED, value).apply()
            publishConfig()
        }

    var isVoiceAnnouncementEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICE_ANNOUNCEMENT_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_VOICE_ANNOUNCEMENT_ENABLED, value).apply()
            publishConfig()
        }

    var isReadIncomingMessagesEnabled: Boolean
        get() = prefs.getBoolean(KEY_READ_INCOMING_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_READ_INCOMING_ENABLED, value).apply()
            publishConfig()
        }

    var isAnnounceRepliesEnabled: Boolean
        get() = prefs.getBoolean(KEY_ANNOUNCE_REPLIES_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ANNOUNCE_REPLIES_ENABLED, value).apply()
            publishConfig()
        }

    var replyLanguage: String
        get() = prefs.getString(KEY_REPLY_LANGUAGE, LANGUAGE_AUTOMATIC)?.ifBlank { LANGUAGE_AUTOMATIC }
            ?: LANGUAGE_AUTOMATIC
        set(value) {
            val clean = value.trim().ifBlank { LANGUAGE_AUTOMATIC }
            prefs.edit().putString(KEY_REPLY_LANGUAGE, clean).apply()
            publishConfig()
        }

    var aiReplyDelaySeconds: Int
        get() = prefs.getInt(KEY_AI_REPLY_DELAY_SECONDS, 2).coerceIn(1, 30)
        set(value) {
            prefs.edit().putInt(KEY_AI_REPLY_DELAY_SECONDS, value.coerceIn(1, 30)).apply()
            publishConfig()
        }

    var maxMessagesPerConversation: Int
        get() = prefs.getInt(KEY_MAX_MESSAGES_PER_CONVERSATION, 15).coerceIn(1, 100)
        set(value) {
            prefs.edit().putInt(KEY_MAX_MESSAGES_PER_CONVERSATION, value.coerceIn(1, 100)).apply()
            publishConfig()
        }

    fun readConfig(): WhatsAppAutomationConfig = WhatsAppAutomationConfig(
        whatsAppAutomationEnabled = isWhatsAppAutomationEnabled,
        geminiBrainEnabled = isGeminiBrainEnabled,
        automaticReplyEnabled = isAutomaticReplyEnabled,
        voiceAnnouncementEnabled = isVoiceAnnouncementEnabled,
        readIncomingMessagesEnabled = isReadIncomingMessagesEnabled,
        announceRepliesEnabled = isAnnounceRepliesEnabled,
        replyLanguage = replyLanguage,
        aiReplyDelaySeconds = aiReplyDelaySeconds,
        maxMessagesPerConversation = maxMessagesPerConversation
    )

    private fun publishConfig() {
        _config.value = readConfig()
    }

    companion object {
        private const val PREF_NAME = "jarvis_whatsapp_automation_prefs"
        private const val KEY_WHATSAPP_AUTOMATION_ENABLED = "wa_automation_enabled"
        private const val KEY_GEMINI_BRAIN_ENABLED = "wa_gemini_brain_enabled"
        private const val KEY_AUTOMATIC_REPLY_ENABLED = "wa_automatic_reply_enabled"
        private const val KEY_VOICE_ANNOUNCEMENT_ENABLED = "wa_voice_announcement_enabled"
        private const val KEY_READ_INCOMING_ENABLED = "wa_read_incoming_enabled"
        private const val KEY_ANNOUNCE_REPLIES_ENABLED = "wa_announce_replies_enabled"
        private const val KEY_REPLY_LANGUAGE = "wa_reply_language"
        private const val KEY_AI_REPLY_DELAY_SECONDS = "wa_ai_reply_delay_sec"
        private const val KEY_MAX_MESSAGES_PER_CONVERSATION = "wa_max_messages_per_conv"

        const val LANGUAGE_AUTOMATIC = "Automatic"
        val SUPPORTED_REPLY_LANGUAGES = listOf(
            LANGUAGE_AUTOMATIC,
            "English",
            "Hindi",
            "Hinglish",
            "Bengali",
            "Urdu"
        )
    }
}
