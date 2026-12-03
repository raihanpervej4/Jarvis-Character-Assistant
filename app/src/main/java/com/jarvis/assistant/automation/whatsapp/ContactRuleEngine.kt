package com.jarvis.assistant.automation.whatsapp

import com.jarvis.assistant.data.whatsapp.ContactRuleEntity
import com.jarvis.assistant.data.whatsapp.WhatsAppAutomationDao
import kotlinx.coroutines.flow.Flow
import java.util.Locale

sealed class RuleEvaluationResult {
    data class CustomReply(val rule: ContactRuleEntity, val replyText: String) : RuleEvaluationResult()
    data class DoNotReply(val rule: ContactRuleEntity) : RuleEvaluationResult()
    data class AiInstruction(val rule: ContactRuleEntity, val instruction: String) : RuleEvaluationResult()
    object NoMatch : RuleEvaluationResult()
}

/**
 * Evaluates personalized per-contact rules in priority order before generic Gemini generation.
 */
class ContactRuleEngine(private val dao: WhatsAppAutomationDao) {

    fun observeAllRules(): Flow<List<ContactRuleEntity>> = dao.observeAllRules()

    suspend fun addRule(rule: ContactRuleEntity): Long = dao.insertRule(rule)

    suspend fun updateRule(rule: ContactRuleEntity) = dao.updateRule(rule)

    suspend fun deleteRule(id: Long) = dao.deleteRuleById(id)

    suspend fun setRuleEnabled(id: Long, enabled: Boolean) = dao.setRuleEnabled(id, enabled)

    suspend fun evaluate(senderName: String, conversationTitle: String, incomingMessage: String): RuleEvaluationResult {
        val enabledRules = dao.getEnabledRules()
        return evaluateRules(enabledRules, senderName, conversationTitle, incomingMessage)
    }

    /**
     * Installs optional example rules only when the user taps "Load Sample Rules" in Control Panel.
     */
    suspend fun installSampleRulesIfEmpty(): Int {
        if (dao.countRules() > 0) return 0
        val samples = listOf(
            ContactRuleEntity(
                contactPattern = "Rahul",
                triggerPattern = "Boss kahan hain",
                matchType = ContactRuleEntity.MATCH_CONTAINS,
                behaviorMode = ContactRuleEntity.MODE_CUSTOM_REPLY,
                responseTemplate = "Boss abhi busy hain. Main unhe aapka message bata dunga.",
                priority = 50,
                enabled = true
            ),
            ContactRuleEntity(
                contactPattern = "Rahul",
                triggerPattern = "Boss ko call karne ke liye bolna",
                matchType = ContactRuleEntity.MATCH_CONTAINS,
                behaviorMode = ContactRuleEntity.MODE_CUSTOM_REPLY,
                responseTemplate = "Thik hai, main boss ko yaad dila dunga aapko call karne ke liye.",
                priority = 60,
                enabled = true
            )
        )
        samples.forEach { dao.insertRule(it) }
        return samples.size
    }

    companion object {
        fun evaluateRules(
            rules: List<ContactRuleEntity>,
            senderName: String,
            conversationTitle: String,
            incomingMessage: String
        ): RuleEvaluationResult {
            val ordered = rules.filter { it.enabled }.sortedWith(
                compareByDescending<ContactRuleEntity> { it.priority }.thenByDescending { it.id }
            )
            for (rule in ordered) {
                if (!matchesContact(rule.contactPattern, senderName, conversationTitle)) continue
                if (!matchesTrigger(rule.triggerPattern, rule.matchType, incomingMessage)) continue

                return when (rule.behaviorMode) {
                    ContactRuleEntity.MODE_DO_NOT_REPLY -> RuleEvaluationResult.DoNotReply(rule)
                    ContactRuleEntity.MODE_CUSTOM_REPLY -> {
                        val rendered = renderTemplate(rule.responseTemplate, senderName, incomingMessage)
                        if (rendered.isNotBlank()) RuleEvaluationResult.CustomReply(rule, rendered)
                        else continue
                    }
                    ContactRuleEntity.MODE_AI_INSTRUCTION -> {
                        RuleEvaluationResult.AiInstruction(rule, rule.responseTemplate.trim())
                    }
                    else -> continue
                }
            }
            return RuleEvaluationResult.NoMatch
        }

        fun matchesContact(pattern: String, senderName: String, conversationTitle: String): Boolean {
            val cleanPattern = pattern.trim().lowercase(Locale.ROOT)
            if (cleanPattern.isBlank() || cleanPattern == "*") return true
            val senderNorm = senderName.trim().lowercase(Locale.ROOT)
            val titleNorm = conversationTitle.trim().lowercase(Locale.ROOT)
            return senderNorm.contains(cleanPattern) || titleNorm.contains(cleanPattern)
        }

        fun matchesTrigger(pattern: String, matchType: String, incomingMessage: String): Boolean {
            val cleanPattern = pattern.trim()
            if (cleanPattern.isBlank() || cleanPattern == "*") return true
            val cleanMessage = incomingMessage.trim()
            return when (matchType) {
                ContactRuleEntity.MATCH_EXACT -> cleanMessage.equals(cleanPattern, ignoreCase = true)
                ContactRuleEntity.MATCH_REGEX -> try {
                    Regex(cleanPattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .containsMatchIn(cleanMessage)
                } catch (_: Exception) {
                    false
                }
                else -> cleanMessage.contains(cleanPattern, ignoreCase = true)
            }
        }

        fun renderTemplate(template: String, senderName: String, incomingMessage: String): String {
            return template.trim()
                .replace("{sender}", senderName, ignoreCase = true)
                .replace("{message}", incomingMessage, ignoreCase = true)
        }
    }
}
