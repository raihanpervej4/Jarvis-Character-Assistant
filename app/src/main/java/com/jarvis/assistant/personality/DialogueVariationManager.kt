package com.jarvis.assistant.personality

import java.util.Locale

/**
 * Prevents repetitive phrasings across sessions and restarts by maintaining
 * a persistent history of recently spoken dialogues and scoring candidates
 * for lexical novelty while preserving Hinglish (Latin script) purity.
 */
class DialogueVariationManager(private val store: PersonalityStore) {

    companion object {
        private const val KEY_RECENT_DIALOGUES = "dialogue_recent_history_v1"
        private const val DELIM = "\u001F"
        private const val MAX_HISTORY = 18
    }

    private val lock = Any()

    fun getRecentResponses(): List<String> = synchronized(lock) {
        val raw = store.getString(KEY_RECENT_DIALOGUES, "")
        if (raw.isBlank()) emptyList()
        else raw.split(DELIM).map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Picks one coherent response from [candidates] that avoids anything in
     * persistent recent history or [additionalAvoid], records it, and returns it.
     */
    fun selectNonRepeating(
        candidates: List<String>,
        additionalAvoid: Collection<String> = emptyList()
    ): String {
        val sanitized = candidates.map { sanitizeText(it) }.filter { it.isNotBlank() }
        if (sanitized.isEmpty()) return "Haanji Raihan Sir, bataiye!"

        val chosen = synchronized(lock) {
            val recent = getRecentResponses()
            val combinedAvoid = recent + additionalAvoid.map { sanitizeText(it) }

            // Score each candidate: lower penalty = fresher dialogue
            // Recent item index contributes recency penalty; word similarity >= 0.72 adds overlap penalty.
            var bestCandidate = sanitized.first()
            var lowestPenalty = Float.MAX_VALUE

            for (cand in sanitized) {
                var penalty = 0f
                combinedAvoid.forEachIndexed { idx, old ->
                    val recencyWeight = 1f + (idx.toFloat() / maxOf(1, combinedAvoid.size).toFloat())
                    if (normalize(cand) == normalize(old)) {
                        penalty += 100f * recencyWeight
                    } else {
                        val sim = tokenOverlapSimilarity(cand, old)
                        if (sim >= 0.72f) {
                            penalty += 40f * sim * recencyWeight
                        } else if (sim >= 0.45f) {
                            penalty += 5f * sim
                        }
                    }
                }
                if (penalty < lowestPenalty) {
                    lowestPenalty = penalty
                    bestCandidate = cand
                }
            }

            recordLocked(bestCandidate)
            bestCandidate
        }
        return chosen
    }

    fun recordSpokenResponse(text: String) {
        val clean = sanitizeText(text)
        if (clean.isBlank()) return
        synchronized(lock) {
            recordLocked(clean)
        }
    }

    fun clearHistory() {
        synchronized(lock) {
            store.putString(KEY_RECENT_DIALOGUES, "")
        }
    }

    private fun recordLocked(line: String) {
        val norm = normalize(line)
        val updated = getRecentResponses()
            .filter { normalize(it) != norm }
            .toMutableList()
        updated.add(line)
        while (updated.size > MAX_HISTORY) {
            updated.removeAt(0)
        }
        store.putString(KEY_RECENT_DIALOGUES, updated.joinToString(DELIM))
    }

    private fun normalize(s: String): String =
        s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\u0980-\\u09ff]+"), " ").trim()

    private fun tokenOverlapSimilarity(a: String, b: String): Float {
        val ta = normalize(a).split(' ').filter { it.length > 1 }.toSet()
        val tb = normalize(b).split(' ').filter { it.length > 1 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val intersection = ta.count { it in tb }.toFloat()
        val union = (ta.size + tb.size - intersection).coerceAtLeast(1f)
        return intersection / union
    }

    fun sanitizeText(text: String): String {
        val noDevanagari = text.replace(Regex("[\\u0900-\\u097F]+"), "").replace(Regex("\\s+"), " ").trim()
        return noDevanagari
    }
}
