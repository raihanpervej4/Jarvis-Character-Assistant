package com.jarvis.assistant.data.whatsapp

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "whatsapp_messages",
    indices = [
        Index(value = ["conversationKey", "timestamp"]),
        Index(value = ["conversationKey", "messageHash"])
    ]
)
data class WhatsAppMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val conversationKey: String,
    val senderName: String,
    val conversationTitle: String,
    val isGroup: Boolean = false,
    val direction: String, // DIRECTION_INCOMING or DIRECTION_OUTGOING
    val messageText: String,
    val detectedLanguage: String = "Automatic",
    val timestamp: Long = System.currentTimeMillis(),
    val messageHash: String,
    val replyStatus: String = STATUS_RECEIVED // RECEIVED, SENT, FAILED, SKIPPED
) {
    companion object {
        const val DIRECTION_INCOMING = "INCOMING"
        const val DIRECTION_OUTGOING = "OUTGOING"
        const val STATUS_RECEIVED = "RECEIVED"
        const val STATUS_SENT = "SENT"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_SKIPPED = "SKIPPED"
    }
}

@Entity(tableName = "whatsapp_sender_profiles")
data class SenderProfileEntity(
    @PrimaryKey
    val conversationKey: String,
    val senderName: String,
    val preferredLanguage: String = "Automatic",
    val customInstructions: String = "",
    val autoReplyAllowed: Boolean = true,
    val totalAutoRepliesSent: Int = 0,
    val lastMessageTimestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "whatsapp_contact_rules")
data class ContactRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val contactPattern: String, // e.g. "Rahul" or "*" for any sender
    val triggerPattern: String, // e.g. "Boss kahan hain?" or "*" for any message from sender
    val matchType: String = MATCH_CONTAINS, // EXACT, CONTAINS, REGEX
    val behaviorMode: String = MODE_CUSTOM_REPLY, // CUSTOM_REPLY, AI_INSTRUCTION, DO_NOT_REPLY
    val responseTemplate: String = "",
    val priority: Int = 10,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val MATCH_CONTAINS = "CONTAINS"
        const val MATCH_EXACT = "EXACT"
        const val MATCH_REGEX = "REGEX"

        const val MODE_CUSTOM_REPLY = "CUSTOM_REPLY"
        const val MODE_AI_INSTRUCTION = "AI_INSTRUCTION"
        const val MODE_DO_NOT_REPLY = "DO_NOT_REPLY"
    }
}

@Entity(
    tableName = "whatsapp_activity_logs",
    indices = [Index(value = ["timestamp"])]
)
data class AutomationLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val conversationKey: String = "",
    val senderName: String = "",
    val eventType: String,
    val summary: String,
    val details: String = ""
) {
    companion object {
        const val EVENT_NOTIFICATION = "NOTIFICATION"
        const val EVENT_RULE_MATCH = "RULE_MATCH"
        const val EVENT_GEMINI_REPLY = "GEMINI_REPLY"
        const val EVENT_REPLY_SENT = "REPLY_SENT"
        const val EVENT_REPLY_FAILED = "REPLY_FAILED"
        const val EVENT_SAFETY_SKIP = "SAFETY_SKIP"
        const val EVENT_ANNOUNCEMENT = "ANNOUNCEMENT"
    }
}
