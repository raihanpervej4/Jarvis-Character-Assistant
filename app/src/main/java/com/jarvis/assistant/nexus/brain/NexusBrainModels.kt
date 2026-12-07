package com.jarvis.assistant.nexus.brain

import com.jarvis.assistant.ai.ConversationalEmotion
import com.jarvis.assistant.nexus.memory.PendingMemoryConsent
import com.jarvis.assistant.nexus.memory.ScoredMemory
import java.util.UUID

enum class NexusIntentType {
    CONVERSATION,
    MEMORY_RECALL,
    MEMORY_STORE,
    MEMORY_DELETE,
    MEMORY_SUMMARIZE,
    DEVICE_CONTROL,
    COMMUNICATION_SENSITIVE,
    MULTI_STEP_WORKFLOW,
    PROJECT_WORKFLOW,
    APP_AUTOMATION,
    WEB_OR_INFO_SEARCH,
    ERROR_RECOVERY
}

enum class NexusDetectedLanguage(val displayName: String, val code: String) {
    HINDI("Hindi", "hi"),
    BENGALI("Bengali", "bn"),
    ENGLISH("English", "en")
}

enum class NexusAgentRole(val title: String) {
    MEMORY_AGENT("MemoryAgent"),
    PLANNER_AGENT("PlannerAgent"),
    SAFETY_GUARD_AGENT("SafetyGuardAgent"),
    ACTION_AGENT("ActionAgent"),
    RECOVERY_AGENT("RecoveryAgent")
}

enum class NexusPlanStepStatus {
    PENDING,
    AWAITING_CONFIRMATION,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED
}

data class NexusPlanStep(
    val stepId: String = UUID.randomUUID().toString(),
    val order: Int,
    val title: String,
    val agentRole: NexusAgentRole,
    val toolOrAction: String,
    val isSensitive: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val status: NexusPlanStepStatus = NexusPlanStepStatus.PENDING,
    val resultSummary: String = ""
)

data class NexusExecutionPlan(
    val planId: String = UUID.randomUUID().toString(),
    val goal: String,
    val intentType: NexusIntentType,
    val detectedLanguage: NexusDetectedLanguage,
    val steps: List<NexusPlanStep>,
    val activeProject: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    val isMultiStep: Boolean get() = steps.size > 1
    val completedCount: Int get() = steps.count { it.status == NexusPlanStepStatus.COMPLETED }
}

data class PendingSensitiveAction(
    val actionId: String = UUID.randomUUID().toString(),
    val actionCategory: String,
    val summary: String,
    val confirmationPrompt: String,
    val rawUtterance: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class RecoverySuggestion(
    val errorCode: String,
    val rootCause: String,
    val localizedAdvice: String,
    val canFallbackOffline: Boolean,
    val suggestedActionLabel: String = ""
)

data class BrainTurnAnalysis(
    val originalInput: String,
    val intentType: NexusIntentType,
    val inputLanguage: NexusDetectedLanguage,
    val activeOutputLanguage: String,
    val emotion: ConversationalEmotion,
    val extractedProjectName: String,
    val relevantMemories: List<ScoredMemory>,
    val pendingMemoryConsent: PendingMemoryConsent?,
    val pendingSensitiveAction: PendingSensitiveAction?,
    val executionPlan: NexusExecutionPlan?,
    val contextSummary: String
)

data class BrainExecutionResult(
    val handledLocally: Boolean,
    val replyText: String,
    val usedOfflineMemoryFallback: Boolean = false,
    val analysis: BrainTurnAnalysis? = null,
    val recoverySuggestion: RecoverySuggestion? = null
)

data class NexusConversationContext(
    val activeProject: String = "",
    val recentTopics: List<String> = emptyList(),
    val lastIntent: NexusIntentType = NexusIntentType.CONVERSATION,
    val lastInputLanguage: NexusDetectedLanguage = NexusDetectedLanguage.HINDI,
    val activePlan: NexusExecutionPlan? = null,
    val lastRecovery: RecoverySuggestion? = null,
    val turnCount: Int = 0
)
