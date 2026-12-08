package com.jarvis.assistant.personality

import java.util.Locale

/**
 * Maintains persistent human conversational context across sessions & restarts:
 * - Preferred user address ("Raihan Sir" primary, "Boss" alternate)
 * - Active & previously discussed topics
 * - Incomplete sentence detection so follow-ups feel helpful and organic
 * - Language preference & quiet-mode flags
 */
class ConversationContextManager(private val store: PersonalityStore) {

    companion object {
        private const val KEY_PREFERRED_NAME = "ctx_preferred_name_v1"
        private const val KEY_CURRENT_TOPIC = "ctx_current_topic_v1"
        private const val KEY_RECENT_TOPICS = "ctx_recent_topics_v1"
        private const val KEY_LAST_USER_TEXT = "ctx_last_user_text_v1"
        private const val KEY_LAST_INCOMPLETE = "ctx_last_incomplete_v1"
        private const val KEY_PREFERRED_LANG = "ctx_preferred_lang_v1"
        private const val KEY_QUIET_REQUESTED = "ctx_quiet_requested_v1"
        private const val KEY_ADDRESS_TOGGLE = "ctx_address_toggle_v1"
        private const val DELIM = "\u001F"
        private const val MAX_TOPICS = 8
    }

    private val lock = Any()

    fun getPreferredName(): String = synchronized(lock) {
        store.getString(KEY_PREFERRED_NAME, "Raihan Sir").ifBlank { "Raihan Sir" }
    }

    fun setPreferredName(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        synchronized(lock) {
            store.putString(KEY_PREFERRED_NAME, clean)
        }
    }

    /**
     * Naturally alternates between the primary name ("Raihan Sir") and casual ("Boss").
     */
    fun nextNaturalAddress(): String = synchronized(lock) {
        val count = store.getInt(KEY_ADDRESS_TOGGLE, 0)
        store.putInt(KEY_ADDRESS_TOGGLE, count + 1)
        if (count % 2 == 0) getPreferredName() else "Boss"
    }

    fun getCurrentTopic(): String = synchronized(lock) {
        store.getString(KEY_CURRENT_TOPIC, "")
    }

    fun getRecentTopics(): List<String> = synchronized(lock) {
        val raw = store.getString(KEY_RECENT_TOPICS, "")
        if (raw.isBlank()) emptyList() else raw.split(DELIM).filter { it.isNotBlank() }
    }

    fun isLastUtteranceIncomplete(): Boolean = synchronized(lock) {
        store.getBoolean(KEY_LAST_INCOMPLETE, false)
    }

    fun getLastUserUtterance(): String = synchronized(lock) {
        store.getString(KEY_LAST_USER_TEXT, "")
    }

    fun getPreferredLanguage(): ConversationLanguage = synchronized(lock) {
        val raw = store.getString(KEY_PREFERRED_LANG, ConversationLanguage.HINGLISH.name)
        runCatching { ConversationLanguage.valueOf(raw) }.getOrDefault(ConversationLanguage.HINGLISH)
    }

    fun isQuietRequested(): Boolean = synchronized(lock) {
        store.getBoolean(KEY_QUIET_REQUESTED, false)
    }

    fun setQuietRequested(quiet: Boolean) {
        synchronized(lock) {
            store.putBoolean(KEY_QUIET_REQUESTED, quiet)
        }
    }

    fun recordUserUtterance(userText: String, analysis: MoodAnalysis) {
        val clean = userText.trim().replace(Regex("\\s+"), " ")
        if (clean.isBlank()) return

        synchronized(lock) {
            store.putString(KEY_LAST_USER_TEXT, clean.take(180))
            store.putString(KEY_PREFERRED_LANG, analysis.language.name)

            val lower = clean.lowercase(Locale.ROOT)
            val quietCues = listOf("chup", "shant", "stop talking", "stay quiet", "mat bol", "kotha bolba na", "be quiet")
            if (quietCues.any { lower.contains(it) }) {
                store.putBoolean(KEY_QUIET_REQUESTED, true)
            } else {
                store.putBoolean(KEY_QUIET_REQUESTED, false)
            }

            val incomplete = detectIncompleteSentence(lower)
            store.putBoolean(KEY_LAST_INCOMPLETE, incomplete)

            val topic = extractConciseTopic(clean)
            if (topic.isNotBlank()) {
                store.putString(KEY_CURRENT_TOPIC, topic)
                val updated = getRecentTopics().filter { !it.equals(topic, ignoreCase = true) }.toMutableList()
                updated.add(topic)
                while (updated.size > MAX_TOPICS) updated.removeAt(0)
                store.putString(KEY_RECENT_TOPICS, updated.joinToString(DELIM))
            }
        }
    }

    fun detectIncompleteSentence(lowerText: String): Boolean {
        val trimmed = lowerText.trim()
        if (trimmed.endsWith("...") || trimmed.endsWith(",") || trimmed.endsWith("-")) return true
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        val danglingEndings = setOf(
            "ki", "toh", "to", "aur", "matlab", "jaise", "agar", "lekin", "kyunki", "soch",
            "tha", "the", "actually", "but", "so", "and", "because", "if", "wait", "umm", "uhh",
            "mane", "kintu", "ebong", "tai"
        )
        val lastWord = words.last().trim('.', ',', '?', '!')
        return (lastWord in danglingEndings) ||
            (words.size <= 3 && (trimmed.contains("main soch") || trimmed.contains("ek kaam") || trimmed.contains("sun na")))
    }

    private fun extractConciseTopic(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        val knownTopics = listOf(
            "youtube" to "YouTube",
            "whatsapp" to "WhatsApp",
            "instagram" to "Instagram",
            "shopping" to "shopping",
            "price" to "shopping comparison",
            "code" to "coding project",
            "app" to "Android app",
            "android" to "Android development",
            "music" to "music",
            "song" to "gaana",
            "weather" to "mausam",
            "call" to "phone call",
            "exam" to "exam prep",
            "kaam" to "kaam",
            "work" to "work",
            "game" to "gaming"
        )
        for ((kw, label) in knownTopics) {
            if (lower.contains(kw)) return label
        }

        val words = text.split(Regex("\\s+")).filter { it.length > 2 }
        if (words.size >= 3) {
            return words.takeLast(minOf(4, words.size)).joinToString(" ").take(36)
        }
        return ""
    }

    fun buildPromptSummary(): String = synchronized(lock) {
        val name = getPreferredName()
        val topic = getCurrentTopic()
        val recent = getRecentTopics()
        val lastUser = getLastUserUtterance()
        val incomplete = isLastUtteranceIncomplete()
        buildString {
            append("- Preferred User Name: $name (also address warmly as Boss when natural).\n")
            if (topic.isNotBlank()) {
                append("- Current Conversation Topic: $topic\n")
            }
            if (recent.isNotEmpty()) {
                append("- Recently Discussed Topics: ${recent.takeLast(5).joinToString(", ")}\n")
            }
            if (lastUser.isNotBlank() && incomplete) {
                append("- Incomplete Thought Cue: User's previous line ('$lastUser') sounded unfinished; help complete or gently clarify smoothly.\n")
            }
        }.trimEnd()
    }

    fun clearContext() {
        synchronized(lock) {
            store.putString(KEY_CURRENT_TOPIC, "")
            store.putString(KEY_RECENT_TOPICS, "")
            store.putString(KEY_LAST_USER_TEXT, "")
            store.putBoolean(KEY_LAST_INCOMPLETE, false)
            store.putBoolean(KEY_QUIET_REQUESTED, false)
        }
    }
}
