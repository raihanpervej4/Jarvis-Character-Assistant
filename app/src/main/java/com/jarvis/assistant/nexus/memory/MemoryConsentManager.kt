package com.jarvis.assistant.nexus.memory

import com.jarvis.assistant.data.memory.MemoryEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

enum class SensitivityClassification {
    STANDARD,
    IMPORTANT_PERSONAL,
    HIGHLY_SENSITIVE
}

data class PendingMemoryConsent(
    val proposalId: String = UUID.randomUUID().toString(),
    val fact: String,
    val maskedPreview: String,
    val category: String,
    val projectName: String = "",
    val retentionPolicy: String = MemoryEntity.RETENTION_PERMANENT,
    val importanceScore: Int = 8,
    val isSensitive: Boolean = false,
    val sensitivityLevel: SensitivityClassification = SensitivityClassification.IMPORTANT_PERSONAL,
    val reason: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Classifies sensitive / high-impact personal details and requires explicit user permission
 * before committing them into storage (and masks secrets in logs/Room previews).
 */
object SensitiveInfoClassifier {

    private val HIGH_SENSITIVITY_KEYWORDS = listOf(
        "password", "passcode", "pin", "otp", "cvv", "api key", "apikey", "token",
        "secret", "aadhaar", "aadhar", "pan card", "passport", "bank account",
        "account number", "ifsc", "upi pin", "credit card", "debit card",
        "पासवर्ड", "पिन", "ओटीपी", "बैंक", "खाता", "পাসওয়ার্ড", "ব্যাংক", "গোপন"
    )

    private val IMPORTANT_PERSONAL_KEYWORDS = listOf(
        "email", "gmail", "phone number", "mobile number", "address", "salary",
        "income", "medical", "disease", "hospital", "allergy", "family",
        "पता", "फ़ोन", "नंबर", "ईमेल", "बीमारी", "স্যালারি", "ঠিকানা", "ফোন নম্বর"
    )

    private val LONG_DIGIT_REGEX = Regex("\\b\\d{6,16}\\b")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    fun classify(text: String): SensitivityClassification {
        val lower = text.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return SensitivityClassification.STANDARD

        if (HIGH_SENSITIVITY_KEYWORDS.any { lower.contains(it) }) {
            return SensitivityClassification.HIGHLY_SENSITIVE
        }
        if (LONG_DIGIT_REGEX.containsMatchIn(text)) {
            return SensitivityClassification.HIGHLY_SENSITIVE
        }
        if (IMPORTANT_PERSONAL_KEYWORDS.any { lower.contains(it) } || EMAIL_REGEX.containsMatchIn(text)) {
            return SensitivityClassification.IMPORTANT_PERSONAL
        }
        return SensitivityClassification.STANDARD
    }

    fun maskForDisplay(rawText: String, sensitivity: SensitivityClassification): String {
        if (sensitivity != SensitivityClassification.HIGHLY_SENSITIVE) return rawText.trim()
        val maskedDigits = rawText.replace(Regex("\\d{4,}"), "****")
        val prefix = maskedDigits.take(36).trim()
        return if (prefix.isNotBlank()) {
            "$prefix • [Encrypted in Secure Vault]"
        } else {
            "[Sensitive Entry • Encrypted in Secure Vault]"
        }
    }
}

class MemoryConsentManager {

    private val _pendingProposal = MutableStateFlow<PendingMemoryConsent?>(null)
    val pendingProposal: StateFlow<PendingMemoryConsent?> = _pendingProposal.asStateFlow()

    fun proposeIfRequiresConsent(
        rawText: String,
        category: String = MemoryEntity.CATEGORY_PERSONAL,
        projectName: String = "",
        retentionPolicy: String = MemoryEntity.RETENTION_PERMANENT
    ): PendingMemoryConsent? {
        val clean = rawText.trim()
        if (clean.length < 4) return null

        val level = SensitiveInfoClassifier.classify(clean)
        if (level == SensitivityClassification.STANDARD) return null

        val proposal = PendingMemoryConsent(
            fact = clean,
            maskedPreview = SensitiveInfoClassifier.maskForDisplay(clean, level),
            category = if (level == SensitivityClassification.HIGHLY_SENSITIVE) {
                MemoryEntity.CATEGORY_SECURE
            } else {
                category
            },
            projectName = projectName.trim(),
            retentionPolicy = retentionPolicy,
            importanceScore = if (level == SensitivityClassification.HIGHLY_SENSITIVE) 10 else 8,
            isSensitive = (level == SensitivityClassification.HIGHLY_SENSITIVE),
            sensitivityLevel = level,
            reason = if (level == SensitivityClassification.HIGHLY_SENSITIVE) {
                "इसमें संवेदनशील जानकारी है (जैसे पासवर्ड, PIN, नंबर या निजी डेटा)।"
            } else {
                "यह महत्वपूर्ण व्यक्तिगत जानकारी है।"
            }
        )
        _pendingProposal.value = proposal
        return proposal
    }

    fun hasPendingConsent(): Boolean {
        val current = _pendingProposal.value ?: return false
        if (System.currentTimeMillis() - current.createdAt > 120_000L) {
            _pendingProposal.value = null
            return false
        }
        return true
    }

    fun consumePending(): PendingMemoryConsent? {
        val current = _pendingProposal.value
        _pendingProposal.value = null
        return current
    }

    fun clearPending() {
        _pendingProposal.value = null
    }
}
