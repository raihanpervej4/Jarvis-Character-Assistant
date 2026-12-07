package com.jarvis.assistant.nexus.memory

import com.jarvis.assistant.data.memory.MemoryEntity
import com.jarvis.assistant.data.model.ChatTurn
import java.util.Locale

data class ScoredMemory(
    val memory: MemoryEntity,
    val score: Double
)

/**
 * Pure Kotlin relevance ranking & memory summarizer for offline + online Brain Engine retrieval.
 */
object MemoryImportanceRetriever {

    fun retrieveRelevant(
        query: String,
        memories: List<MemoryEntity>,
        activeProject: String = "",
        maxResults: Int = 10,
        nowMs: Long = System.currentTimeMillis()
    ): List<ScoredMemory> {
        val active = memories.filterNot { it.isExpired(nowMs) }
        if (active.isEmpty()) return emptyList()

        val queryTokens = MemorySimilarityAndDeduplicator.tokenize(query)
        val normQuery = MemorySimilarityAndDeduplicator.normalize(query)

        return active.map { mem ->
            var score = mem.importanceScore * 0.45

            // Lexical relevance boost
            val targetText = "${mem.category} ${mem.projectName} ${mem.key} ${mem.rawText}"
            val memTokens = MemorySimilarityAndDeduplicator.tokenize(targetText)
            if (queryTokens.isNotEmpty() && memTokens.isNotEmpty()) {
                val overlap = queryTokens.intersect(memTokens).size.toDouble()
                score += (overlap / queryTokens.size.toDouble()) * 6.0
            }
            if (normQuery.length >= 3 && MemorySimilarityAndDeduplicator.normalize(targetText).contains(normQuery)) {
                score += 3.0
            }

            // Project-scoped boost
            if (activeProject.isNotBlank() && mem.projectName.equals(activeProject, ignoreCase = true)) {
                score += 3.5
            }

            // Category priority boost for Personal / Preferences / Project
            when (mem.category) {
                MemoryEntity.CATEGORY_PERSONAL -> score += 1.2
                MemoryEntity.CATEGORY_PROJECT -> score += 1.0
                MemoryEntity.CATEGORY_PREFERENCES -> score += 0.9
            }

            // Recency boost (decays gracefully over 30 days)
            val ageHours = ((nowMs - mem.timestamp).coerceAtLeast(0L) / 3_600_000.0)
            score += (2.0 / (1.0 + ageHours / 48.0))

            // Access frequency small boost
            score += (mem.accessCount.coerceAtMost(10) * 0.1)

            ScoredMemory(mem, score)
        }
            .sortedByDescending { it.score }
            .take(maxResults)
    }

    fun summarizeMemories(
        memories: List<MemoryEntity>,
        shortTermTurns: List<ChatTurn> = emptyList(),
        activeProject: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val active = memories.filterNot { it.isExpired(nowMs) }
        if (active.isEmpty() && shortTermTurns.isEmpty()) {
            return "अभी मेमोरी खाली है। कोई भी जरूरी बात, प्रोजेक्ट या पसंद बताएंगे तो मैं याद रख लूंगा।"
        }

        val sb = StringBuilder()
        if (activeProject.isNotBlank()) {
            val projItems = active.filter { it.projectName.equals(activeProject, ignoreCase = true) }
            if (projItems.isNotEmpty()) {
                sb.append("Active Project ($activeProject): ")
                sb.append(projItems.take(5).joinToString("; ") { it.rawText })
                sb.append("\n")
            }
        }

        val grouped = active.groupBy { it.category }
        val orderedCats = listOf(
            MemoryEntity.CATEGORY_PERSONAL,
            MemoryEntity.CATEGORY_PROJECT,
            MemoryEntity.CATEGORY_PREFERENCES,
            MemoryEntity.CATEGORY_ROUTINES,
            MemoryEntity.CATEGORY_CONTACTS,
            MemoryEntity.CATEGORY_SECURE,
            MemoryEntity.CATEGORY_NOTES
        )

        for (cat in orderedCats) {
            val items = grouped[cat].orEmpty().sortedByDescending { it.importanceScore }
            if (items.isNotEmpty()) {
                val preview = items.take(4).joinToString(" | ") { m ->
                    val prefix = if (m.projectName.isNotBlank()) "[${m.projectName}] " else ""
                    "$prefix${m.rawText}"
                }
                sb.append("[$cat (${items.size})]: $preview\n")
            }
        }

        if (shortTermTurns.isNotEmpty()) {
            val recentDigest = shortTermTurns.takeLast(5).joinToString(" | ") { t ->
                val u = t.userTranscript.take(60).trim()
                val a = t.jarvisResponse.take(60).trim()
                "$u -> $a"
            }
            sb.append("[Recent Context (${shortTermTurns.size} turns)]: $recentDigest")
        }

        return sb.toString().trim()
    }
}
