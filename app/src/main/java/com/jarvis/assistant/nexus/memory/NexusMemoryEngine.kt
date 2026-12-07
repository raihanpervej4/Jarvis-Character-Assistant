package com.jarvis.assistant.nexus.memory

import android.content.Context
import android.util.Log
import com.jarvis.assistant.data.memory.MemoryEntity
import com.jarvis.assistant.data.memory.MemoryManager
import com.jarvis.assistant.data.memory.MemoryRepository
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

data class MemoryRetrievalResult(
    val relevantMemories: List<ScoredMemory>,
    val projectMemories: List<MemoryEntity>,
    val secureVaultLabels: List<String>,
    val summaryDigest: String,
    val offlineReady: Boolean = true
)

sealed class SaveMemoryOutcome {
    data class Saved(val id: Long, val category: String, val encrypted: Boolean, val deduplicated: Boolean = false) : SaveMemoryOutcome()
    data class ConsentRequired(val proposal: PendingMemoryConsent) : SaveMemoryOutcome()
    data class Rejected(val reason: String) : SaveMemoryOutcome()
}

/**
 * JARVIS NEXUS — Central Memory Engine (Created by Raihan Sir).
 *
 * Coordinates:
 * - Short-term conversational context & rolling summary
 * - Long-term Room storage with importance ranking & project scoping
 * - Duplicate / near-duplicate detection & merge
 * - Retention / expiration policies (Permanent, Session-Only, 7D, 30D, Project)
 * - Encrypted secure vault storage for sensitive personal credentials & notes
 * - Explicit user consent workflow before storing sensitive information
 */
