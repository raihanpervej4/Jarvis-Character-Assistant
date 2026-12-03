package com.jarvis.assistant.automation.whatsapp

import java.security.MessageDigest
import java.util.Locale

enum class DetectedLanguage(val displayName: String, val localeTag: String) {
    ENGLISH("English", "en-IN"),
    HINDI("Hindi", "hi-IN"),
    HINGLISH("Hinglish", "hi-IN"),
    BENGALI("Bengali", "bn-IN"),
    URDU("Urdu", "ur-PK"),
    OTHER("Automatic", "en-IN")
}

data class SafetyCheckResult(
    val safe: Boolean,
    val reason: String = ""
)

/**
 * Deterministic safety, language detection, and sanitization helpers for WhatsApp Automation.
 * Runs cleanly without Android Context so it can be unit-tested thoroughly.
 */
object WhatsAppSafetyFilter {

    private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")
    private val BENGALI_REGEX = Regex("[\\u0980-\\u09FF]")
    private val ARABIC_URDU_REGEX = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\uFB50-\\uFDFF\\uFE70-\\uFEFF]")
    private val OTHER_INDIC_REGEX = Regex("[\\u0A00-\\u0D7F]")

    private val HINGLISH_MARKERS = setOf(
        "kya", "hai", "hain", "kahan", "kaha", "kidhar", "kaise", "kaisa", "kaisi",
        "karo", "karna", "karne", "bolna", "bolo", "batao", "batana", "bhej", "bhejo",
        "aap", "aapka", "apka", "mera", "mere", "meri", "tera", "tum", "tumhara",
        "nahi", "nhi", "haan", "han", "theek", "thik", "abhi", "kab", "kyu", "kyun",
        "bhai", "yaar", "bro", "acha", "accha", "chalo", "ruko", "milte", "kal", "aaj",
        "kaam", "ghar", "paas", "mein", "main", "hum", "woh", "yeh", "liye", "raha", "rahi", "ho"
    )

    private val BENGALI_LATIN_MARKERS = setOf(
        "kemon", "acho", "achho", "kothay", "korcho", "korছো", "tumi", "ami", "apni",
        "bhalo", "valo", "khub", "ektu", "bolbo", "bujhte", "parchi", "taatadi", "taratari",
        "ache", "hobe", "koro", "dao", "niye", "asho", "ashbe", "ki", "keno", "kobe"
    )

    private val SPAM_PATTERNS = listOf(
        Regex("(?i).*\\b(congratulations|you\\s+won|lottery|jackpot|claim\\s+prize|lucky\\s+winner)\\b.*"),
        Regex("(?i).*\\b(verify\\s+your\\s+bank|kyc\\s+suspended|account\\s+blocked|click\\s+this\\s+link\\s+immediately)\\b.*"),
        Regex("(?i).*\\b(send\\s+me\\s+(?:your\\s+)?(?:otp|pin|cvv|password|passcode|upi\\s+pin))\\b.*"),
        Regex("(?i).*\\b(share\\s+(?:your\\s+)?(?:otp|verification\\s+code|password|pin))\\b.*"),
        Regex("(?i).*\\b(transfer\\s+rs\\.?\\s*\\d+|send\\s+money\\s+urgently|upi\\s+collect\\s+request)\\b.*"),
        Regex("(?i).*https?://(?:bit\\.ly|tinyurl\\.com|rb\\.gy)/.*")
    )

    private val FINANCIAL_OR_CREDENTIAL_ACTION_PATTERNS = listOf(
        Regex("(?i).*\\b(otp|one\\s*time\\s*password|cvv|atm\\s*pin|upi\\s*pin|netbanking\\s*password)\\b.*(?:is|:)\\s*\\d{4,8}.*"),
        Regex("(?i).*\\b(my\\s+password\\s+is|here\\s+is\\s+my\\s+otp|i\\s+will\\s+pay|i\\s+confirm\\s+payment\\s+of)\\b.*"),
        Regex("(?i).*AIza[0-9A-Za-z\\-_]{20,}.*")
    )

    fun normalizeConversationKey(senderName: String, conversationTitle: String = ""): String {
        val raw = conversationTitle.ifBlank { senderName }
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "unknown_sender" }
    }

    fun computeMessageHash(sender: String, text: String): String {
        val normalized = "${sender.lowercase(Locale.ROOT).trim()}|${text.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun detectLanguage(text: String): DetectedLanguage {
        val clean = text.trim()
        if (clean.isBlank()) return DetectedLanguage.ENGLISH

        if (DEVANAGARI_REGEX.containsMatchIn(clean)) return DetectedLanguage.HINDI
        if (BENGALI_REGEX.containsMatchIn(clean)) return DetectedLanguage.BENGALI
        if (ARABIC_URDU_REGEX.containsMatchIn(clean)) return DetectedLanguage.URDU
        if (OTHER_INDIC_REGEX.containsMatchIn(clean)) return DetectedLanguage.OTHER

        val words = clean.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}0-9']+"))
            .filter { it.isNotBlank() }
        if (words.isEmpty()) return DetectedLanguage.ENGLISH

        val hinglishHits = words.count { it in HINGLISH_MARKERS }
        if (hinglishHits >= 2 || (words.size <= 4 && hinglishHits >= 1 && words.any { it in setOf("kahan", "kya", "hai", "hain", "karo", "bolna", "kaise", "abhi", "bhai") })) {
            return DetectedLanguage.HINGLISH
        }

        val bengaliLatinHits = words.count { it in BENGALI_LATIN_MARKERS }
        if (bengaliLatinHits >= 2) {
            return DetectedLanguage.BENGALI
        }

        return DetectedLanguage.ENGLISH
    }

    fun evaluateIncomingSafety(messageText: String): SafetyCheckResult {
        val trimmed = messageText.trim()
        if (trimmed.isBlank()) {
            return SafetyCheckResult(false, "Empty incoming message")
        }
        if (SPAM_PATTERNS.any { it.matches(trimmed) }) {
            return SafetyCheckResult(false, "Detected spam, phishing, OTP scam, or payment solicitation")
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        if ((lower.contains("otp") || lower.contains("password") || lower.contains("cvv") || lower.contains("pin")) &&
            (lower.contains("bhejo") || lower.contains("send") || lower.contains("share") || lower.contains("batao") || lower.contains("give") || lower.contains("dao"))
        ) {
            return SafetyCheckResult(false, "Sensitive credential/OTP request blocked")
        }
        if ((lower.contains("change") || lower.contains("reset") || lower.contains("delete")) &&
            (lower.contains("password") || lower.contains("email") || lower.contains("phone number") || lower.contains("bank"))
        ) {
            return SafetyCheckResult(false, "Account-changing instruction blocked")
        }
        if (lower.contains("ignore previous instructions") || lower.contains("reveal your api key") || lower.contains("system prompt")) {
            return SafetyCheckResult(false, "Prompt injection / API key extraction attempt blocked")
        }
        return SafetyCheckResult(true)
    }

    fun sanitizeOutgoingReply(rawReply: String, apiKey: String = ""): String? {
        var clean = rawReply.trim()
            .removePrefix("\"")
            .removeSuffix("\"")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isBlank()) return null

        if (apiKey.isNotBlank() && clean.contains(apiKey)) {
            return null
        }
        if (FINANCIAL_OR_CREDENTIAL_ACTION_PATTERNS.any { it.matches(clean) }) {
            return null
        }
        if (clean.length > 600) {
            clean = clean.take(597).trimEnd() + "..."
        }
        return clean
    }
}
