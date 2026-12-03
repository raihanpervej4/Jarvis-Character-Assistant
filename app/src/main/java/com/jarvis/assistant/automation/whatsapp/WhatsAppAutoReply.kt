package com.jarvis.assistant.automation.whatsapp

import com.jarvis.assistant.data.whatsapp.AutomationLogEntity
import com.jarvis.assistant.data.whatsapp.WhatsAppMessageEntity

data class IncomingWhatsAppMessage(
    val conversationKey: String,
    val notificationKey: String,
    val senderName: String,
    val conversationTitle: String,
    val isGroup: Boolean,
    val messageText: String,
    val timestamp: Long,
    val messageHash: String
)

/**
 * Pipeline coordinator that turns incoming WhatsApp message batches into validated,
 * rule-prioritized, context-aware multilingual auto-replies.
 */
class WhatsAppAutoReply(
    private val settings: AutomationSettings,
    private val conversationMemory: ConversationMemory,
    private val contactRuleEngine: ContactRuleEngine,
    private val geminiReplyEngine: GeminiReplyEngine,
    private val replySender: WhatsAppReplySender,
    private val voiceAnnouncer: WhatsAppVoiceAnnouncer,
    private val onStatusUpdate: (AutomationServiceStatus, String, String?) -> Unit
) {

    suspend fun processMessageBatch(
        conversationKey: String,
        senderName: String,
        conversationTitle: String,
        isGroup: Boolean,
        batch: List<IncomingWhatsAppMessage>
    ) {
        if (batch.isEmpty()) return
        val combinedText = batch.joinToString("\n") { it.messageText.trim() }.trim()
        if (combinedText.isBlank()) return

        val latest = batch.last()
        val detectedLang = WhatsAppSafetyFilter.detectLanguage(combinedText)

        onStatusUpdate(
            AutomationServiceStatus.PROCESSING_MESSAGE,
            "Processing message from $senderName",
            senderName
        )

        val profile = conversationMemory.getOrCreateSenderProfile(
            conversationKey = conversationKey,
            senderName = senderName,
            detectedLanguage = detectedLang
        )

        // Optional voice announcement of incoming message (never interrupts active phone call)
        voiceAnnouncer.announceIncomingMessage(
            senderName = senderName,
            messageText = combinedText,
            detectedLanguage = detectedLang,
            messageHash = latest.messageHash
        )

        // Safety & spam filter check (PDF Section 10)
        val safetyResult = WhatsAppSafetyFilter.evaluateIncomingSafety(combinedText)
        if (!safetyResult.safe) {
            conversationMemory.logEvent(
                AutomationLogEntity.EVENT_SAFETY_SKIP,
                senderName,
                conversationKey,
                "Skipped unsafe/spam message from $senderName",
                safetyResult.reason
            )
            onStatusUpdate(
                AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                "Safety filter skipped reply for $senderName (${safetyResult.reason})",
                null
            )
            return
        }

        // Per-contact restriction check
        if (!profile.autoReplyAllowed) {
            conversationMemory.logEvent(
                AutomationLogEntity.EVENT_SAFETY_SKIP,
                senderName,
                conversationKey,
                "Auto-reply disabled for $senderName by contact restriction"
            )
            onStatusUpdate(
                AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                "Contact restriction skipped $senderName",
                null
            )
            return
        }

        // Check master Auto-Reply toggle (if user only wants monitoring/voice announcements)
        if (!settings.isAutomaticReplyEnabled) {
            conversationMemory.logEvent(
                AutomationLogEntity.EVENT_NOTIFICATION,
                senderName,
                conversationKey,
                "Recorded message from $senderName (Automatic Reply is OFF)"
            )
            onStatusUpdate(
                AutomationServiceStatus.RUNNING,
                "Logged message from $senderName (Auto-Reply OFF)",
                null
            )
            return
        }

        // Enforce per-conversation max messages cap
        val maxMsgs = settings.maxMessagesPerConversation
        if (!conversationMemory.canReplyWithinConversationCap(conversationKey, maxMsgs)) {
            conversationMemory.logEvent(
                AutomationLogEntity.EVENT_SAFETY_SKIP,
                senderName,
                conversationKey,
                "Max messages limit ($maxMsgs/hr) reached for $senderName"
            )
            onStatusUpdate(
                AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                "Reply cap ($maxMsgs) reached for $senderName",
                null
            )
            return
        }

        // Evaluate personalized sender rules FIRST (higher priority than generic Gemini)
        val ruleResult = contactRuleEngine.evaluate(senderName, conversationTitle, combinedText)
        var ruleInstruction: String? = null
        var candidateReply: String? = null
        var replyLanguageLabel = detectedLang.displayName

        when (ruleResult) {
            is RuleEvaluationResult.DoNotReply -> {
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_RULE_MATCH,
                    senderName,
                    conversationKey,
                    "Matched Do-Not-Reply rule for $senderName"
                )
                onStatusUpdate(
                    AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                    "Skipped $senderName due to contact rule",
                    null
                )
                return
            }
            is RuleEvaluationResult.CustomReply -> {
                candidateReply = ruleResult.replyText
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_RULE_MATCH,
                    senderName,
                    conversationKey,
                    "Personalized rule matched for $senderName",
                    candidateReply
                )
            }
            is RuleEvaluationResult.AiInstruction -> {
                ruleInstruction = ruleResult.instruction
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_RULE_MATCH,
                    senderName,
                    conversationKey,
                    "Applied custom AI instruction rule for $senderName",
                    ruleInstruction
                )
            }
            RuleEvaluationResult.NoMatch -> Unit
        }

        // If no deterministic custom reply matched, invoke Gemini Brain if enabled
        if (candidateReply == null) {
            if (!settings.isGeminiBrainEnabled) {
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_SAFETY_SKIP,
                    senderName,
                    conversationKey,
                    "Gemini Brain is OFF and no custom rule matched $senderName"
                )
                onStatusUpdate(
                    AutomationServiceStatus.RUNNING,
                    "Gemini Brain OFF — no reply generated for $senderName",
                    null
                )
                return
            }

            onStatusUpdate(
                AutomationServiceStatus.GENERATING_REPLY,
                "Generating ${detectedLang.displayName} reply for $senderName",
                senderName
            )

            val historyLimit = settings.maxMessagesPerConversation.coerceIn(4, 25)
            val recentHistory = conversationMemory.getRecentConversationHistory(conversationKey, historyLimit)
            val recentOutgoing = conversationMemory.getRecentOutgoingReplies(conversationKey, 6)

            when (
                val aiResult = geminiReplyEngine.generateReply(
                    senderName = senderName,
                    conversationTitle = conversationTitle,
                    isGroup = isGroup,
                    incomingMessages = batch.map { it.messageText },
                    recentHistory = recentHistory,
                    recentOutgoingReplies = recentOutgoing,
                    senderProfile = profile,
                    ruleInstruction = ruleInstruction,
                    configuredLanguage = settings.replyLanguage,
                    detectedLanguage = detectedLang
                )
            ) {
                is GeminiReplyOutcome.Success -> {
                    candidateReply = aiResult.replyText
                    replyLanguageLabel = aiResult.detectedLanguage
                    conversationMemory.logEvent(
                        AutomationLogEntity.EVENT_GEMINI_REPLY,
                        senderName,
                        conversationKey,
                        "Gemini generated reply (${aiResult.detectedLanguage})",
                        aiResult.replyText
                    )
                }
                is GeminiReplyOutcome.Skipped -> {
                    conversationMemory.logEvent(
                        AutomationLogEntity.EVENT_SAFETY_SKIP,
                        senderName,
                        conversationKey,
                        "Gemini skipped reply for $senderName",
                        aiResult.reason
                    )
                    onStatusUpdate(
                        AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                        "Gemini skipped $senderName: ${aiResult.reason}",
                        null
                    )
                    return
                }
                is GeminiReplyOutcome.Error -> {
                    conversationMemory.logEvent(
                        AutomationLogEntity.EVENT_REPLY_FAILED,
                        senderName,
                        conversationKey,
                        "Gemini error for $senderName",
                        aiResult.message
                    )
                    onStatusUpdate(
                        AutomationServiceStatus.REPLY_FAILED,
                        aiResult.message,
                        senderName
                    )
                    return
                }
            }
        }

        val finalReply = candidateReply?.trim().orEmpty()
        if (finalReply.isBlank()) {
            onStatusUpdate(
                AutomationServiceStatus.REPLY_FAILED,
                "Generated reply was empty for $senderName",
                senderName
            )
            return
        }

        // Prevent duplicate replies
        if (conversationMemory.isDuplicateOutgoingReply(conversationKey, finalReply)) {
            conversationMemory.logEvent(
                AutomationLogEntity.EVENT_SAFETY_SKIP,
                senderName,
                conversationKey,
                "Duplicate reply suppressed for $senderName",
                finalReply
            )
            onStatusUpdate(
                AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                "Duplicate reply avoided for $senderName",
                null
            )
            return
        }

        // Dispatch reply via Android RemoteInput and honestly record real delivery status
        val sendResult = replySender.sendReply(
            conversationKey = conversationKey,
            expectedSenderOrTitle = conversationTitle.ifBlank { senderName },
            replyText = finalReply
        )

        when (sendResult) {
            is ReplySendResult.Sent -> {
                conversationMemory.recordOutgoingReply(
                    conversationKey = conversationKey,
                    senderName = senderName,
                    conversationTitle = conversationTitle,
                    isGroup = isGroup,
                    replyText = finalReply,
                    language = replyLanguageLabel,
                    sent = true
                )
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_REPLY_SENT,
                    senderName,
                    conversationKey,
                    "Reply sent to $senderName ($replyLanguageLabel)",
                    finalReply
                )
                voiceAnnouncer.announceReplySent(
                    senderName = senderName,
                    detectedLanguage = detectedLang,
                    messageHash = latest.messageHash
                )
                onStatusUpdate(
                    AutomationServiceStatus.REPLY_SENT,
                    "Reply sent to $senderName",
                    senderName
                )
            }
            is ReplySendResult.DuplicatePrevented -> {
                conversationMemory.logEvent(
                    AutomationLogEntity.EVENT_SAFETY_SKIP,
                    senderName,
                    conversationKey,
                    sendResult.reason
                )
                onStatusUpdate(
                    AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                    sendResult.reason,
                    null
                )
            }
            is ReplySendResult.MissingReplyAction -> reportSendFailure(conversationKey, senderName, conversationTitle, isGroup, finalReply, replyLanguageLabel, sendResult.reason)
            is ReplySendResult.UnsupportedNotificationFormat -> reportSendFailure(conversationKey, senderName, conversationTitle, isGroup, finalReply, replyLanguageLabel, sendResult.reason)
            is ReplySendResult.ExpiredNotification -> reportSendFailure(conversationKey, senderName, conversationTitle, isGroup, finalReply, replyLanguageLabel, sendResult.reason)
            is ReplySendResult.SendFailed -> reportSendFailure(conversationKey, senderName, conversationTitle, isGroup, finalReply, replyLanguageLabel, sendResult.reason)
        }
    }

    private suspend fun reportSendFailure(
        conversationKey: String,
        senderName: String,
        conversationTitle: String,
        isGroup: Boolean,
        replyText: String,
        language: String,
        reason: String
    ) {
        conversationMemory.recordOutgoingReply(
            conversationKey = conversationKey,
            senderName = senderName,
            conversationTitle = conversationTitle,
            isGroup = isGroup,
            replyText = replyText,
            language = language,
            sent = false
        )
        conversationMemory.logEvent(
            AutomationLogEntity.EVENT_REPLY_FAILED,
            senderName,
            conversationKey,
            "Reply failed for $senderName: $reason",
            replyText
        )
        onStatusUpdate(
            AutomationServiceStatus.REPLY_FAILED,
            "Reply failed for $senderName: $reason",
            senderName
        )
    }
}