class NexusMemoryEngine(
    private val repository: MemoryRepository,
    private val legacyManager: MemoryManager,
    private val preferences: AppPreferences,
    private val secureVault: SecureMemoryVault,
    val consentManager: MemoryConsentManager = MemoryConsentManager()
) {
    @Volatile
    var activeProjectName: String = ""
        private set

    val pendingConsent: StateFlow<PendingMemoryConsent?> = consentManager.pendingProposal

    fun setActiveProject(projectName: String) {
        activeProjectName = projectName.trim().take(60)
    }

    suspend fun enforceExpirationPolicies(nowMs: Long = System.currentTimeMillis()): Int {
        val prunedDb = repository.pruneExpiredMemories(nowMs)
        val prunedVault = secureVault.pruneExpired(nowMs)
        val total = prunedDb + prunedVault
        if (total > 0) {
            Log.i(TAG, "Pruned $total expired memories (room=$prunedDb, vault=$prunedVault)")
        }
        return total
    }

    suspend fun clearSessionScopedMemories() {
        val all = repository.getAllMemories()
        all.filter { it.retentionPolicy == MemoryEntity.RETENTION_SESSION_ONLY }
            .forEach { repository.deleteMemoryById(it.id) }
        legacyManager.clearShortTermMemory()
    }

    suspend fun saveStructuredMemory(
        rawFact: String,
        category: String = MemoryEntity.CATEGORY_NOTES,
        projectName: String = activeProjectName,
        retentionPolicy: String = MemoryEntity.RETENTION_PERMANENT,
        importanceScore: Int = 6,
        userConfirmed: Boolean = false
    ): SaveMemoryOutcome {
        val cleanFact = rawFact.trim()
        if (cleanFact.length < 3) {
            return SaveMemoryOutcome.Rejected("Memory text is too short.")
        }

        val sensitivity = SensitiveInfoClassifier.classify(cleanFact)
        if (!userConfirmed && sensitivity != SensitivityClassification.STANDARD) {
            val proposal = consentManager.proposeIfRequiresConsent(
                rawText = cleanFact,
                category = category,
                projectName = projectName,
                retentionPolicy = retentionPolicy
            )
            if (proposal != null) {
                return SaveMemoryOutcome.ConsentRequired(proposal)
            }
        }

        val cleanProject = projectName.trim()
        val effectiveCategory = when {
            sensitivity == SensitivityClassification.HIGHLY_SENSITIVE -> MemoryEntity.CATEGORY_SECURE
            cleanProject.isNotBlank() && category == MemoryEntity.CATEGORY_NOTES -> MemoryEntity.CATEGORY_PROJECT
            category in MemoryEntity.ALL_CATEGORIES -> category
            else -> MemoryEntity.CATEGORY_NOTES
        }

        val effectiveRetention = when {
            cleanProject.isNotBlank() && retentionPolicy == MemoryEntity.RETENTION_PERMANENT -> MemoryEntity.RETENTION_PROJECT
            else -> retentionPolicy
        }
        val expiresAt = MemoryEntity.computeExpiresAt(effectiveRetention)

        if (sensitivity == SensitivityClassification.HIGHLY_SENSITIVE) {
            val vaultKey = "sec_${cleanFact.hashCode().toString().replace('-', 'n')}_${System.currentTimeMillis()}"
            val label = SensitiveInfoClassifier.maskForDisplay(cleanFact, sensitivity)
            secureVault.storeSecret(
                vaultId = vaultKey,
                label = label,
                secretValue = cleanFact,
                projectName = cleanProject,
                expiresAt = expiresAt
            )
            val id = repository.saveMemory(
                rawText = label,
                category = MemoryEntity.CATEGORY_SECURE,
                key = vaultKey,
                value = "[ENCRYPTED IN SECURE VAULT]",
                projectName = cleanProject,
                retentionPolicy = effectiveRetention,
                importanceScore = maxOf(importanceScore, 9),
                isSensitive = true,
                expiresAt = expiresAt
            )
            return SaveMemoryOutcome.Saved(id = id, category = MemoryEntity.CATEGORY_SECURE, encrypted = true)
        }

        val activeList = repository.getActiveMemories()
        val existingDup = MemorySimilarityAndDeduplicator.findBestDuplicate(
            candidateRawText = cleanFact,
            candidateKey = cleanFact.take(40).trim(),
            candidateProject = cleanProject,
            existingMemories = activeList
        )

        val savedId = repository.saveMemory(
            rawText = cleanFact,
            category = effectiveCategory,
            key = cleanFact.take(40).trim(),
            value = cleanFact,
            projectName = cleanProject,
            retentionPolicy = effectiveRetention,
            importanceScore = importanceScore,
            isSensitive = false,
            expiresAt = expiresAt
        )
        return SaveMemoryOutcome.Saved(
            id = savedId,
            category = effectiveCategory,
            encrypted = false,
            deduplicated = existingDup != null
        )
    }

    suspend fun confirmPendingProposal(approved: Boolean): String {
        val pending = consentManager.consumePending()
            ?: return "कोई लंबित मेमोरी अनुरोध नहीं है।"
        if (!approved) {
            return "ठीक है, मैंने वह जानकारी सेव नहीं की है।"
        }
        val outcome = saveStructuredMemory(
            rawFact = pending.fact,
            category = pending.category,
            projectName = pending.projectName,
            retentionPolicy = pending.retentionPolicy,
            importanceScore = pending.importanceScore,
            userConfirmed = true
        )
        return when (outcome) {
            is SaveMemoryOutcome.Saved ->
                if (outcome.encrypted) {
                    "ठीक है, मैंने आपकी यह संवेदनशील जानकारी एन्क्रिप्टेड सिक्योर वॉल्ट में सुरक्षित सेव कर ली है।"
                } else {
                    "ठीक है, मैंने इसे आपकी मेमोरी में सेव कर लिया है।"
                }
            else -> "मेमोरी सेव नहीं हो सकी।"
        }
    }

    fun inspectForConsentProposal(userText: String, projectName: String = activeProjectName): PendingMemoryConsent? {
        val clean = userText.trim()
        if (clean.length < 5) return null
        val sensitivity = SensitiveInfoClassifier.classify(clean)
        if (sensitivity == SensitivityClassification.STANDARD) return null
        return consentManager.proposeIfRequiresConsent(
            rawText = clean,
            category = if (sensitivity == SensitivityClassification.HIGHLY_SENSITIVE) {
                MemoryEntity.CATEGORY_SECURE
            } else {
                MemoryEntity.CATEGORY_PERSONAL
            },
            projectName = projectName
        )
    }

    suspend fun retrieveRelevantContext(
        query: String,
        projectName: String = activeProjectName,
        maxItems: Int = 10
    ): MemoryRetrievalResult {
        enforceExpirationPolicies()
        val now = System.currentTimeMillis()
        val active = repository.getActiveMemories(now)
        val ranked = MemoryImportanceRetriever.retrieveRelevant(
            query = query,
            memories = active,
            activeProject = projectName,
            maxResults = maxItems,
            nowMs = now
        )
        ranked.take(4).forEach { repository.recordAccess(it.memory.id, now) }

        val projectMems = if (projectName.isNotBlank()) {
            active.filter { it.projectName.equals(projectName, ignoreCase = true) }
        } else {
            emptyList()
        }

        val secureLabels = secureVault.listLabels(now).map { it.label }
        val summary = MemoryImportanceRetriever.summarizeMemories(
            memories = active,
            shortTermTurns = legacyManager.shortTermHistory.value,
            activeProject = projectName,
            nowMs = now
        )
        return MemoryRetrievalResult(
            relevantMemories = ranked,
            projectMemories = projectMems,
            secureVaultLabels = secureLabels,
            summaryDigest = summary,
            offlineReady = true
        )
    }

    suspend fun summarizeAllMemories(projectName: String = activeProjectName): String {
        enforceExpirationPolicies()
        val active = repository.getActiveMemories()
        return MemoryImportanceRetriever.summarizeMemories(
            memories = active,
            shortTermTurns = legacyManager.shortTermHistory.value,
            activeProject = projectName
        )
    }

    suspend fun editMemory(
        id: Long,
        newRawText: String,
        newCategory: String? = null,
        newProjectName: String? = null
    ): Boolean {
        val existing = repository.getAllMemories().firstOrNull { it.id == id } ?: return false
        val updated = existing.copy(
            rawText = newRawText.trim(),
            value = newRawText.trim(),
            category = newCategory?.takeIf { it in MemoryEntity.ALL_CATEGORIES } ?: existing.category,
            projectName = newProjectName?.trim() ?: existing.projectName,
            timestamp = System.currentTimeMillis()
        )
        repository.updateMemory(updated)
        return true
    }

    suspend fun deleteMemory(id: Long) {
        val existing = repository.getAllMemories().firstOrNull { it.id == id }
        if (existing?.isSensitive == true && existing.key.isNotBlank()) {
            secureVault.deleteSecret(existing.key)
        }
        repository.deleteMemoryById(id)
    }

    suspend fun forgetByKeyword(keyword: String): Int {
        val clean = keyword.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) return 0
        val matching = repository.searchMemories(clean)
        matching.filter { it.isSensitive && it.key.isNotBlank() }
            .forEach { secureVault.deleteSecret(it.key) }
        return repository.deleteMemoriesByKeyword(clean)
    }

    fun getShortTermTurns(): List<ChatTurn> = legacyManager.shortTermHistory.value

    fun getShortTermSummary(): String = legacyManager.getShortTermContextSummary()

    suspend fun buildNexusPromptContext(userQuery: String = ""): String {
        val retrieval = retrieveRelevantContext(userQuery, activeProjectName, maxItems = 12)
        val sb = StringBuilder()
        sb.append("[NEXUS MEMORY ENGINE - RELEVANCE RANKED]:\n")
        if (activeProjectName.isNotBlank()) {
            sb.append("- Active Project Context: $activeProjectName\n")
        }
        if (retrieval.relevantMemories.isNotEmpty()) {
            sb.append("- Top Relevant Memories:\n")
            retrieval.relevantMemories.forEach { scored ->
                val m = scored.memory
                val projTag = if (m.projectName.isNotBlank()) " (Project: ${m.projectName})" else ""
                val policyTag = if (m.retentionPolicy != MemoryEntity.RETENTION_PERMANENT) " [${m.retentionPolicy}]" else ""
                sb.append("  * [${m.category}$projTag$policyTag] ${m.rawText}\n")
            }
        } else {
            sb.append("- No stored long-term memories matched yet.\n")
        }
        if (retrieval.secureVaultLabels.isNotEmpty()) {
            sb.append("- Secure Encrypted Vault Entries (${retrieval.secureVaultLabels.size}): ${retrieval.secureVaultLabels.take(4).joinToString("; ")}\n")
        }
        val shortSummary = getShortTermSummary()
        if (shortSummary.isNotBlank()) {
            sb.append("- Earlier Session Summary: $shortSummary\n")
        }
        return sb.toString().trim()
    }

    companion object {
        private const val TAG = "NexusMemoryEngine"

        fun create(
            context: Context,
            repository: MemoryRepository,
            legacyManager: MemoryManager,
            preferences: AppPreferences
        ): NexusMemoryEngine {
            return NexusMemoryEngine(
                repository = repository,
                legacyManager = legacyManager,
                preferences = preferences,
                secureVault = SecureMemoryVault.forContext(context)
            )
        }
    }
}
