package com.jarvis.assistant.automation.whatsapp

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.jarvis.assistant.JarvisApp
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent event-driven Android NotificationListenerService that monitors WhatsApp notifications
 * (normal & Business) in background and locked-screen states, extracts MessagingStyle & inline
 * RemoteInput actions, deduplicates re-posted messages, and delegates to WhatsAppAutomationManager.
 */
class JarvisNotificationService : NotificationListenerService() {

    private val lastTimestampByConversation = ConcurrentHashMap<String, Long>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "JarvisNotificationService connected.")
        (application as? JarvisApp)?.whatsAppAutomationManager?.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "JarvisNotificationService disconnected.")
        (application as? JarvisApp)?.whatsAppAutomationManager?.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(ComponentName(this, JarvisNotificationService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "requestRebind failed", e)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        if (sbn.packageName !in WHATSAPP_PACKAGES) return
        (application as? JarvisApp)?.whatsAppAutomationManager?.onNotificationRemoved(sbn.key)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        val app = application as? JarvisApp ?: return
        // Quietly store recent notifications for Smart Notification Reader (never speaks automatically)
        app.smartNotificationReaderManager.onNotificationPosted(sbn)

        if (sbn.packageName !in WHATSAPP_PACKAGES) return

        val manager = app.whatsAppAutomationManager
        val notification = sbn.notification ?: return

        // Ignore summary group banners, ongoing calls, and transient status notifications
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if (notification.category == Notification.CATEGORY_CALL) return

        val extracted = extractIncomingMessages(sbn, notification) ?: return
        val replyAction = extractReplyAction(notification)

        val replyTarget = WhatsAppReplyTarget(
            conversationKey = extracted.conversationKey,
            notificationKey = sbn.key,
            senderName = extracted.senderName,
            conversationTitle = extracted.conversationTitle,
            pendingIntent = replyAction?.actionIntent,
            remoteInputs = replyAction?.remoteInputs ?: emptyArray(),
            supportsInlineReply = extracted.supportsInlineFormat && replyAction != null && !replyAction.remoteInputs.isNullOrEmpty(),
            postedAtMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        )

        for (msg in extracted.messages) {
            val prevTs = lastTimestampByConversation[extracted.conversationKey] ?: 0L
            if (msg.timestamp <= prevTs) continue
            lastTimestampByConversation[extracted.conversationKey] = msg.timestamp
            manager.onIncomingNotification(msg, replyTarget)
        }
    }

    private data class ExtractedBatch(
        val conversationKey: String,
        val senderName: String,
        val conversationTitle: String,
        val isGroup: Boolean,
        val supportsInlineFormat: Boolean,
        val messages: List<IncomingWhatsAppMessage>
    )

    private fun extractIncomingMessages(
        sbn: StatusBarNotification,
        notification: Notification
    ): ExtractedBatch? {
        val extras = notification.extras ?: return null
        val messagingStyle = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        } catch (_: Exception) {
            null
        }

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            val selfName = messagingStyle.user.name?.toString()?.trim().orEmpty()
            val conversationTitle = messagingStyle.conversationTitle?.toString()?.trim().orEmpty()
            val isGroup = messagingStyle.isGroupConversation || conversationTitle.isNotBlank()

            val incomingOnly = messagingStyle.messages.filter { m ->
                val author = m.person?.name?.toString()?.trim().orEmpty()
                val text = m.text?.toString()?.trim().orEmpty()
                if (text.isBlank() || isIgnoredWhatsAppStatusText(text)) return@filter false
                if (author.equals("You", ignoreCase = true) ||
                    author.equals("আমি", ignoreCase = true) ||
                    author.equals("मैं", ignoreCase = true) ||
                    (selfName.isNotBlank() && author.equals(selfName, ignoreCase = true))
                ) {
                    return@filter false
                }
                true
            }

            if (incomingOnly.isEmpty()) return null

            val lastIncoming = incomingOnly.last()
            val rawSender = lastIncoming.person?.name?.toString()?.trim()
                ?.ifBlank { null }
                ?: conversationTitle.ifBlank { extras.getString(Notification.EXTRA_TITLE)?.trim().orEmpty() }

            if (rawSender.isBlank() || isIgnoredSenderTitle(rawSender)) return null
            val effectiveTitle = conversationTitle.ifBlank { rawSender }
            val convKey = WhatsAppSafetyFilter.normalizeConversationKey(rawSender, effectiveTitle)

            val msgs = incomingOnly.takeLast(4).mapIndexed { index, m ->
                val sender = m.person?.name?.toString()?.trim()?.ifBlank { rawSender } ?: rawSender
                val text = m.text?.toString()?.trim().orEmpty()
                val ts = (m.timestamp.takeIf { it > 0L } ?: sbn.postTime) + index
                IncomingWhatsAppMessage(
                    conversationKey = convKey,
                    notificationKey = sbn.key,
                    senderName = sender,
                    conversationTitle = effectiveTitle,
                    isGroup = isGroup,
                    messageText = text,
                    timestamp = ts,
                    messageHash = WhatsAppSafetyFilter.computeMessageHash(convKey, "$text@$ts")
                )
            }

            return ExtractedBatch(
                conversationKey = convKey,
                senderName = rawSender,
                conversationTitle = effectiveTitle,
                isGroup = isGroup,
                supportsInlineFormat = true,
                messages = msgs
            )
        }

        // Standard / bundled notification fallback
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val bodyText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotBlank() } }
            .orEmpty()

        if (title.isBlank() || isIgnoredSenderTitle(title)) return null

        val candidateText = when {
            bigText.isNotBlank() -> bigText
            bodyText.isNotBlank() -> bodyText
            textLines.isNotEmpty() -> textLines.last()
            else -> ""
        }
        if (candidateText.isBlank() || isIgnoredWhatsAppStatusText(candidateText)) return null
        if (isSummaryText(candidateText)) return null

        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
            ?.ifBlank { title } ?: title
        val convKey = WhatsAppSafetyFilter.normalizeConversationKey(title, convTitle)
        val ts = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()

        return ExtractedBatch(
            conversationKey = convKey,
            senderName = title,
            conversationTitle = convTitle,
            isGroup = convTitle != title,
            supportsInlineFormat = !isBundledAggregateNotification(candidateText, title),
            messages = listOf(
                IncomingWhatsAppMessage(
                    conversationKey = convKey,
                    notificationKey = sbn.key,
                    senderName = title,
                    conversationTitle = convTitle,
                    isGroup = convTitle != title,
                    messageText = candidateText,
                    timestamp = ts,
                    messageHash = WhatsAppSafetyFilter.computeMessageHash(convKey, "$candidateText@$ts")
                )
            )
        )
    }

    private fun extractReplyAction(notification: Notification): NotificationCompat.Action? {
        val actions = NotificationCompat.getActionCount(notification)
        for (i in 0 until actions) {
            val action = NotificationCompat.getAction(notification, i) ?: continue
            val inputs = action.remoteInputs
            if (!inputs.isNullOrEmpty()) {
                return action
            }
        }
        val wearableActions = NotificationCompat.WearableExtender(notification).actions
        for (action in wearableActions) {
            val inputs: Array<RemoteInput>? = action.remoteInputs
            if (!inputs.isNullOrEmpty()) {
                return action
            }
        }
        return null
    }

    private fun isIgnoredSenderTitle(title: String): Boolean {
        val lower = title.lowercase(Locale.ROOT).trim()
        return lower == "whatsapp" || lower == "whatsapp business" || lower == "finished backup"
    }

    private fun isIgnoredWhatsAppStatusText(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT).trim()
        return lower.contains("checking for new messages") ||
            lower.contains("whatsapp web is currently active") ||
            lower.contains("backing up messages") ||
            lower.contains("backup in progress") ||
            lower.contains("incoming voice call") ||
            lower.contains("incoming video call") ||
            lower.contains("ongoing voice call") ||
            lower.contains("ongoing video call") ||
            lower.contains("missed voice call") ||
            lower.contains("missed video call") ||
            lower.contains("you deleted this message") ||
            lower.contains("this message was deleted")
    }

    private fun isSummaryText(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return Regex("\\d+\\s+new\\s+messages").containsMatchIn(lower) ||
            Regex("\\d+\\s+messages\\s+from\\s+\\d+\\s+chats").containsMatchIn(lower)
    }

    private fun isBundledAggregateNotification(text: String, title: String): Boolean {
        return title.equals("WhatsApp", ignoreCase = true) || isSummaryText(text)
    }

    companion object {
        private const val TAG = "JarvisNotifService"
        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}
