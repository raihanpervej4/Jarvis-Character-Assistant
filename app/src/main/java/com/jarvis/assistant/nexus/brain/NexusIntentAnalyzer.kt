package com.jarvis.assistant.nexus.brain

import java.util.Locale

/**
 * Multi-lingual Intent, Language & Project Extractor for Hindi, Bengali, and English.
 */
object NexusIntentAnalyzer {

    private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")
    private val BENGALI_REGEX = Regex("[\\u0980-\\u09FF]")

    private val BENGALI_ROMAN_MARKERS = listOf(
        "ami ", "amar ", "tumi ", "tomar ", "korbo", "koro ", "korcho", "kivabe",
        "keno ", "kothay", "bhalo", "valo", "mone rakho", "bujhlam", "bolun", "ki korbo"
    )
    private val HINDI_ROMAN_MARKERS = listOf(
        "mera ", "meri ", "main ", "kya ", "kaise", "kyun", "karo", "batao", "samjhao",
        "yaad ", "bhool ", "bhej", "chalu", "band", "kholo", "haan", "nahi", "thik hai"
    )

    private val STEP_SPLIT_REGEX = Regex(
        "(?i)\\s+(?:and\\s+then|then|after\\s+that|and|aur\\s+phir|aur\\s+fir|aur|phir|fir|uske\\s+baad|tarpor|tar\\s+por|এবং|তারপর|और|फिर|उसके\\s+बाद)\\s+|,\\s*"
    )

    fun detectInputLanguage(input: String): NexusDetectedLanguage {
        val text = input.trim()
        if (BENGALI_REGEX.containsMatchIn(text)) return NexusDetectedLanguage.BENGALI
        if (DEVANAGARI_REGEX.containsMatchIn(text)) return NexusDetectedLanguage.HINDI

        val lower = " ${text.lowercase(Locale.ROOT)} "
        if (BENGALI_ROMAN_MARKERS.any { lower.contains(it) }) return NexusDetectedLanguage.BENGALI
        if (HINDI_ROMAN_MARKERS.any { lower.contains(it) }) return NexusDetectedLanguage.HINDI
        return NexusDetectedLanguage.ENGLISH
    }

    fun extractProjectName(input: String): String {
        val patterns = listOf(
            Regex("(?i)\\b(?:project|प्रोजेक्ट|প্রজেক্ট)\\s+(?:name\\s+)?([a-zA-Z0-9_\\-]{2,32}(?:\\s+[a-zA-Z0-9_\\-]{2,24})?)"),
            Regex("(?i)\\bfor\\s+(?:my|our)\\s+([a-zA-Z0-9_\\-]{2,30})\\s+project\\b"),
            Regex("(?i)\\b(jarvis\\s+nexus|master\\s+ai|myra)\\b")
        )
        for (p in patterns) {
            val match = p.find(input)
            if (match != null) {
                val raw = match.groupValues.getOrElse(1) { "" }.trim()
                if (raw.length >= 2) return raw
            }
        }
        return ""
    }

    fun splitMultiStepClauses(input: String): List<String> {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return emptyList()
        val parts = trimmed.split(STEP_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.length >= 3 }
        return if (parts.size >= 2) parts else listOf(trimmed)
    }

    fun classifyIntent(input: String): NexusIntentType {
        val lower = input.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return NexusIntentType.CONVERSATION

        val clauses = splitMultiStepClauses(input)
        val hasActionKeyword = hasDeviceOrAppAction(lower)

        if (clauses.size >= 2 && hasActionKeyword) {
            return NexusIntentType.MULTI_STEP_WORKFLOW
        }

        return when {
            listOf("summarize memory", "memory summary", "remember everything", "what do you remember",
                "kya kya yaad", "memory dikhao", "मेमोरी का सारांश", "কি কি মনে আছে", "মেমোরি সামারি")
                .any { lower.contains(it) } -> NexusIntentType.MEMORY_SUMMARIZE

            listOf("forget ", "delete memory", "erase memory", "bhool jao", "mita do", "ভুলে যাও", "भूल जाओ")
                .any { lower.contains(it) } -> NexusIntentType.MEMORY_DELETE

            listOf("remember ", "save this", "note this", "yaad rakh", "mone rakho", "याद रख", "মনে রেখো")
                .any { lower.contains(it) } -> NexusIntentType.MEMORY_STORE

            listOf("when is my", "what is my", "who is my", "where do i", "tell me about my",
                "mera birthday", "meri", "amar ", "मेरा जन्मदिन", "আমার ")
                .any { lower.contains(it) } &&
                listOf("birthday", "song", "routine", "name", "project", "location", "friend", "job", "favourite", "favorite")
                    .any { lower.contains(it) } -> NexusIntentType.MEMORY_RECALL

            listOf("error", "not working", "crash", "failed", "bug", "issue", "problem",
                "kaam nahi kar", "kaj korche na", "काम नहीं कर रहा", "কাজ করছে না")
                .any { lower.contains(it) } -> NexusIntentType.ERROR_RECOVERY

            extractProjectName(input).isNotBlank() -> NexusIntentType.PROJECT_WORKFLOW

            listOf("whatsapp", "send message", "message ", "call ", "phone call", "delete ", "lock phone",
                "unlock phone", "post ", "comment ", "मेसेज", "कॉल", "মেসেজ", "কল")
                .any { lower.contains(it) } -> NexusIntentType.COMMUNICATION_SENSITIVE

            listOf("flashlight", "torch", "brightness", "volume", "mute", "lock", "unlock")
                .any { lower.contains(it) } -> NexusIntentType.DEVICE_CONTROL

            listOf("open ", "launch ", "play ", "youtube", "instagram", "telegram", "tap ", "click ", "scroll ")
                .any { lower.contains(it) } -> NexusIntentType.APP_AUTOMATION

            listOf("search ", "google ", "weather", "news", "who is", "what is", "explain", "kaise", "kivabe")
                .any { lower.contains(it) } -> NexusIntentType.WEB_OR_INFO_SEARCH

            else -> NexusIntentType.CONVERSATION
        }
    }

    fun isSensitiveActionPhrase(clause: String): Boolean {
        val lower = clause.lowercase(Locale.ROOT)
        return listOf(
            "send ", "whatsapp", "telegram", "message", "sms", "call ", "dial ",
            "delete", "erase", "clear all", "forget all", "lock", "unlock",
            "post ", "upload ", "password", "pin", "otp", "bank"
        ).any { lower.contains(it) }
    }

    private fun hasDeviceOrAppAction(lower: String): Boolean {
        return listOf(
            "open ", "play ", "search ", "turn on", "turn off", "set ", "remember ", "save ",
            "call ", "send ", "whatsapp", "youtube", "brightness", "volume", "flashlight", "torch",
            "kholo", "chalao", "bhejo", "karo"
        ).any { lower.contains(it) }
    }
}
