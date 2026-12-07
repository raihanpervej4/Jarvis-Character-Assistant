package com.jarvis.assistant.nexus.memory

import com.jarvis.assistant.data.memory.MemoryEntity
import java.util.Locale

/**
 * Semantic & lexical duplicate detector for JARVIS NEXUS Memory Engine.
 * Supports Unicode scripts (Devanagari Hindi, Bengali, Latin/English).
 */
object MemorySimilarityAndDeduplicator {

    private val NOISE_TOKENS = setOf(
        "user", "shared", "remember", "that", "this", "is", "are", "was", "am", "the",
        "a", "an", "my", "mera", "meri", "mere", "hai", "hain", "amar", "ami", "my", "name",
        "of", "in", "on", "to", "for", "and", "or", "ka", "ki", "ke"
    )

    fun normalize(text: String): String {
        return text.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun tokenize(text: String): Set<String> {
        val norm = normalize(text)
        if (norm.isBlank()) return emptySet()
        val rawTokens = norm.split(' ').filter { it.length >= 2 }
        val meaningful = rawTokens.filterNot { it in NOISE_TOKENS }
        return (meaningful.ifEmpty { rawTokens }).toSet()
    }

    fun similarityScore(a: String, b: String): Double {
        val normA = normalize(a)
        val normB = normalize(b)
        if (normA.isBlank() || normB.isBlank()) return 0.0
        if (normA == normB) return 1.0

        val tokA = tokenize(normA)
        val tokB = tokenize(normB)
        if (tokA.isEmpty() || tokB.isEmpty()) return 0.0

        val jaccard = tokA.intersect(tokB).size.toDouble() / tokA.union(tokB).size.toDouble()
        val bigramsA = characterBigrams(normA)
        val bigramsB = characterBigrams(normB)
        val dice = if (bigramsA.isEmpty() || bigramsB.isEmpty()) {
            jaccard
        } else {
            (2.0 * bigramsA.intersect(bigramsB).size) / (bigramsA.size + bigramsB.size)
        }
        return (0.6 * jaccard + 0.4 * dice).coerceIn(0.0, 1.0)
    }

    fun findBestDuplicate(
        candidateRawText: String,
        candidateKey: String,
        candidateProject: String,
        existingMemories: List<MemoryEntity>,
        threshold: Double = 0.78
    ): MemoryEntity? {
        val normKey = normalize(candidateKey)
        val normCandidate = normalize(candidateRawText)
        if (normCandidate.isBlank()) return null

        var bestMatch: MemoryEntity? = null
        var bestScore = 0.0

        for (item in existingMemories) {
            // Different non-blank projects keep project memories cleanly isolated unless both global
            if (candidateProject.isNotBlank() &&
                item.projectName.isNotBlank() &&
                !candidateProject.equals(item.projectName, ignoreCase = true)
            ) {
                continue
            }

            if (normKey.isNotBlank() &&
                item.key.isNotBlank() &&
                !normKey.startsWith("note") &&
                normalize(item.key) == normKey &&
                normKey.length >= 5
            ) {
                return item
            }

            val score = similarityScore(candidateRawText, item.rawText)
            if (score >= threshold && score > bestScore) {
                bestScore = score
                bestMatch = item
            }
        }
        return bestMatch
    }

    private fun characterBigrams(s: String): Set<String> {
        val compact = s.replace(" ", "")
        if (compact.length < 2) return setOf(compact)
        val out = HashSet<String>(compact.length)
        for (i in 0 until compact.length - 1) {
            out.add(compact.substring(i, i + 2))
        }
        return out
    }
}
