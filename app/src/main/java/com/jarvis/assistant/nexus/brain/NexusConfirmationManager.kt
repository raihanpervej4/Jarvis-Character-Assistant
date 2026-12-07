package com.jarvis.assistant.nexus.brain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class ConfirmationDecision {
    APPROVED,
    REJECTED,
    NONE
}

/**
 * Gates sensitive assistant actions (messages, calls, deletions, device lock/unlock, sensitive storage)
 * behind explicit multi-lingual confirmation across Hindi, Bengali, and English.
 */
class NexusConfirmationManager {

    private val _pendingAction = MutableStateFlow<PendingSensitiveAction?>(null)
    val pendingAction: StateFlow<PendingSensitiveAction?> = _pendingAction.asStateFlow()

    fun queueConfirmation(action: PendingSensitiveAction) {
        _pendingAction.value = action
    }

    fun hasPendingAction(): Boolean {
        val current = _pendingAction.value ?: return false
        if (System.currentTimeMillis() - current.createdAt > 120_000L) {
            _pendingAction.value = null
            return false
        }
        return true
    }

    fun consumePending(): PendingSensitiveAction? {
        val current = _pendingAction.value
        _pendingAction.value = null
        return current
    }

    fun clear() {
        _pendingAction.value = null
    }

    fun parseDecision(userUtterance: String): ConfirmationDecision {
        val norm = userUtterance.trim().lowercase(Locale.ROOT)
        if (norm.isBlank()) return ConfirmationDecision.NONE

        val rejectWords = listOf(
            "no", "nope", "cancel", "stop", "don't", "do not", "abort", "never mind",
            "nahi", "na", "mat karo", "ruko", "band karo", "rehne do", "नहीं", "मत करो", "रुक जाओ",
            "না", "করবে না", "থামো", "বাতিল"
        )
        if (rejectWords.any { norm == it || norm.startsWith("$it ") || norm.contains(" $it") }) {
            return ConfirmationDecision.REJECTED
        }

        val approveWords = listOf(
            "yes", "yeah", "yep", "confirm", "sure", "ok", "okay", "proceed", "do it", "go ahead", "save it",
            "haan", "haa", "han", "ji", "theek hai", "thik hai", "karo", "kar do", "bhej do", "save karo",
            "हाँ", "जी", "ठीक है", "कर दो", "सेव करो",
            "হ্যাঁ", "ঠিক আছে", "করো", "করে দাও", "সেভ করো"
        )
        if (approveWords.any { norm == it || norm.startsWith("$it ") || norm.contains(" $it") }) {
            return ConfirmationDecision.APPROVED
        }
        return ConfirmationDecision.NONE
    }
}
