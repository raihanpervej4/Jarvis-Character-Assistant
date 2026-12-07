package com.jarvis.assistant.nexus.brain

import java.util.Locale

/**
 * Multi-step Task Planner & Multi-Agent Role Assigner for JARVIS NEXUS.
 */
object NexusTaskPlanner {

    fun buildExecutionPlan(
        goal: String,
        intentType: NexusIntentType,
        detectedLanguage: NexusDetectedLanguage,
        activeProject: String
    ): NexusExecutionPlan {
        val clauses = NexusIntentAnalyzer.splitMultiStepClauses(goal)
        val steps = mutableListOf<NexusPlanStep>()

        // Step 0: Always retrieve contextual memory before acting on non-trivial requests
        if (intentType != NexusIntentType.MEMORY_DELETE) {
            steps += NexusPlanStep(
                order = 1,
                title = "Retrieve relevant memory & conversation context",
                agentRole = NexusAgentRole.MEMORY_AGENT,
                toolOrAction = "memory.retrieve",
                isSensitive = false,
                requiresConfirmation = false,
                status = NexusPlanStepStatus.COMPLETED,
                resultSummary = "Loaded offline/local context"
            )
        }

        if (clauses.size > 1) {
            clauses.forEachIndexed { idx, clause ->
                val sensitive = NexusIntentAnalyzer.isSensitiveActionPhrase(clause)
                val agent = assignAgentForClause(clause, sensitive)
                steps += NexusPlanStep(
                    order = steps.size + 1,
                    title = clause,
                    agentRole = agent,
                    toolOrAction = inferToolName(clause),
                    isSensitive = sensitive,
                    requiresConfirmation = sensitive,
                    status = if (sensitive) NexusPlanStepStatus.AWAITING_CONFIRMATION else NexusPlanStepStatus.PENDING
                )
            }
        } else {
            val sensitive = NexusIntentAnalyzer.isSensitiveActionPhrase(goal) ||
                intentType == NexusIntentType.COMMUNICATION_SENSITIVE ||
                intentType == NexusIntentType.MEMORY_DELETE
            val agent = when (intentType) {
                NexusIntentType.MEMORY_RECALL,
                NexusIntentType.MEMORY_STORE,
                NexusIntentType.MEMORY_DELETE,
                NexusIntentType.MEMORY_SUMMARIZE -> NexusAgentRole.MEMORY_AGENT
                NexusIntentType.ERROR_RECOVERY -> NexusAgentRole.RECOVERY_AGENT
                else -> if (sensitive) NexusAgentRole.SAFETY_GUARD_AGENT else NexusAgentRole.ACTION_AGENT
            }
            steps += NexusPlanStep(
                order = steps.size + 1,
                title = goal.trim(),
                agentRole = agent,
                toolOrAction = inferToolName(goal),
                isSensitive = sensitive,
                requiresConfirmation = sensitive,
                status = if (sensitive) NexusPlanStepStatus.AWAITING_CONFIRMATION else NexusPlanStepStatus.PENDING
            )
        }

        return NexusExecutionPlan(
            goal = goal.trim(),
            intentType = intentType,
            detectedLanguage = detectedLanguage,
            steps = steps,
            activeProject = activeProject
        )
    }

    private fun assignAgentForClause(clause: String, sensitive: Boolean): NexusAgentRole {
        val lower = clause.lowercase(Locale.ROOT)
        return when {
            sensitive -> NexusAgentRole.SAFETY_GUARD_AGENT
            lower.contains("remember") || lower.contains("yaad") || lower.contains("mone rakho") || lower.contains("forget") ->
                NexusAgentRole.MEMORY_AGENT
            lower.contains("error") || lower.contains("fix") || lower.contains("recover") ->
                NexusAgentRole.RECOVERY_AGENT
            else -> NexusAgentRole.ACTION_AGENT
        }
    }

    private fun inferToolName(clause: String): String {
        val lower = clause.lowercase(Locale.ROOT)
        return when {
            lower.contains("remember") || lower.contains("yaad") || lower.contains("mone rakho") -> "nexus_manage_memory:save"
            lower.contains("forget") || lower.contains("delete memory") || lower.contains("bhool") -> "nexus_manage_memory:delete"
            lower.contains("summarize") || lower.contains("what do you remember") -> "nexus_manage_memory:summarize"
            lower.contains("whatsapp") -> "whatsapp_action"
            lower.contains("call ") -> "phone_call"
            lower.contains("youtube") || lower.contains("play ") -> "youtube_media"
            lower.contains("flashlight") || lower.contains("torch") -> "set_flashlight"
            lower.contains("brightness") -> "set_brightness"
            lower.contains("volume") -> "set_volume"
            lower.contains("search ") || lower.contains("google") -> "builtin_chrome_search"
            lower.contains("open ") -> "open_app"
            else -> "conversational_reasoning"
        }
    }
}
