package com.jarvis.assistant.automation.notifications

import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class NotificationReadResponse(
    val success: Boolean,
    val spokenText: String,
    val awaitingSelectionOrConfirm: Boolean = false,
    val languageCode: String = "hi"
)

/**
 * Coordinates JARVIS Smart Notification Reader:
 * - Quietly captures recent notifications across WhatsApp, Instagram, Telegram, Gmail & other apps
 * - Never speaks automatically on arrival
 * - Summarizes first, asks confirmation/selection, then reads full details in a sweet Indian female voice
 * - Always addresses user as "Boss"
 */
class SmartNotificationReaderManager(context: Context) {

    private val appContext = context.applicationContext
    val store = SmartNotificationStore(appContext)

    @Volatile
    private var awaitingSelection: Boolean = false

    fun isAwaitingReadSelection(): Boolean = awaitingSelection

    fun clearPendingPrompt() {
        awaitingSelection = false
    }

    /**
     * Quietly records an incoming notification. Never speaks automatically.
     */
    fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!store.isReaderEnabled) return
        val pkg = sbn.packageName.orEmpty()
        if (pkg.isBlank() || pkg == appContext.packageName) return
        if (pkg in IGNORED_SYSTEM_PACKAGES) return

        val notif = sbn.notification ?: return
        if ((notif.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notif.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        val messagingStyle = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notif)
        } catch (_: Exception) {
            null
        }

        val appName = store.resolveFriendlyAppName(pkg)
        var title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var body = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?.ifBlank { null }
            ?: extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            val last = messagingStyle.messages.last()
            val sender = last.person?.name?.toString()?.trim().orEmpty()
            val convTitle = messagingStyle.conversationTitle?.toString()?.trim().orEmpty()
            if (sender.equals("You", ignoreCase = true)) return
            if (sender.isNotBlank()) {
                title = if (convTitle.isNotBlank() && convTitle != sender) "$sender ($convTitle)" else sender
            }
            val msgText = last.text?.toString()?.trim().orEmpty()
            if (msgText.isNotBlank()) body = msgText
        }

        if (title.isBlank() && body.isBlank()) return
        val lowerBody = body.lowercase(Locale.ROOT)
        if (lowerBody.contains("checking for new messages") ||
            lowerBody.contains("backup in progress") ||
            lowerBody.contains("messages from ")
        ) {
            return
        }

        val item = SmartNotificationItem(
            id = UUID.randomUUID().toString().take(12),
            packageName = pkg,
            appName = appName,
            title = title.ifBlank { appName },
            text = body.ifBlank { "(No text content)" },
            timestampMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            isRead = false
        )
        store.recordNotification(item)
    }

    fun handleVoiceRequest(
        action: String,
        targetFilter: String = "",
        userUtterance: String = ""
    ): NotificationReadResponse {
        val langCode = detectUserLangCode("$userUtterance $targetFilter")
        val normAction = action.trim().lowercase(Locale.ROOT)

        when (normAction) {
            "cancel", "no" -> {
                awaitingSelection = false
                val msg = when (langCode) {
                    "bn" -> "ঠিক আছে বস, এখন পড়ছি না।"
                    "en" -> "Okay Boss, I won't read them right now."
                    else -> "Theek hai Boss, abhi nahi padh rahi hoon."
                }
                return NotificationReadResponse(true, msg, false, langCode)
            }
            "clear_history", "clear" -> {
                awaitingSelection = false
                store.clearHistory()
                val msg = when (langCode) {
                    "bn" -> "বস, নোটিফিকেশন হিস্ট্রি ক্লিয়ার করে দিয়েছি।"
                    "en" -> "Boss, notification history has been cleared."
                    else -> "Boss, notification history clear kar di hai."
                }
                return NotificationReadResponse(true, msg, false, langCode)
            }
            "enable", "on" -> {
                store.isReaderEnabled = true
                return NotificationReadResponse(true, "Boss, Smart Notification Reader on kar diya hai.", false, langCode)
            }
            "disable", "off" -> {
                store.isReaderEnabled = false
                awaitingSelection = false
                return NotificationReadResponse(true, "Boss, Smart Notification Reader off kar diya hai.", false, langCode)
            }
        }

        if (!store.isReaderEnabled) {
            val disabledMsg = when (langCode) {
                "bn" -> "বস, Smart Notification Reader এখন বন্ধ আছে। Settings থেকে চালু করুন।"
                "en" -> "Boss, Smart Notification Reader is currently turned off in Settings."
                else -> "Boss, Smart Notification Reader abhi off hai. Settings se on kar dijiye."
            }
            return NotificationReadResponse(false, disabledMsg, false, langCode)
        }

        val allRecent = store.getRecentNotifications(onlyUnread = false)
        val unread = allRecent.filter { !it.isRead }
        val activePool = if (unread.isNotEmpty()) unread else allRecent

        if (activePool.isEmpty()) {
            awaitingSelection = false
            return NotificationReadResponse(
                success = true,
                spokenText = NO_NOTIFICATIONS_PHRASE,
                awaitingSelectionOrConfirm = false,
                languageCode = langCode
            )
        }

        return when (normAction) {
            "read_all" -> readSelectedItems(activePool.take(5), langCode)
            "read_app", "read_specific", "read" -> {
                val filtered = filterNotifications(activePool, targetFilter)
                if (filtered.isEmpty()) {
                    awaitingSelection = false
                    NotificationReadResponse(
                        success = false,
                        spokenText = "Boss, '$targetFilter' se abhi koi naya notification nahi mila.",
                        awaitingSelectionOrConfirm = false,
                        languageCode = langCode
                    )
                } else {
                    readSelectedItems(filtered.take(3), langCode)
                }
            }
            else -> buildSummaryPrompt(activePool, langCode)
        }
    }

    fun buildSummaryPrompt(items: List<SmartNotificationItem>, langCode: String): NotificationReadResponse {
        if (items.isEmpty()) {
            awaitingSelection = false
            return NotificationReadResponse(true, NO_NOTIFICATIONS_PHRASE, false, langCode)
        }

        awaitingSelection = true
        val spoken = formatSummary(items, langCode)
        return NotificationReadResponse(
            success = true,
            spokenText = spoken,
            awaitingSelectionOrConfirm = true,
            languageCode = langCode
        )
    }

    private fun readSelectedItems(items: List<SmartNotificationItem>, langCode: String): NotificationReadResponse {
        awaitingSelection = false
        store.markRead(items.map { it.id })
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)

        val details = items.joinToString(" ") { item ->
            val timeStr = timeFmt.format(Date(item.timestampMs))
            when (langCode) {
                "bn" -> "${item.appName}-এ $timeStr সময় ${item.title} লিখেছেন: \"${item.text}\"।"
                "en" -> "On ${item.appName} at $timeStr, ${item.title} sent: \"${item.text}\"."
                else -> "${item.appName} par $timeStr baje ${item.title} ka message hai: \"${item.text}\"."
            }
        }
        val prefix = if (items.size == 1) "Boss, " else "Boss, yeh rahe aapke ${items.size} notifications: "
        return NotificationReadResponse(
            success = true,
            spokenText = "$prefix$details",
            awaitingSelectionOrConfirm = false,
            languageCode = langCode
        )
    }

    fun speakInIndianFemaleVoice(text: String, langCode: String = "hi") {
        IndianFemaleVoiceSpeaker.speak(
            context = appContext,
            utteranceId = "notif_reader_${System.currentTimeMillis()}",
            text = text,
            languageCode = langCode,
            allowOverMusic = true,
            respectDnd = false
        )
    }

    companion object {
        const val NO_NOTIFICATIONS_PHRASE = "Boss, abhi koi naya notification nahi aaya hai."

        private val IGNORED_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.providers.downloads"
        )

        fun formatSummary(items: List<SmartNotificationItem>, langCode: String): String {
            if (items.isEmpty()) return NO_NOTIFICATIONS_PHRASE
            if (items.size == 1) {
                val item = items.first()
                val ago = formatRelativeTime(item.timestampMs)
                return when (langCode) {
                    "bn" -> "বস, আপনার ${item.appName}-এ $ago একটি নতুন মেসেজ এসেছে। আমি কি পড়ে শোনাব?"
                    "en" -> "Boss, you have a new notification on ${item.appName} from ${item.title} ($ago). Should I read it aloud?"
                    else -> "Boss, aapke ${item.appName} par $ago ek naya message aaya hai (${item.title}). Kya main use padhkar sunaun?"
                }
            }

            val grouped = items.groupBy { it.appName }
                .entries
                .joinToString(", ") { (app, list) -> "$app (${list.size})" }
            return when (langCode) {
                "bn" -> "বস, আপনার কাছে ${items.size}টি নতুন নোটিফিকেশন এসেছে: $grouped। আপনি কোনটা শুনতে চান?"
                "en" -> "Boss, you received ${items.size} notifications: $grouped. Which one would you like me to read?"
                else -> "Boss, aapko ${items.size} naye notifications aaye hain: $grouped. Aap kaunsa sunna chahenge?"
            }
        }

        fun filterNotifications(items: List<SmartNotificationItem>, query: String): List<SmartNotificationItem> {
            val q = query.trim().lowercase(Locale.ROOT)
            if (q.isBlank() || q == "all" || q == "sab" || q == "sob" || q == "latest" || q == "first" || q == "yes" || q == "haan") {
                return if (q == "all" || q == "sab" || q == "sob") items else listOfNotNull(items.firstOrNull())
            }
            val matched = items.filter {
                it.appName.lowercase(Locale.ROOT).contains(q) ||
                    it.title.lowercase(Locale.ROOT).contains(q)
            }
            return matched.ifEmpty { emptyList() }
        }

        private fun formatRelativeTime(timestampMs: Long): String {
            val diffMin = ((System.currentTimeMillis() - timestampMs) / 60_000L).coerceAtLeast(0L)
            return when {
                diffMin <= 0L -> "abhi"
                diffMin == 1L -> "1 min ago"
                diffMin < 60L -> "$diffMin mins ago"
                else -> SimpleDateFormat("h:mm a", Locale.US).format(Date(timestampMs))
            }
        }

        fun detectUserLangCode(text: String): String {
            val lower = text.lowercase(Locale.ROOT)
            return when {
                Regex("[\\u0980-\\u09FF]").containsMatchIn(text) ||
                    listOf("amar ki notification", "esheche", "eseche", "shunao", "poro").any { lower.contains(it) } -> "bn"
                Regex("[\\u0900-\\u097F]").containsMatchIn(text) ||
                    listOf("kya notification", "aaya", "mere phone", "sunaun", "padh", "kaunsa").any { lower.contains(it) } -> "hi"
                else -> "en"
            }
        }
    }
}
