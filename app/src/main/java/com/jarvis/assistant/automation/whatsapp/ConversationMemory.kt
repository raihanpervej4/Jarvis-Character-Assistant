package com.jarvis.assistant.automation.whatsapp

import com.jarvis.assistant.data.whatsapp.AutomationLogEntity
import com.jarvis.assistant.data.whatsapp.SenderProfileEntity
import com.jarvis.assistant.data.whatsapp.WhatsAppAutomationDao
import com.jarvis.assistant.data.whatsapp.WhatsAppMessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * Room-backed contact-wise conversation history, sender profiles, duplicate protection,
 * and automation activity logging.
 */
class ConversationMemory(private val dao: WhatsAppAutomationDao) {

    fun observeSenderProfiles(): Flow<List<SenderProfileEntity>> = dao.observeSenderProfiles()

    fun observeRecentLogs(limit: Int = 80): Flow<List<AutomationLogEntity>> = dao.observeRecentLogs(limit)

    suspend fun getSenderProfile(conversationKey: String): SenderProfileEntity? =
        dao.getSenderProfile(conversationKey)

    suspend fun getOrCreateSenderProfile(
        conversationKey: String,
        senderName: String,
        detectedLanguage: DetectedLanguage
    ): SenderProfileEntity {
        val existing = dao.getSenderProfile(conversationKey)
        if (existing != null) {
            val updated = existing.copy(
                senderName = senderName.ifBlank { existing.senderName },
                preferredLanguage = if (existing.preferredLanguage == "Automatic" && detectedLanguage != DetectedLanguage.OTHER) {
                    detectedLanguage.displayName
                } else {
                    existing.preferredLanguage
                },
                lastMessageTimestamp = System.currentTimeMillis()
            )
            dao.upsertSenderProfile(updated)
            return updated
        }
        val created = SenderProfileEntity(
            conversationKey = conversationKey,
            senderName = senderName,
            preferredLanguage = detectedLanguage.displayName,
            lastMessageTimestamp = System.currentTimeMillis()
        )
        dao.upsertSenderProfile(created)
        return created
    }

    suspend fun updateSenderInstructions(conversationKey: String, senderName: String, instructions: String) {
        val existing = dao.getSenderProfile(conversationKey) ?: SenderProfileEntity(
            conversationKey = conversationKey,
            senderName = senderName
        )
        dao.upsertSenderProfile(existing.copy(customInstructions = instructions.trim()))
    }

    suspend fun setContactAutoReplyAllowed(conversationKey: String, senderName: String, allowed: Boolean) {
        val existing = dao.getSenderProfile(conversationKey) ?: SenderProfileEntity(
            conversationKey = conversationKey,
            senderName = senderName
        )
        dao.upsertSenderProfile(existing.copy(autoReplyAllowed = allowed))
    }

    suspend fun isDuplicateIncomingMessage(
        conversationKey: String,
        messageHash: String,
        dedupWindowMs: Long = 10 * 60_000L
    ): Boolean {
        val since = System.currentTimeMillis() - dedupWindowMs
        return dao.hasRecentMessageHash(conversationKey, messageHash, since)
    }

    suspend fun recordIncomingMessage(
        conversationKey: String,
        senderName: String,
        conversationTitle: String,
        isGroup: Boolean,
        messageText: String,
        detectedLanguage: DetectedLanguage,
        timestamp: Long,
        messageHash: String,
        status: String = WhatsAppMessageEntity.STATUS_RECEIVED
    ) {
        dao.insertMessage(
            WhatsAppMessageEntity(
                conversationKey = conversationKey,
                senderName = senderName,
                conversationTitle = conversationTitle,
                isGroup = isGroup,
                direction = WhatsAppMessageEntity.DIRECTION_INCOMING,
                messageText = messageText,
                detectedLanguage = detectedLanguage.displayName,
                timestamp = timestamp,
                messageHash = messageHash,
                replyStatus = status
            )
        )
    }

    suspend fun recordOutgoingReply(
        conversationKey: String,
        senderName: String,
        conversationTitle: String,
        isGroup: Boolean,
        replyText: String,
        language: String,
        sent: Boolean
    ) {
        val hash = WhatsAppSafetyFilter.computeMessageHash("JARVIS", replyText)
        dao.insertMessage(
            WhatsAppMessageEntity(
                conversationKey = conversationKey,
                senderName = "JARVIS",
                conversationTitle = conversationTitle,
                isGroup = isGroup,
                direction = WhatsAppMessageEntity.DIRECTION_OUTGOING,
                messageText = replyText,
                detectedLanguage = language,
                timestamp = System.currentTimeMillis(),
                messageHash = hash,
                replyStatus = if (sent) WhatsAppMessageEntity.STATUS_SENT else WhatsAppMessageEntity.STATUS_FAILED
            )
        )
        if (sent) {
            val profile = dao.getSenderProfile(conversationKey)
            if (profile != null) {
                dao.upsertSenderProfile(
                    profile.copy(
                        totalAutoRepliesSent = profile.totalAutoRepliesSent + 1,
                        lastMessageTimestamp = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun getRecentConversationHistory(conversationKey: String, limit: Int): List<WhatsAppMessageEntity> {
        return dao.getRecentMessagesForConversation(conversationKey, limit).reversed()
    }

    suspend fun getRecentOutgoingReplies(conversationKey: String, limit: Int = 6): List<String> {
        return dao.getRecentMessagesByDirection(
            conversationKey = conversationKey,
            direction = WhatsAppMessageEntity.DIRECTION_OUTGOING,
            limit = limit
        ).map { it.messageText }
    }

    suspend fun isDuplicateOutgoingReply(conversationKey: String, candidateReply: String): Boolean {
        val recent = getRecentOutgoingReplies(conversationKey, limit = 3)
        val normCandidate = candidateReply.lowercase().replace(Regex("\\s+"), " ").trim()
        return recent.any { prev ->
            prev.lowercase().replace(Regex("\\s+"), " ").trim() == normCandidate
        }
    }

    suspend fun canReplyWithinConversationCap(conversationKey: String, maxMessagesPerConversation: Int): Boolean {
        val oneHourAgo = System.currentTimeMillis() - 60 * 60_000L
        val sentCount = dao.countOutgoingRepliesSince(conversationKey, oneHourAgo)
        return sentCount < maxMessagesPerConversation
    }

    suspend fun logEvent(
        eventType: String,
        senderName: String,
        conversationKey: String,
        summary: String,
        details: String = ""
    ) {
        dao.insertLog(
            AutomationLogEntity(
                timestamp = System.currentTimeMillis(),
                conversationKey = conversationKey,
                senderName = senderName,
                eventType = eventType,
                summary = summary,
                details = details
            )
        )
    }

    suspend fun clearConversation(conversationKey: String) {
        dao.deleteMessagesForConversation(conversationKey)
        dao.deleteSenderProfile(conversationKey)
    }

    suspend fun clearAllMemory() {
        dao.clearAllMessages()
        dao.clearAllSenderProfiles()
    }

    suspend fun clearAllLogs() {
        dao.clearAllLogs()
    }

    suspend fun pruneOldData(maxAgeMs: Long = 14L * 24 * 60 * 60_000L) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        dao.deleteOldMessages(cutoff)
        dao.deleteOldLogs(cutoff)
    }
}
