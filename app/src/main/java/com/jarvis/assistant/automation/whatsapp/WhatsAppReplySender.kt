package com.jarvis.assistant.automation.whatsapp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.RemoteInput
import java.util.concurrent.ConcurrentHashMap

data class WhatsAppReplyTarget(
    val conversationKey: String,
    val notificationKey: String,
    val senderName: String,
    val conversationTitle: String,
    val pendingIntent: PendingIntent?,
    val remoteInputs: Array<RemoteInput>,
    val supportsInlineReply: Boolean,
    val postedAtMs: Long
)

sealed class ReplySendResult {
    data class Sent(val target: WhatsAppReplyTarget) : ReplySendResult()
    data class MissingReplyAction(val reason: String) : ReplySendResult()
    data class UnsupportedNotificationFormat(val reason: String) : ReplySendResult()
    data class ExpiredNotification(val reason: String) : ReplySendResult()
    data class SendFailed(val reason: String) : ReplySendResult()
    data class DuplicatePrevented(val reason: String) : ReplySendResult()
}

/**
 * Safely dispatches inline WhatsApp replies via Android RemoteInput while verifying target
 * conversation identity, notification freshness, and duplicate prevention.
 */
class WhatsAppReplySender(private val context: Context) {

    private val activeTargets = ConcurrentHashMap<String, WhatsAppReplyTarget>()
    private val activeKeysByNotificationKey = ConcurrentHashMap<String, String>()
    private val recentlySentReplies = ConcurrentHashMap<String, Long>()

    fun registerReplyTarget(target: WhatsAppReplyTarget) {
        activeTargets[target.conversationKey] = target
        if (target.notificationKey.isNotBlank()) {
            activeKeysByNotificationKey[target.notificationKey] = target.conversationKey
        }
    }

    fun onNotificationRemoved(notificationKey: String) {
        val convKey = activeKeysByNotificationKey.remove(notificationKey) ?: return
        val existing = activeTargets[convKey]
        if (existing != null && existing.notificationKey == notificationKey) {
            activeTargets.remove(convKey)
        }
    }

    fun hasActiveTarget(conversationKey: String): Boolean = activeTargets.containsKey(conversationKey)

    fun sendReply(
        conversationKey: String,
        expectedSenderOrTitle: String,
        replyText: String,
        maxTargetAgeMs: Long = 12 * 60_000L
    ): ReplySendResult {
        val cleanReply = replyText.trim()
        if (cleanReply.isBlank()) {
            return ReplySendResult.SendFailed("Generated reply was empty.")
        }

        val target = activeTargets[conversationKey]
            ?: return ReplySendResult.ExpiredNotification("Notification for '$expectedSenderOrTitle' is no longer active or already dismissed.")

        // Ensure strict contact match so we never send a reply to the wrong conversation
        val targetNormKey = WhatsAppSafetyFilter.normalizeConversationKey(target.senderName, target.conversationTitle)
        if (target.conversationKey != conversationKey && targetNormKey != conversationKey) {
            return ReplySendResult.SendFailed("Conversation mismatch prevented replying to the wrong contact.")
        }

        val ageMs = System.currentTimeMillis() - target.postedAtMs
        if (ageMs > maxTargetAgeMs) {
            activeTargets.remove(conversationKey)
            return ReplySendResult.ExpiredNotification("WhatsApp notification expired (${ageMs / 1000}s old).")
        }

        if (!target.supportsInlineReply) {
            return ReplySendResult.UnsupportedNotificationFormat("WhatsApp notification format does not expose inline reply.")
        }

        val actionIntent = target.pendingIntent
        if (actionIntent == null || target.remoteInputs.isEmpty()) {
            return ReplySendResult.MissingReplyAction("Notification has no inline Reply RemoteInput action.")
        }

        val dedupKey = "$conversationKey:${cleanReply.lowercase()}"
        val now = System.currentTimeMillis()
        val prevSentAt = recentlySentReplies[dedupKey]
        if (prevSentAt != null && now - prevSentAt < 60_000L) {
            return ReplySendResult.DuplicatePrevented("Identical reply already sent within the last 60s.")
        }

        return try {
            val fillIntent = Intent()
            val resultsBundle = Bundle()
            for (input in target.remoteInputs) {
                resultsBundle.putCharSequence(input.resultKey, cleanReply)
            }
            RemoteInput.addResultsToIntent(target.remoteInputs, fillIntent, resultsBundle)
            actionIntent.send(context.applicationContext, 0, fillIntent)

            recentlySentReplies[dedupKey] = now
            pruneSentCache(now)
            Log.i(TAG, "Inline reply sent to ${target.conversationTitle.ifBlank { target.senderName }}")
            ReplySendResult.Sent(target)
        } catch (e: PendingIntent.CanceledException) {
            activeTargets.remove(conversationKey)
            ReplySendResult.ExpiredNotification("Notification reply PendingIntent was canceled or expired.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to dispatch RemoteInput reply", e)
            ReplySendResult.SendFailed("RemoteInput send failed: ${e.message ?: "unknown error"}")
        }
    }

    private fun pruneSentCache(now: Long) {
        if (recentlySentReplies.size <= 64) return
        recentlySentReplies.entries.removeIf { (_, ts) -> now - ts > 5 * 60_000L }
    }

    companion object {
        private const val TAG = "WhatsAppReplySender"
    }
}
