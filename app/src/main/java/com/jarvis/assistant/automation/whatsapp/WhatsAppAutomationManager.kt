package com.jarvis.assistant.automation.whatsapp

import android.content.Context
import android.util.Log
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.whatsapp.AutomationLogEntity
import com.jarvis.assistant.data.whatsapp.WhatsAppAutomationDatabase
import com.jarvis.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe central coordinator for JARVIS WhatsApp Automation.
 * Handles per-contact notification queueing, consecutive-message debouncing, status StateFlow,
 * and clean shutdown / listener reconnection state.
 */
class WhatsAppAutomationManager(
    context: Context,
    preferences: AppPreferences
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = AutomationSettings(appContext)
    private val database = WhatsAppAutomationDatabase.getInstance(appContext)
    val dao = database.automationDao()
    val conversationMemory = ConversationMemory(dao)
    val contactRuleEngine = ContactRuleEngine(dao)
    val geminiReplyEngine = GeminiReplyEngine(preferences)
    val replySender = WhatsAppReplySender(appContext)
    val voiceAnnouncer = WhatsAppVoiceAnnouncer(appContext, settings)

    private val autoReplyPipeline = WhatsAppAutoReply(
        settings = settings,
        conversationMemory = conversationMemory,
        contactRuleEngine = contactRuleEngine,
        geminiReplyEngine = geminiReplyEngine,
        replySender = replySender,
        voiceAnnouncer = voiceAnnouncer,
        onStatusUpdate = ::publishStatus
    )

    private val conversationMutexes = ConcurrentHashMap<String, Mutex>()
    private val pendingBatches = ConcurrentHashMap<String, MutableList<IncomingWhatsAppMessage>>()
    private val pendingJobs = ConcurrentHashMap<String, Job>()

    private val _status = MutableStateFlow(
        AutomationStatusSnapshot(
            status = if (settings.isWhatsAppAutomationEnabled) AutomationServiceStatus.WAITING_FOR_NOTIFICATION
            else AutomationServiceStatus.STOPPED,
            detail = if (settings.isWhatsAppAutomationEnabled) {
                "Waiting for incoming WhatsApp messages"
            } else {
                "WhatsApp automation is turned off"
            },
            listenerConnected = PermissionHelper.isNotificationListenerEnabled(appContext)
        )
    )
    val status: StateFlow<AutomationStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var isListenerBound = false

    init {
        WhatsAppMaintenanceWorker.schedule(appContext)
    }

    fun onListenerConnected() {
        isListenerBound = true
        val current = _status.value
        val nextStatus = if (settings.isWhatsAppAutomationEnabled) {
            if (current.status == AutomationServiceStatus.STOPPED) AutomationServiceStatus.WAITING_FOR_NOTIFICATION
            else current.status
        } else {
            AutomationServiceStatus.STOPPED
        }
        _status.value = current.copy(
            status = nextStatus,
            detail = if (settings.isWhatsAppAutomationEnabled) "Notification listener active • Waiting for WhatsApp"
            else "Listener ready • Automation currently OFF",
            listenerConnected = true,
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    fun onListenerDisconnected() {
        isListenerBound = false
        val current = _status.value
        _status.value = current.copy(
            status = AutomationServiceStatus.STOPPED,
            detail = "Notification listener disconnected — Android may rebind automatically or reopen Permissions.",
            listenerConnected = false,
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    fun refreshStatusState() {
        val listenerEnabled = PermissionHelper.isNotificationListenerEnabled(appContext)
        val enabled = settings.isWhatsAppAutomationEnabled
        val nextStatus = when {
            !enabled -> AutomationServiceStatus.STOPPED
            isListenerBound || listenerEnabled -> AutomationServiceStatus.WAITING_FOR_NOTIFICATION
            else -> AutomationServiceStatus.STOPPED
        }
        val detail = when {
            !enabled -> "WhatsApp automation is turned off."
            !listenerEnabled -> "Enable Notification Access in Android Settings to receive WhatsApp messages."
            else -> "Running • Waiting for notification"
        }
        _status.value = AutomationStatusSnapshot(
            status = nextStatus,
            detail = detail,
            listenerConnected = isListenerBound || listenerEnabled,
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    fun setAutomationEnabled(enabled: Boolean, enableAutoReply: Boolean? = null) {
        settings.isWhatsAppAutomationEnabled = enabled
        if (enableAutoReply != null) {
            settings.isAutomaticReplyEnabled = enableAutoReply
        }
        if (!enabled) {
            pendingJobs.values.forEach { it.cancel() }
            pendingJobs.clear()
            pendingBatches.clear()
        }
        refreshStatusState()
    }

    fun onNotificationRemoved(notificationKey: String) {
        replySender.onNotificationRemoved(notificationKey)
    }

    fun onIncomingNotification(
        message: IncomingWhatsAppMessage,
        replyTarget: WhatsAppReplyTarget
    ) {
        replySender.registerReplyTarget(replyTarget)

        if (!settings.isWhatsAppAutomationEnabled) {
            return
        }

        publishStatus(
            AutomationServiceStatus.PROCESSING_MESSAGE,
            "Incoming message from ${message.senderName}",
            message.senderName
        )

        scope.launch {
            try {
                val mutex = conversationMutexes.getOrPut(message.conversationKey) { Mutex() }
                mutex.withLock {
                    if (conversationMemory.isDuplicateIncomingMessage(message.conversationKey, message.messageHash)) {
                        Log.d(TAG, "Skipped duplicate incoming message from ${message.senderName}")
                        refreshStatusStateAfterIdle()
                        return@withLock
                    }

                    val detected = WhatsAppSafetyFilter.detectLanguage(message.messageText)
                    conversationMemory.recordIncomingMessage(
                        conversationKey = message.conversationKey,
                        senderName = message.senderName,
                        conversationTitle = message.conversationTitle,
                        isGroup = message.isGroup,
                        messageText = message.messageText,
                        detectedLanguage = detected,
                        timestamp = message.timestamp,
                        messageHash = message.messageHash
                    )
                    conversationMemory.logEvent(
                        AutomationLogEntity.EVENT_NOTIFICATION,
                        message.senderName,
                        message.conversationKey,
                        "Received message (${detected.displayName})",
                        message.messageText
                    )

                    val list = pendingBatches.getOrPut(message.conversationKey) { mutableListOf() }
                    list.add(message)
                }

                // Debounce rapid consecutive messages from the SAME contact so all messages
                // in a burst are answered cohesively in one AI reply.
                pendingJobs[message.conversationKey]?.cancel()
                val delayMs = settings.aiReplyDelaySeconds.coerceIn(1, 30) * 1000L
                val job = scope.launch {
                    delay(delayMs)
                    flushConversationBatch(message.conversationKey)
                }
                pendingJobs[message.conversationKey] = job
            } catch (e: Exception) {
                Log.e(TAG, "Error queueing WhatsApp notification", e)
                publishStatus(
                    AutomationServiceStatus.REPLY_FAILED,
                    "Queue error: ${e.message ?: "unknown"}",
                    message.senderName
                )
            }
        }
    }

    private suspend fun flushConversationBatch(conversationKey: String) {
        val mutex = conversationMutexes.getOrPut(conversationKey) { Mutex() }
        val batch: List<IncomingWhatsAppMessage> = mutex.withLock {
            pendingBatches.remove(conversationKey)?.toList().orEmpty()
        }
        if (batch.isEmpty() || !settings.isWhatsAppAutomationEnabled) {
            return
        }
        mutex.withLock {
            val latest = batch.last()
            autoReplyPipeline.processMessageBatch(
                conversationKey = conversationKey,
                senderName = latest.senderName,
                conversationTitle = latest.conversationTitle,
                isGroup = latest.isGroup,
                batch = batch
            )
        }
    }

    private fun refreshStatusStateAfterIdle() {
        val current = _status.value.status
        if (current == AutomationServiceStatus.PROCESSING_MESSAGE) {
            refreshStatusState()
        }
    }

    private fun publishStatus(
        status: AutomationServiceStatus,
        detail: String,
        activeSender: String?
    ) {
        _status.value = AutomationStatusSnapshot(
            status = status,
            detail = detail,
            activeSender = activeSender,
            listenerConnected = isListenerBound || PermissionHelper.isNotificationListenerEnabled(appContext),
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    companion object {
        private const val TAG = "WhatsAppAutomationMgr"
    }
}
